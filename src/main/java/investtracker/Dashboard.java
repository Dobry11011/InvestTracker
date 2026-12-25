package investtracker;

import java.awt.image.BufferedImage;
import java.util.*;
import java.util.function.Function;
import static investtracker.Paint.*;

/** Pure client panel. No game input, commands or inventory actions. */
final class Dashboard {
    static final int W=1480,H=790;
    static final int ROWS=6;
    static final int AFK=7, ORDERS=8, ANALYTICS=9, ALERTS=10, DATA=11, SMART=12;
    static final String[] SIDE={"Обзор","Поиск флипов","Мои позиции","Избранное","Статистика","История","Настройки","AFK Bazaar","Мои ордера","Аналитика"};
    private static final int[] BZ_NAV={0,1,AFK,ORDERS,2,3,ANALYTICS,4,5,6}, AH_NAV={0,1,2,3,4,5,6};
    final OrderTracker orders;
    final OrderPanel orderPanel;
    final DataPanel dataPanel;
    final AlertPanel alertPanel;
    final AfkPanel afk;
    final Settings s;
    final Session session;
    final Market market;
    final Runnable close;
    private final List<Hit> hits=new ArrayList<>();
    record Hit(int x,int y,int w,int h,Runnable action){
        boolean includes(int px,int py){return px>=x && px<x+w && py>=y && py<y+h;}
    }
    int tab=1, offset, maximum, sort, liquidity;
    boolean auction, reset, filters;
    String field="",query="",buffer="",notice="";
    long notifyUntil;
    private Pick detail;
    private long detailTime;
    private Market.Options detailOptions;
    private Paint p;
    private int mx,my;
    int clickX;
    private long now;
    private Market.Page page;
    private Session.Snapshot stats;

    Dashboard(Settings s,Session session,Market market,Runnable close){
        this(s,session,market,close,new OrderTracker(s,session,market));
    }
    Dashboard(Settings s,Session session,Market market,Runnable close,OrderTracker orders){
        this.s=s;this.session=session;this.market=market;this.close=close;
        this.orders=orders;
        orderPanel=new OrderPanel(this);
        dataPanel=new DataPanel(this);
        alertPanel=new AlertPanel(this);
        afk=new AfkPanel(this);
    }
    void go(int i){
        tab=auction&&(i==AFK||i==ORDERS||i==ANALYTICS)?1:i;
        offset=0;reset=false;filters=false;detail=null;field="";query="";notice="";
        afk.dismiss();orderPanel.dismiss();dataPanel.dismiss();
    }
    void switchMarket(boolean ah){auction=ah;sort=0;liquidity=0;go(1);}
    boolean editing(){return !field.isEmpty();}
    void type(String t){
        if(field.startsWith("afk.")){afk.type(t);return;}
        if(field.equals("search")){if(query.length()<64)query+=t;offset=0;}
        else if(editing() && buffer.length()<12 && t.matches("[0-9]"))buffer+=t;
    }
    void backspace(){
        if(field.equals("search")){if(!query.isEmpty())query=query.substring(0,query.offsetByCodePoints(query.length(),-1));offset=0;}
        else if(!buffer.isEmpty())buffer=buffer.substring(0,buffer.offsetByCodePoints(buffer.length(),-1));
    }
    void confirm(){
        if(field.startsWith("afk.")){afk.confirm();return;}
        if(field.equals("search")){field="";return;}
        if(!editing())return;
        long n=buffer.isEmpty()?0:Long.parseLong(buffer);
        boolean budget=field.equals("budget");
        if(n<1 || n>(budget?15_000_000_000L:71680)){
            message(budget?"Введите сумму от 1 до 15 000 000 000":"Количество от 1 до 71 680");
            return;
        }
        if(budget)s.budget=n;else s.quantity=(int)n;
        field="";changed();
    }
    void escape(){
        if(editing()){field="";return;}
        if(reset){reset=false;return;}
        if(tab==AFK && afk.escape())return;
        if((tab==ORDERS||tab==ANALYTICS)&&orderPanel.escape())return;
        if(tab==DATA&&dataPanel.escape())return;
        if(tab==DATA||tab==SMART){go(6);return;}
        if(detail!=null){detail=null;return;}
        if(filters){filters=false;return;}
        close.run();
    }
    void message(String m){notice=m;notifyUntil=now+4500;}
    void changed(){
        s.save();offset=0;session.setBazaarTax(s.tax(market.quad));
    }
    void click(int x,int y){
        clickX=x;afk.release();alertPanel.release();
        if(field.startsWith("afk.")&&!buffer.isBlank()){
            confirm();
            if(editing())return;
        }
        field="";
        for(int i=hits.size()-1;i>=0;i--){
            Hit hit=hits.get(i);
            if(hit.includes(x,y)){hit.action.run();return;}
        }
    }
    void scroll(int dir){if(!editing()&&!reset)offset=Math.clamp(offset+dir,0,maximum);}
    void hit(int x,int y,int w,int h,Runnable action){hits.add(new Hit(x,y,w,h,action));}
    boolean over(int x,int y,int w,int h){return mx>=x && my>=y && mx<x+w && my<y+h;}
    void button(String name,int x,int y,int w,int h,boolean active,Runnable action){
        boolean hover=over(x,y,w,h);
        p.box(x,y,w,h,9,active?TINT:hover?0x2a2c3c:BLOCK);
        p.outline(x,y,w,h,9,active||hover?ACC:LINE);
        p.mid(name,x+w/2,y+h/2,18,active?ACC:FG);
        hit(x,y,w,h,action);
    }
    private void numeric(String id,int x,int y,int w){
        boolean selected=field.equals(id);
        String v=id.equals("budget")?number(s.budget):number(s.quantity)+" шт.";
        button(selected?buffer+"│":v,x,y,w,41,selected,()->{field=id;buffer="";});
    }

