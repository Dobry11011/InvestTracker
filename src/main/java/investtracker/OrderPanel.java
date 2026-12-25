package investtracker;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.*;
import static investtracker.Paint.*;
import investtracker.OrderTracker.Order;
import investtracker.OrderTracker.Advice;

/** Read-only order advice. Clicking an order can change its local portfolio link only. */
final class OrderPanel {
    private static final String[] TABS={"Все","Покупка","Продажа","Заполненные","Перебитые","Архив"};
    private static final DateTimeFormatter STAMP=DateTimeFormatter.ofPattern("dd.MM  HH:mm");
    private static final int[] PERIODS={7,30,90,0};
    private final Dashboard ui;
    private Paint p;
    private long now;
    private int filter,listOffset,period=30;
    private String orderId,product;
    private boolean advisor,linking,choosing;

    OrderPanel(Dashboard ui){this.ui=ui;}

    void dismiss(){
        orderId=product=null;
        filter=listOffset=0;
        advisor=linking=choosing=false;
    }
    void open(String id){
        orderId=id;advisor=linking=choosing=false;
        listOffset=ui.offset;ui.offset=0;ui.field="";
    }
    void compare(String id){open(id);advisor=true;}
    boolean escape(){
        if(advisor || linking){advisor=linking=false;ui.offset=0;return true;}
        if(choosing){choosing=false;ui.offset=0;ui.query="";return true;}
        if(orderId!=null){orderId=null;ui.offset=listOffset;return true;}
        return false;
    }
    void draw(Paint paint,long currentTime,boolean analytics){
        p=paint;now=currentTime;
        List<Order> orders=ui.orders.orders();
        if(analytics){
            if(choosing)picker(orders);else analytics(orders);
            return;
        }
        if(orderId!=null){
            for(Order row:orders)if(orderId.equals(row.id)){
                if(linking)link(row);
                else if(advisor)advisor(row);
                else detail(row);
                return;
            }
            dismiss();ui.offset=0;
            ui.message("Ордер больше не доступен в этом профиле");
        }
        list(orders);
    }

    static String icon(Order row){
        return row.product==null || row.product.isBlank()?row.item:row.product;
    }
    static String amount(Order row){
        return (row.filled<0?"—":number(row.filled))+" / "+number(row.quantity);
    }
    static String observation(Order row,long now){
        if(row.updated<=0)return "Открой Manage Orders для сверки";
        long elapsed=Math.max(0,now-row.updated)/1000;
        String age=elapsed<60?"только что":elapsed<3600?elapsed/60+" мин назад":
                elapsed<86400?elapsed/3600+" ч назад":elapsed/86400+" д назад";
        return (row.source==null || row.source.isBlank()?"Сверка":row.source)+"  ·  "+age;
    }
    static void progress(Paint p,Order row,int x,int y,int w,int h){
        p.box(x,y,w,h,h/2,0x393b4a);
        if(row.quantity>0 && row.filled>0){
            int done=Math.clamp(Math.round(w*(double)row.filled/row.quantity),1,w);
            p.box(x,y,done,h,h/2,row.filled>=row.quantity?GREEN:ACC);
        }
    }
    private static String percent(Order row){
        if(row.filled<0 || row.quantity<=0)return "—";
        // Even the last unit matters. Never round up a partial fill to 100%.
        int value=(int)(100L*row.filled/row.quantity);
        return value==0 && row.filled>0?"<1%":value+"%";
    }
    private static String price(double v){return Double.isFinite(v)&&v>0?number(v):"—";}
    private static String estimate(int minutes){return minutes<=0?"—":minutes+" мин";}
    private static boolean beaten(Order row){return row.outbid&&"ACTIVE".equals(row.state);}
    private static String status(Order row){
        return switch(row.state){
            case "ACTIVE" -> beaten(row)?"Перебит":"Активен";
            case "FILLED" -> "Заполнен";
            case "CLAIMED" -> "Забран";
            case "CANCELLED" -> "Отменён";
            case "FLIPPED" -> "Перевёрнут";
            default -> "Нужна сверка";
        };
    }
    private static int tone(Order row){
        if(beaten(row))return RED;
        if("FILLED".equals(row.state))return GREEN;
        if("ACTIVE".equals(row.state))return ACC;
        return "UNKNOWN".equals(row.state)?AMBER:GRAY;
    }

    private void back(){
        int color=ui.over(289,225,51,50)?ACC:FG;
        p.line(301,251,325,251,color,3);p.line(301,251,310,242,color,3);p.line(301,251,310,260,color,3);
        ui.hit(289,225,51,50,this::escape);
    }
    private void action(String label,Runnable action){
        p.box(1163,664,272,50,10,ui.over(1163,664,272,50)?0xc7baff:ACC);
        p.mid(label,1299,689,21,BG);ui.hit(1163,664,272,50,action);
    }
    private void search(){
        boolean active="search".equals(ui.field);
        p.box(1015,228,420,46,10,BLOCK);
        p.outline(1015,228,420,46,10,active||ui.over(1015,228,420,46)?ACC:LINE);
        p.symbol(1,1042,251,GRAY);
        boolean hint=ui.query.isEmpty()&&!active;
        p.fit(hint?"Поиск предмета":ui.query+(active?"│":""),1071,251,19,hint?GRAY:FG,314);
        ui.hit(1015,228,420,46,()->ui.field="search");
        if(!ui.query.isEmpty()){
            p.mid("×",1411,250,22,GRAY);
            ui.hit(1390,228,45,46,()->{ui.query="";ui.offset=0;});
        }
    }
    private void pages(int count,int size){
        ui.maximum=Math.max(0,count-size);
        ui.offset=Math.clamp(ui.offset,0,ui.maximum);
        if(count>0)p.text((ui.offset+1)+"–"+Math.min(count,ui.offset+size)+" из "+count,300,692,18,GRAY);
        if(ui.offset>0)ui.button("‹",1317,673,51,39,false,()->ui.scroll(-size));
        if(ui.offset<ui.maximum)ui.button("›",1383,673,51,39,false,()->ui.scroll(size));
    }
    private boolean matches(Order row,String term){
        if(!term.isEmpty() && !(row.item+" "+icon(row)).toLowerCase(Locale.ROOT).contains(term))return false;
        boolean open=row.open();
        return switch(filter){
            case 1 -> open&&row.buy;
            case 2 -> open&&!row.buy;
            case 3 -> "FILLED".equals(row.state);
            case 4 -> beaten(row);
            case 5 -> !open;
            default -> open;
        };
    }
    private void list(List<Order> orders){
        p.bold("Мои ордера",299,251,33,FG);
        search();
        for(int i=0;i<TABS.length;i++){
            int idx=i;
            ui.button(TABS[i],298+i*192,296,177,44,filter==i,()->{filter=idx;ui.offset=0;});
        }
        String term=ui.query.strip().toLowerCase(Locale.ROOT);
        var shown=orders.stream().filter(row->matches(row,term)).toList();
        pages(shown.size(),5);
        int[] x={670,815,977,1175,1351};
        String[] names={"Тип","Моя цена","Рынок","Прогресс","Статус"};
        p.box(288,364,1158,42,8,BLOCK);
        p.bold("Предмет",310,385,18,GRAY);
        for(int i=0;i<x.length;i++)p.mid(names[i],x[i],385,18,GRAY);
        if(shown.isEmpty()){
            p.mid(orders.isEmpty()?"Открой Manage Orders для первой сверки":"Подходящих ордеров нет",860,509,23,FG);
            p.mid(orders.isEmpty()?"Просмотри все страницы заявок в Bazaar":"Измени поиск или фильтр",860,550,18,GRAY);
        }
        for(int i=ui.offset;i<Math.min(shown.size(),ui.offset+5);i++){
            Order row=shown.get(i);
            int y=431+(i-ui.offset)*49;
            if(ui.over(288,y-24,1158,49))p.box(288,y-23,1158,47,8,TINT);
            p.icon(icon(row),305,y-16,32);p.fit(row.item,349,y,19,FG,251);
            p.box(x[0]-35,y-15,70,30,8,row.buy?GREEN:AMBER);
            p.mid(row.buy?"BUY":"SELL",x[0],y,17,BG);
            var advice=ui.orders.advice(row);
            p.label(price(row.price),x[1],y,18,FG,true,1,148);
            p.label(advice==null?"—":price(advice.best()),x[2],y,18,FG,true,1,151);
            progress(p,row,1069,y-6,132,12);
            p.end(percent(row),1261,y,18,FG);
            p.dot(1290,y,6,tone(row));p.fit(status(row),1306,y,18,tone(row),136);
            p.line(295,y+24,1442,y+24,LINE,1);
            ui.hit(288,y-24,1158,49,()->open(row.id));
        }
        if(!orders.isEmpty())p.mid("Для точного заполнения открой Manage Orders",867,692,17,GRAY);
    }
    private void detail(Order row){
        back();
        p.icon(icon(row),348,231,40);
        p.fit(row.item,404,251,27,FG,388);
        p.box(806,234,74,34,8,TINT);p.mid(row.buy?"BUY":"SELL",843,251,18,ACC);
        p.dot(908,251,7,tone(row));p.fit(status(row),926,251,19,tone(row),151);
        boolean linked=row.portfolio!=null&&!row.portfolio.isBlank();
        if(linked)p.label("Портфель «"+row.portfolio+"»",1431,251,19,FG,true,2,345);
        else if(row.buy&&row.price>0)ui.button("Привязать к портфелю",1171,229,264,43,false,()->{linking=true;ui.offset=0;});

        p.box(293,288,1147,85,12,BLOCK);
        p.text("Заполнение",313,310,17,GRAY);p.bold(amount(row),313,344,24,FG);
        progress(p,row,577,326,711,18);p.end(percent(row),1417,335,27,FG);
        p.symbol(5,315,400,GRAY);p.fit(observation(row,now),340,400,18,GRAY,680);
        p.end("Забрано  "+(row.claimed>=0?number(row.claimed):"—"),1420,400,18,FG);
        p.line(298,424,1436,424,LINE,1);
        p.line(855,440,855,632,LINE,1);
        p.bold("Параметры ордера",300,452,23,FG);
        p.bold("История ордера",884,452,23,FG);
        var a=ui.orders.advice(row);
        int left=Math.max(0,row.quantity-row.filled);
        String[] labels={"Моя цена","Лучшая цена",row.buy?"Осталось купить":"Осталось продать",row.buy?"В резерве":"Закупка за штуку"};
        String[] values={price(row.price),a==null?"—":price(a.best()),row.filled<0?"—":number(left),
                row.buy?(row.active()&&row.filled>=0&&row.price>0?money(left*row.price):"—"):price(row.cost)};
        for(int i=0;i<labels.length;i++){
            int y=497+39*i;
            p.text(labels[i],301,y,19,GRAY);p.end(values[i],826,y,20,FG);
            if(i<3)p.line(301,y+20,826,y+20,LINE,1);
        }
        var events=ui.orders.events(row.id);
        ui.maximum=Math.max(0,events.size()-4);
        ui.offset=Math.clamp(ui.offset,0,ui.maximum);
        if(ui.offset>0)ui.button("‹",1323,435,44,33,false,()->ui.scroll(-4));
        if(ui.offset<ui.maximum)ui.button("›",1383,435,44,33,false,()->ui.scroll(4));
        int end=Math.min(events.size(),ui.offset+4);
        if(events.isEmpty())p.text("Событий пока нет",885,498,18,GRAY);
        for(int i=end-1;i>=ui.offset;i--){
            var event=events.get(i);
            int y=497+(end-1-i)*39;
            if(i>ui.offset)p.line(895,y,895,y+39,LINE,2);
            p.dot(895,y,5,ACC);
            p.bold(STAMP.format(Instant.ofEpochMilli(event.time()).atZone(ZoneId.systemDefault())),918,y,16,GRAY);
            p.fit(event.text(),1043,y,18,FG,393);
        }
        p.line(298,647,1436,647,LINE,1);
        if("ACTIVE".equals(row.state)){
            p.symbol(5,314,689,ACC);p.text("Примерное время",342,689,21,FG);
            p.bold(a==null?"—":estimate(a.minutes()),550,689,22,AMBER);
            if(a!=null)action("Сравнить цены",()->advisor=true);
            else p.end("Нужен свежий снимок рынка",1430,689,18,GRAY);
        }else{
            p.text("UNKNOWN".equals(row.state)?"Открой Manage Orders и проверь состояние ордера":"Сравнение доступно для активного остатка",300,689,18,GRAY);
            action("К списку",this::escape);
        }
    }
    private void link(Order row){
        back();p.bold("Привязка к портфелю",352,251,30,FG);
        p.fit(row.item+"  ·  "+amount(row),302,309,21,GRAY,1100);
        var plans=ui.s.afk.saved.stream().filter(v->v.status!=AfkBook.Status.DONE)
                .filter(v->v.rows.stream().anyMatch(r->r.flip().id().equals(row.product)
                        ||r.flip().name().equalsIgnoreCase(row.item))).toList();
        pages(plans.size(),5);
        if(plans.isEmpty())p.mid("В AFK Bazaar нет открытых портфелей с этим предметом",863,475,22,GRAY);
        for(int i=ui.offset;i<Math.min(ui.offset+5,plans.size());i++){
            var plan=plans.get(i);
            int y=353+(i-ui.offset)*61;
            p.box(297,y,1141,54,8,BLOCK);
            p.fit(plan.options.name,316,y+27,20,FG,450);
            p.text(plan.status.label,790,y+27,18,GRAY);
            p.end(money(plan.cost()),1210,y+27,19,FG);
            ui.button("Привязать",1241,y+6,183,42,false,()->{
                if(ui.orders.link(row,plan)){escape();ui.message("Ордер привязан к портфелю");}
                else ui.message("Проверь предмет и свободный объём позиции в портфеле");
            });
        }
    }