    void render(BufferedImage image, Function<String,BufferedImage> icons,int x,int y,long stamp){
        now=stamp;mx=x;my=y;
        page=market.feed(auction).page;
        stats=session.snapshot(auction,now);
        hits.clear();maximum=0;
        try(Paint paint=new Paint(image,icons)){
            p=paint;
            p.box(1,1,W-2,H-2,18,BG);
            p.outline(1,1,W-2,H-2,18,0x525769);
            chrome();
            if(reset) resetPanel();
            else if(detail!=null) detailPanel();
            else if(filters) settingsPanel(true);
            else switch(tab){
                case 1,3 -> finder();
                case 2 -> positions();
                case 5 -> history();
                case 6 -> settingsPanel(false);
                case AFK -> afk.draw(p,now);
                case ORDERS,ANALYTICS -> orderPanel.draw(p,now,tab==ANALYTICS);
                case DATA -> dataPanel.draw(p,now);
                case ALERTS,SMART -> alertPanel.draw(p,now,tab==SMART);
                default -> summary();
            }
            footer();
        }
    }
    private void chrome(){
        p.logo(32,40,12);p.bold("InvestTracker",95,40,33,FG);
        p.line(2,81,W-2,81,LINE,1);
        for(int i=0;i<2;i++){
            boolean ah=i==1,selected=auction==ah;
            int x=492+206*i;
            if(over(x,10,200,69))p.box(x,10,200,66,10,BLOCK);
            p.mid(ah?"Auction House":"Bazaar",x+100,40,25,selected?FG:GRAY);
            if(selected)p.box(x+8,77,184,4,2,ACC);
            hit(x,6,200,74,()->switchMarket(ah));
        }
        p.symbol(13,1273,41,tab==ALERTS||over(1243,10,60,60)?ACC:GRAY);
        if(orders.alerts.notices.stream().anyMatch(n->!n.read))p.dot(1284,29,5,ACC);
        hit(1243,10,60,60,()->go(ALERTS));
        p.symbol(6,1350,41,over(1320,10,60,60)?ACC:GRAY);
        hit(1320,10,60,60,()->go(6));
        p.mid("×",1429,38,36,over(1400,10,60,60)?RED:GRAY);hit(1400,10,60,60,close);
        p.box(2,82,256,649,0,0x151720);
        p.line(258,82,258,732,LINE,1);
        int[] nav=auction?AH_NAV:BZ_NAV;
        for(int row=0;row<nav.length;row++){
            int i=nav[row];
            int at=auction?108+row*61:100+row*46,h=auction?53:44;
            boolean active=tab==i||i==6&&(tab==SMART||tab==DATA);
            if(i==6)at+=auction?24:6;
            if(active||over(14,at,230,h))p.box(14,at,230,h,10,active?TINT:BLOCK);
            int color=active?ACC:FG;
            p.symbol(i==ORDERS?14:i==ANALYTICS?15:i,46,at+h/2,color);p.bold(SIDE[i],74,at+h/2,20,color);
            int index=i;hit(14,at,230,h,()->go(index));
        }
        p.line(26,575,230,575,LINE,1);
        p.symbol(5,42,606,GRAY);p.text("Сессия",67,606,20,GRAY);
        p.bold(timer(stats.seconds()),30,649,34,FG);
        button("Сбросить",30,678,176,40,false,()->reset=true);
        String[] titles={"Бюджет", "Прибыль сессии ≈","Позиции",auction?"Резерв AH":"Налог Bazaar"};
        String[] values={money(s.budget),delta(stats.profit()),""+session.holdings(auction).size(),
                auction?s.ahFee+"%":number(s.tax(market.quad)*100)+"%" + (s.derpy==0&&!market.mayorKnown?" *":"")};
        if(tab==AFK){
            titles[0]=s.afk.config.wallet?"Кошелёк":"Лимит вручную";
            values[0]=s.afk.config.wallet?(s.afk.purse<0?"—":money(s.afk.purse)):money(s.afk.config.limit);
            titles[2]="Слоты в планах";
            values[2]=s.afk.used()+" / "+(14+7*s.level);
        }else if(tab==ORDERS||tab==ANALYTICS){
            titles[0]="Кошелёк";values[0]=s.afk.purse<0?"—":money(s.afk.purse);
            titles[2]="Занято слотов";values[2]=orders.slots()+" / "+(14+7*s.level);
        }
        for(int i=0;i<4;i++){
            int x=302+i*289;
            if(i>0)p.line(x-26,114,x-26,179,LINE,2);
            p.text(titles[i],x,122,20,GRAY);
            p.bold(values[i],x,165,33,i==1?stats.profit()<0?RED:GREEN:FG);
        }
        p.line(280,205,1450,205,LINE,1);
    }
    private void footer(){
        Market.Feed f=market.feed(auction);
        boolean old=page==null||page.old(now);
        p.line(1,731,W-2,731,LINE,1);
        String status=f.busy?"Обновление…":!f.error.isBlank()?f.error:page==null?"Ожидание API":old?"Устарело":"API подключён";
        p.dot(36,760,6,f.busy?ACC:old||!f.error.isBlank()?AMBER:GREEN);
        p.text(status,55,760,17,FG);
        String msg=auction?"BIN · выборка, не весь рынок":"Доход и сроки — оценка, сверяй цены в игре";
        if(s.derpy==0 && !market.mayorKnown && !auction) msg="* Мэр не подтверждён. Проверь налог в настройках";
        if(field.equals("budget")||field.equals("quantity")||field.startsWith("afk."))msg="Новое значение • Enter — принять, Esc — отменить";
        if(tab==AFK&&s.afk.readError)msg="Файл портфелей повреждён. Сохранение отключено";
        if(orders.profile.endsWith(":unknown"))msg="Профиль не определён • Настройки → Управление данными";
        if(now<notifyUntil&&!notice.isEmpty())msg=notice;
        if(!orders.error.isEmpty())msg=orders.error;
        if(s.ioError)msg="Не удалось сохранить настройки";
        p.mid(msg,760,760,17,GRAY);
        if(page!=null)p.end("Снимок · "+Math.max(0,(now-page.updated())/1000)+" с назад",1442,760,17,old?AMBER:GRAY);
    }
    private void resetPanel(){
        p.bold("Сбросить сессию обоих рынков?",304,289,32,FG);
        p.text("Сбросятся таймер, показатели сессии и себестоимость оставшихся покупок.",304,350,22,GRAY);
        p.text("Ордера, портфели и архив сделок в SQLite сохранятся.",304,390,22,GRAY);
        button("Отмена",304,452,185,48,false,()->reset=false);
        button("Сбросить сессию",508,452,215,48,true,()->{session.reset();go(1);});
    }
    private void heading(String name){p.bold(name,300,253,32,FG);}
    private void titleLine(String name,String note){heading(name);p.text(note,301,300,20,GRAY);}
    private record Pick(String name, String id, String key, double profit,double roi,double score,
                        Bazaar.Flip flip,Auctions.Deal deal){}
    private List<Pick> picks(){
        List<Pick> list=new ArrayList<>();
        if(page==null)return list;
        for(var f:page.flips()){
            if(f.risk()>s.maxRisk || (liquidity==1 && f.liquidity().equals("Низкая")) ||
                    (liquidity==2 && !f.liquidity().equals("Высокая")))continue;
            list.add(new Pick(f.name(),f.id(),"bz."+f.id(),f.profit(),f.roi(),f.hourly(),f,null));
        }
        for(var d:page.deals())if(d.end()>now)list.add(new Pick(d.name(),d.tier(),"ah."+d.name(),d.profit(),d.roi(),d.profit(),null,d));
        String search=query.toLowerCase(Locale.ROOT).trim();
        list.removeIf(v->v.roi()<s.minRoi || tab==3 && !s.favorites.contains(v.key())
                || !(v.name()+" "+v.id()).toLowerCase(Locale.ROOT).contains(search));
        if(sort==1)list.sort(Comparator.comparingDouble(Pick::roi).reversed());
        if(sort==2)list.sort(Comparator.comparingDouble(Pick::profit).reversed());
        if(sort==3 && !auction)list.sort(Comparator.comparingDouble(v->v.flip().risk()));
        return list;
    }
    private void finder(){
        heading(tab==3?"Избранное":"Поиск флипов");
        boolean typing=field.equals("search");
        p.box(756,231,462,44,9,BLOCK);
        p.outline(756,231,462,44,9,typing?ACC:LINE);
        p.symbol(1,782,253,GRAY);
        p.fit(query.isEmpty()&&!typing?"Поиск предмета":query+(typing?"│":""),805,253,19,query.isEmpty()?GRAY:FG,356);
        hit(756,231,462,44,()->field="search");
        if(!query.isEmpty()){p.mid("×",1192,252,22,GRAY);hit(1170,230,48,45,()->{query="";offset=0;});}
        button("Фильтры",1238,231,190,44,s.minRoi>0||!auction&&(s.maxRisk<100||liquidity!=0),()->filters=true);
        if(auction){
            p.text(page==null?"Выборка BIN":"BIN · страница 1 из "+page.pages()+"   /   "+page.size()+" лотов",300,317,19,GRAY);
        } else {
            p.text("Партия до",300,317,20,GRAY);
            numeric("quantity",415,296,170);
        }
        String[] sorts={auction?"По прибыли":"По выгоде в час","По ROI","По прибыли","По риску"};
        button(sorts[sort]+"   ↓",1162,296,266,41,false,()->{sort=(sort+1)%(auction?2:4);offset=0;});
        p.box(286,357,1160,42,8,BLOCK);
        String[] headers=auction?new String[]{"Предмет","Цена BIN","След. BIN","Продавцы","Прибыль ≈","ROI"}:
            new String[]{"Предмет","Прибыль","ROI","Ликвидность","Примерное время","Монет/ч ≈"};
        int[] cols={310,696,834,1001,1209,1378};
        p.bold(auction?headers[0]:"Предмет  /  Партия",cols[0],378,18,GRAY);
        for(int i=1;i<6;i++)p.mid(headers[i],cols[i],378,18,i==5?ACC:GRAY);
        if(page==null||!page.options().equals(market.options(s))){
            blank(market.feed(auction).error.isEmpty()?"Загрузка данных Hypixel…":"Рынок недоступен. Повтор через 2 мин.");
            return;
        }
        List<Pick> picks=picks();
        if(picks.isEmpty())blank(tab==3?"Здесь появятся отмеченные товары, прошедшие фильтры":"Подходящих предложений пока нет");
        pager(picks.size());
        for(int i=offset;i<Math.min(offset+ROWS,picks.size());i++){
            Pick v=picks.get(i);
            int y=423+(i-offset)*47;
            if(over(288,y-23,1160,46))p.box(287,y-22,1160,44,7,0x242431);
            p.line(292,y+23,1440,y+23,LINE,1);
            p.icon(auction?v.deal().itemId():v.id(),303,y-16,32);
            p.fit(v.name(),347,auction?y:y-9,19,s.favorites.contains(v.key())?ACC:FG,275);
            if(!auction)p.text(number(v.flip().quantity())+" шт.    ·    "+money(v.flip().buy()*v.flip().quantity())+" монет",
                    348,y+11,15,GRAY);
            if(auction){
                var d=v.deal();
                p.mid(money(d.price()),cols[1],y,19,FG);
                p.mid(money(d.comparable()),cols[2],y,19,FG);
                p.mid(""+d.samples(),cols[3],y,19,GRAY);
                p.mid(delta(d.profit()),cols[4],y,20,GREEN);
                p.mid(format("%.2f%%",v.roi()),cols[5],y,19,ACC);
            }else{
                var f=v.flip();
                p.mid(delta(f.profit()),cols[1],y,20,GREEN);
                p.mid(format("%.2f%%",f.roi()),cols[2],y,19,FG);
                int tint=switch(f.liquidity()){case "Высокая"->GREEN;case "Средняя"->AMBER;default->RED;};
                p.dot(cols[3]-62,y,6,tint);
                p.text(f.liquidity(),cols[3]-46,y,19,FG);
                p.mid(duration(f.minMinutes(),f.maxMinutes()),cols[4],y,18,FG);
                p.mid(money(v.score()),cols[5],y,20,ACC);
            }
            hit(288,y-23,1160,46,()->{detail=v;detailTime=page.updated();detailOptions=page.options();});
        }
    }
    private void pager(int count){
        maximum=Math.max(0,count-ROWS);offset=Math.min(offset,maximum);
        if(count==0)return;
        p.text((offset+1)+"–"+Math.min(count,offset+ROWS)+" из "+count,303,705,17,GRAY);
        if(maximum>0){
            if(offset>0)button("‹",1332,689,45,32,false,()->scroll(-ROWS));
            if(offset<maximum)button("›",1389,689,45,32,false,()->scroll(ROWS));
        }
    }
    private void blank(String msg){p.mid(msg,861,515,21,GRAY);}