    private static String profit(double value){
        if(!Double.isFinite(value))return "—";
        if(Math.abs(value)>=1_000_000)return delta(value);
        return (value>0?"+":"")+number(Math.round(value*100d)/100d);
    }
    private void scenario(int i,String title,boolean best,String first,String amount,
                          String second,String wait,double outcome){
        int x=297+385*i;
        p.box(x,332,367,231,14,BLOCK);
        p.outline(x,332,367,231,14,best?ACC:LINE);
        if(best){
            p.symbol(3,x+29,361,AMBER);p.bold("Рекомендация",x+53,361,18,ACC);
        }
        p.fit(title,x+19,best?397:378,25,FG,329);
        String[] labels={first,second,"Прибыль ≈"};
        String[] values={amount,wait,profit(outcome)};
        for(int k=0;k<3;k++){
            int y=445+k*46;
            p.line(x+19,y-24,x+347,y-24,LINE,1);
            p.text(labels[k],x+19,y,18,GRAY);
            int color=k==2?(outcome<0?RED:GREEN):k==0?AMBER:FG;
            p.label(values[k],x+347,y,20,values[k].equals("—")?GRAY:color,true,2,180);
        }
    }
    private void advisor(Order row){
        back();p.bold("Советник по цене",351,251,32,FG);
        p.icon(icon(row),918,232,40);
        p.fit(row.item+"   ·   "+(row.buy?"BUY":"SELL"),971,251,21,FG,460);
        action("Назад к ордеру",this::escape);
        Advice a=ui.orders.advice(row);
        if(a==null){
            p.mid("Сравнение сейчас недоступно",860,431,25,FG);
            p.mid("Проверь ордер и дождись свежего снимка Bazaar",860,480,19,GRAY);
            return;
        }
        p.text((row.buy?"Куплено  ":"Продано  ")+amount(row)+"     •     "+(row.buy?
                "Продажа по "+price(a.sell()):"Закупка за штуку  "+price(row.cost)),301,299,20,GRAY);
        String recommendation=Objects.toString(a.recommendation(),"");
        String key=recommendation.toLowerCase(Locale.ROOT);
        scenario(0,"Оставить",key.startsWith("остав"),"Цена",price(row.price),
                "Ожидание",estimate(a.minutes()),a.keep());
        scenario(1,"Перевыставить",key.startsWith("перевыст"),"Цена",price(a.suggested()),
                "Ожидание",estimate(a.faster()),a.replace());
        int left=row.quantity-row.filled;
        if(row.buy)scenario(2,"Отменить остаток",key.startsWith("отмен"),"Возврат",
                row.filled>=0&&row.price>0?money(row.price*left):"—","Куплено",
                row.filled<0?"—":number(row.filled),a.cancel());
        else scenario(2,"Продать сразу",key.startsWith("продать")||key.startsWith("отмен"),"Остаток",
                row.filled<0?"—":number(left),"Ожидание","Сразу",a.cancel());

        p.fit(recommendation,301,595,20,ACC,530);
        if(a.minutes()>0&&a.faster()>0){
            int saved=a.minutes()-a.faster();
            p.text((saved>=0?"Экономия времени ≈ ":"Дольше на ≈ ")+Math.abs(saved)+" мин",868,595,18,FG);
        }
        if(row.buy&&row.filled>=0&&a.suggested()>0&&row.price>0){
            double extra=(a.suggested()-row.price)*left;
            p.end((extra>=0?"Доплата  ":"Экономия  ")+money(Math.abs(extra)),1430,595,18,FG);
        }
        p.text("Упущенная прибыль ≈ "+(Double.isFinite(a.opportunity())?money(a.opportunity()):"—")
                +"    •    Оценка альтернативного флипа по текущим ценам",301,632,18,GRAY);
        p.text("Все изменения ордера выполняются вручную в Bazaar.",301,689,18,GRAY);
    }