    private void info(String label,String value,int col,int row,int color){
        int x=303+col*565,y=328+row*78;
        p.text(label,x,y,18,GRAY);p.fit(value,x,y+31,23,color,542);
    }
    private void detailPanel(){
        Pick v=detail;
        p.icon(auction?v.deal().itemId():v.id(),298,232,40);
        p.fit(v.name(),357,253,28,FG,600);
        boolean starred=s.favorites.contains(v.key());
        button(starred?"Убрать из избранного":"В избранное",971,231,280,43,starred,()->{
            if(!s.favorites.remove(v.key()))s.favorites.add(v.key());s.save();
        });
        button("Назад",1270,231,151,43,false,()->detail=null);
        if(auction){
            var d=v.deal();
            info("Цена BIN",number(d.price()),0,0,FG);
            info("Следующий BIN в выборке",number(d.comparable()),1,0,FG);
            info("Прибыль при продаже на 1 монету дешевле",delta(v.profit()),0,1,GREEN);
            info("ROI с резервом на комиссии",format("%.2f%%",v.roi()),1,1,ACC);
            info("Продавцов в выборке",number(d.samples()),0,2,FG);
            info("Редкость",d.tier(),1,2,FG);
            info("ID аукциона",d.uuid(),0,3,FG);
            info("Резерв на комиссии",number(detailOptions.ahFee()*100)+"%",1,3,GRAY);
            p.text("Сравнение только по первой странице. Проверь весь рынок и свойства предмета в игре.",303,648,19,AMBER);
        }else{
            var f=v.flip();
            info("Buy Order за штуку",number(f.buy()),0,0,FG);
            info("Sell Offer за штуку",number(f.sell()),1,0,FG);
            info("Партия и вложения",number(f.quantity())+" шт.   ·   "+number(f.buy()*f.quantity()),0,1,FG);
            info("Прибыль после налога "+number(detailOptions.tax()*100)+"%",delta(v.profit())+format("    %.2f%%",v.roi()),1,1,GREEN);
            info("Примерное время покупки и продажи",duration(f.minMinutes(),f.maxMinutes()),0,2,ACC);
            info("Потеря при срочной продаже",money(f.exitLoss()),1,2,RED);
            info("За 7 дней · мгновенные покупки / продажи",number(f.buysWeek())+" / "+number(f.sellsWeek()),0,3,FG);
            info("Ликвидность и индекс риска",f.liquidity()+"   ·   "+Math.round(f.risk())+" / 100",1,3,AMBER);
            p.fit("ID   "+f.id(),303,646,18,GRAY,1100);
        }
        boolean stale=now-detailTime>180000 || page==null || page.updated()!=detailTime ||
                !detailOptions.equals(market.options(s)) || auction && v.deal().end()<=now;
        p.text(stale?"Снимок изменился или устарел. Вернись к списку для новой оценки.":
                "Снимок при открытии карточки   ·   "+Math.max(0,(now-detailTime)/1000)+" с назад",303,699,18,stale?AMBER:GRAY);
    }
    private void choices(String title,int y,String[] choices,int current,java.util.function.IntConsumer set){
        p.text(title,300,y+21,21,FG);
        int w=745/choices.length;
        for(int i=0;i<choices.length;i++){
            int key=i;
            button(choices[i],640+i*w,y,w-14,42,i==current,()->{set.accept(key);changed();});
        }
    }
    private void settingsPanel(boolean compact){
        heading(compact?"Фильтры":"Настройки");
        button("Готово",1250,230,176,43,false,()->{if(compact)filters=false;else go(1);});
        p.text("Бюджет на одну сделку",300,323,21,FG);
        numeric("budget",640,302,245);
        p.text("В монетах, подтверждение Enter",917,323,18,GRAY);
        if(compact){
            var roi=List.of(0,1,3,5,10);
            choices("Минимальный ROI",374,new String[]{"0%","1%","3%","5%","10%"},roi.indexOf(s.minRoi),i->s.minRoi=roi.get(i));
            if(auction){p.text("Показаны только BIN с тремя и более продавцами сопоставимого предмета.",300,502,20,GRAY);return;}
            choices("Ликвидность",446,new String[]{"Любая","От средней","Высокая"},liquidity,i->liquidity=i);
            var risks=List.of(25,40,60,100);
            choices("Индекс риска до",518,new String[]{"25","40","60","100"},risks.indexOf(s.maxRisk),i->s.maxRisk=risks.get(i));
            p.text("Чем выше индекс, тем уязвимее сделка. Это оценка риска по стакану и обороту.",300,624,19,GRAY);
            button("Сбросить фильтры",300,662,243,42,false,()->{s.maxRisk=100;s.minRoi=liquidity=0;changed();});
            return;
        }
        choices("Bazaar Flipper",366,new String[]{"Нет · 1,25%","I · 1,125%","II · 1%"},s.level,i->s.level=i);
        choices("Налог Derpy",431,new String[]{"Авто","Обычный","×4"},s.derpy,i->s.derpy=i);
        p.text("Резерв на комиссии AH",300,517,21,FG);
        step(640,496,s.ahFee+"%",()->{s.ahFee=Math.max(0,s.ahFee-1);changed();},()->{s.ahFee=Math.min(30,s.ahFee+1);changed();});
        p.text("Для оценки BIN, не точный налог",926,517,18,GRAY);
        p.text("HUD в торговых меню",300,582,21,FG);
        button(s.hud?"Включён":"Выключен",640,561,211,42,s.hud,()->{s.hud=!s.hud;changed();});
        p.text("Масштаб",899,582,20,GRAY);
        step(1015,561,s.hudScale+"%",()->{s.hudScale=Math.max(65,s.hudScale-5);changed();},()->{s.hudScale=Math.min(125,s.hudScale+5);changed();});
        if(!compact){
            button("Умные уведомления",300,643,278,46,false,()->go(SMART));
            button("Управление данными",596,643,278,46,false,()->go(DATA));
            p.text("Профиль, резервные копии и экспорт",905,666,18,GRAY);
        }
    }
    private void step(int x,int y,String val,Runnable minus,Runnable plus){
        button("−",x,y,52,42,false,minus);p.mid(val,x+116,y+21,20,FG);button("+",x+180,y,52,42,false,plus);
    }
    private void positions(){
        titleLine("Мои позиции","Купленные предметы, по которым ещё не учтена полная продажа.");
        var rows=session.holdings(auction);
        if(rows.isEmpty())blank("Открытых позиций за эту сессию пока нет");
        pager(rows.size());
        p.bold("Предмет",302,359,19,GRAY);p.mid("Куплено",815,359,19,GRAY);
        p.mid("Продано",1015,359,19,GRAY);p.end("Остаток по себестоимости",1420,359,19,GRAY);
        for(int i=offset;i<Math.min(rows.size(),offset+ROWS);i++){
            int y=410+(i-offset)*49;var row=rows.get(i);
            p.line(300,y-24,1428,y-24,LINE,1);
            p.icon(row.name(),303,y-16,32);p.fit(row.name(),348,y,20,FG,400);p.mid(number(row.bought()),815,y,19,FG);
            p.mid(number(row.sold()),1015,y,19,FG);p.end(money(row.cost()),1420,y,20,ACC);
        }
    }
    private void history(){
        titleLine("История","До 200 последних операций за сессию. Продажи без цены покупки в прибыль не входят.");
        var rows=session.history(auction);
        if(rows.isEmpty())blank("Нет распознанных операций");
        pager(rows.size());
        for(int i=offset;i<Math.min(rows.size(),offset+ROWS);i++){
            int y=370+(i-offset)*54;
            p.line(300,y-26,1428,y-26,LINE,1);
            p.fit(rows.get(i),305,y,19,FG,1125);
        }
    }
    private void summary(){
        heading(SIDE[tab]+"  /  "+(auction?"Auction House":"Bazaar"));
        if(tab==0){
            info("Предложений до фильтров",page==null?"—":number(auction?page.deals().size():page.flips().size()),0,0,ACC);
            info(auction?"Лотов в выборке":"Товаров в снимке",page==null?"—":number(page.size()),1,0,FG);
            info("Текущий рынок · открытые позиции",""+session.holdings(auction).size(),0,1,FG);
            info("Остаток по себестоимости",money(stats.invested()),1,1,FG);
            info("Последняя операция",stats.item().isEmpty()?"—":stats.item(),0,2,FG);
            info("Прогресс",stats.total()==0?"—":stats.stage()+"   "+stats.done()+" / "+stats.total(),1,2,ACC);
            button("Поиск флипов",304,594,233,46,true,()->go(1));
            button("Настройки",555,594,215,46,false,()->go(6));
        }else{
            Session.Snapshot all=session.snapshot(now);
            info("Доход на этом рынке за час",stats.seconds()<60?"—":money(stats.profit()*3600/stats.seconds()),0,0,ACC);
            info("Закрытые позиции",""+stats.completed(),1,0,FG);
            info("Остаток по себестоимости",money(stats.invested()),0,1,FG);
            info("Длительность сессии",timer(stats.seconds()),1,1,FG);
            info("Оба рынка · прибыль ≈",delta(all.profit()),0,2,all.profit()>=0?GREEN:RED);
            info("Оба рынка · вложено",money(all.invested()),1,2,FG);
            p.text("Учитываются подтверждённые операции из чата. Пропуски сообщений снижают точность.",304,601,19,GRAY);
            p.text("Расходы на размещение AH могут отсутствовать в сообщениях.",304,643,19,GRAY);
        }
    }
}