    private void picker(List<Order> orders){
        back();p.bold("Выбор предмета",350,251,31,FG);search();
        ui.button("Все предметы",302,296,242,43,product==null,()->{product=null;escape();});
        String term=ui.query.strip().toLowerCase(Locale.ROOT);
        var products=new TreeMap<String,String>(String.CASE_INSENSITIVE_ORDER);
        for(var row:orders)if((row.item+" "+icon(row)).toLowerCase(Locale.ROOT).contains(term))
            products.putIfAbsent(icon(row),row.item);
        var list=new ArrayList<>(products.entrySet());
        list.sort(Map.Entry.comparingByValue(String.CASE_INSENSITIVE_ORDER));
        pages(list.size(),6);
        if(list.isEmpty())p.mid("Нет предметов в истории",854,521,21,GRAY);
        for(int i=ui.offset;i<Math.min(ui.offset+6,list.size());i++){
            var entry=list.get(i);String key=entry.getKey();
            int y=361+(i-ui.offset)*49;
            if(key.equals(product)||ui.over(297,y,1139,47))p.box(297,y,1139,47,9,TINT);
            p.icon(key,312,y+8,32);
            p.fit(entry.getValue(),360,y+24,19,FG,514);
            p.fit(key,893,y+24,17,GRAY,524);
            ui.hit(297,y,1139,47,()->{product=key;escape();});
        }
    }

    // Group by local placement time. Unknown offline fill times count towards
    // completion totals only. An interval between observations is not a duration.
    record Stats(int total,int filled,int cancelled,int samples,double[] median,double[][] hours){}
    static Stats stats(List<Order> orders,String product,long now,int days,ZoneId zone){
        long from=days==0?0:now-days*86_400_000L;
        List<List<Long>> groups=new ArrayList<>();
        for(int i=0;i<14;i++)groups.add(new ArrayList<>());
        int total=0,filled=0,cancelled=0,samples=0;
        for(Order row:orders){
            if(product!=null&&!product.equals(icon(row)))continue;
            long stamp=row.started>0?row.started:row.updated;
            if(stamp<from||stamp>now)continue;
            total++;
            if("CANCELLED".equals(row.state)){cancelled++;continue;}
            if(!("FILLED".equals(row.state)||"FLIPPED".equals(row.state)||"CLAIMED".equals(row.state)))continue;
            filled++;
            if(!row.exact||row.filled!=row.quantity||row.started<=0||row.completed<=row.started||row.completed>now)continue;
            int side=row.buy?0:1;
            int hour=Instant.ofEpochMilli(row.started).atZone(zone).getHour();
            long elapsed=row.completed-row.started;
            groups.get(side).add(elapsed);groups.get(2+hour/4*2+side).add(elapsed);samples++;
        }
        double[] median=new double[2];
        double[][] hours=new double[6][2];
        for(int i=0;i<groups.size();i++){
            var group=groups.get(i);group.sort(null);
            int n=group.size();
            double minutes=n==0?0:(group.get((n-1)/2)+group.get(n/2))/120000d;
            if(i<2)median[i]=minutes;
            else hours[i/2-1][i%2]=minutes;
        }
        return new Stats(total,filled,cancelled,samples,median,hours);
    }
    private static String minutes(double n){
        if(n==0)return "—";
        return (n<1?"<1":number(Math.round(n*10)/10d))+" мин";
    }
    private void analytics(List<Order> orders){
        String name="Все предметы";
        if(product!=null){
            for(var row:orders)if(product.equals(icon(row))){name=row.item;break;}
        }
        p.bold("Скорость заполнения",300,251,31,FG);
        p.box(834,228,411,46,9,BLOCK);
        p.outline(834,228,411,46,9,ui.over(834,228,411,46)?ACC:LINE);
        if(product!=null)p.icon(product,848,235,32);else p.symbol(1,866,251,GRAY);
        p.fit(name,894,251,19,FG,295);
        p.line(1207,248,1215,255,ACC,3);p.line(1215,255,1223,248,ACC,3);
        ui.hit(834,228,411,46,()->{choosing=true;ui.query="";ui.offset=0;});
        int x=1260;
        for(int d:PERIODS){
            ui.button(d==0?"Все":""+d,x,228,41,46,d==period,()->period=d);x+=46;
        }
        p.end(period==0?"Вся история":"Период в днях",1435,290,14,GRAY);
        var stats=stats(orders,product,now,period,ZoneId.systemDefault());
        int resolved=stats.filled+stats.cancelled;
        p.box(295,308,1146,84,10,BLOCK);
        String[] titles={"Ордеров","Исполнено","Отменено","Доля исполнения"};
        String[] values={number(stats.total),number(stats.filled),number(stats.cancelled),
                resolved>0?format("%.1f%%",100d*stats.filled/resolved):"—"};
        int[] colors={FG,GREEN,RED,AMBER};
        for(int i=0;i<4;i++){
            int cx=437+i*287;
            if(i>0)p.line(cx-146,322,cx-146,378,LINE,1);
            p.mid(titles[i],cx,330,18,GRAY);
            p.mid(values[i],cx,365,27,colors[i]);
        }
        p.bold("Медиана по времени создания",300,432,24,FG);
        for(int i=0;i<2;i++){
            int cx=890+i*275;
            p.box(cx,424,18,18,4,i==0?ACC:GREEN);
            p.text((i==0?"Покупка  ·  ":"Продажа  ·  ")+minutes(stats.median[i]),cx+29,432,18,FG);
        }
        if(stats.samples==0){
            p.mid("Нет точных замеров за этот период",855,536,23,FG);
            p.mid("Для графика нужны время выставления и подтверждение заполнения в игре",855,583,18,GRAY);
        }else chart(stats);
        p.fit("Доля среди исполненных и отменённых   •   График по точным замерам ("+number(stats.samples)+")   •   Время местное",301,702,16,GRAY,1135);
    }
    private void chart(Stats stats){
        double max=0;
        for(var pair:stats.hours)max=Math.max(max,Math.max(pair[0],pair[1]));
        double unit=Math.pow(10,Math.floor(Math.log10(max/3)));
        double step=Math.max(1,Math.ceil(max/3/unit)*unit);
        for(int i=0;i<=3;i++){
            int y=639-i*54;
            p.end(number(step*i)+" мин",408,y,15,GRAY);
            p.line(421,y,1434,y,LINE,1);
        }
        for(int i=0;i<6;i++){
            int cx=506+i*169;
            p.mid(format("%02d–%02d",i*4,i*4+4),cx,663,17,GRAY);
            for(int side=0;side<2;side++){
                double value=stats.hours[i][side];
                if(value<=0)continue;
                int h=Math.clamp(Math.round(54*value/step),2,162);
                int x=cx-52+side*56;
                p.box(x,639-h,48,h,4,side==0?ACC:GREEN);
                if(ui.over(x,470,48,170))p.mid(minutes(value),x+24,627-h,15,FG);
            }
        }
    }
}
