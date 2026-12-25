package investtracker;

import com.google.gson.JsonObject;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import static investtracker.AfkBook.*;
import static investtracker.AfkPlanner.*;
import static investtracker.Paint.*;

/** AFK Bazaar uses the same texture, hit map, editor and navigation as the other tabs. */
final class AfkPanel {
    private static final String[] TABS={"Настройка","Портфель","Мои портфели","Overnight Flip"};
    private static final String[] STRATEGIES={"Safe","Balanced","Aggressive","High Fill","Custom"};
    private static final int[] COLORS={ACC,0x86b8ff,GREEN,AMBER,0xed93ba};
    private static final DateTimeFormatter CLOCK=DateTimeFormatter.ofPattern("HH:mm");
    private final Dashboard ui;
    private final AfkBook book;
    private Paint p;
    private long now;
    private Plan manage;
    private Position detail;
    private boolean deleting,verify,prices,choosing;
    private CompletableFuture<Plan> pending;
    private Consumer<String> setter;
    private String validation="";
    private boolean slider;

    AfkPanel(Dashboard ui){this.ui=ui;book=ui.s.afk;}
    private static String strategy(Config c){return STRATEGIES[c.strategy.ordinal()];}
    private static String time(long at){
        return CLOCK.format(Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault()));
    }
    private static String length(int minutes){return minutes/60+" ч "+minutes%60+" мин";}
    void dismiss(){
        manage=null;detail=null;verify=prices=deleting=slider=choosing=false;ui.offset=0;
        pending=null;
    }
    boolean escape(){
        if(choosing){choosing=false;ui.offset=0;return true;}
        if(deleting){deleting=false;return true;}
        if(prices){prices=false;return true;}
        if(manage==null&&detail==null&&!verify)return false;
        dismiss();return true;
    }
    private void tab(int view){dismiss();book.view=view;}
    private void button(String label,int x,int y,int w,int h,boolean on,Runnable action){
        ui.button(label,x,y,w,h,on,action);
    }
    private void primary(String label,int x,int y,int w,Runnable action){
        p.box(x,y,w,50,10,ui.over(x,y,w,50)?0xc6b7ff:ACC);
        p.mid(label,x+w/2,y+25,22,BG);
        ui.hit(x,y,w,50,action);
    }
    private void input(String key,String value,int x,int y,int w,Consumer<String> change){
        String id="afk."+key;
        boolean active=ui.field.equals(id);
        boolean hover=ui.over(x,y,w,42);
        p.box(x,y,w,42,8,active?TINT:BLOCK);
        p.outline(x,y,w,42,8,active||hover?ACC:LINE);
        p.fit(active?ui.buffer+"│":value,x+14,y+21,19,active?ACC:FG,w-24);
        ui.hit(x,y,w,42,()->{ui.field=id;ui.buffer="";setter=change;validation="";});
    }
    void type(String s){
        if(ui.field.equals("afk.name")){
            if(ui.buffer.length()+s.length()<=24)ui.buffer+=s;
        }else if(ui.buffer.length()<12){
            if(s.matches("[0-9]"))ui.buffer+=s;
            else if(ui.field.startsWith("afk.paid") && (s.equals(".")||s.equals(",")) &&
                    !ui.buffer.contains("."))ui.buffer+=".";
        }
    }
    void confirm(){
        if(ui.buffer.isBlank()){ui.field="";return;}
        validation="";
        try{setter.accept(ui.buffer.strip());}
        catch(NumberFormatException e){validation="Проверь значение";}
        if(validation.isEmpty())ui.field="";
        else ui.message(validation+" • Esc для отмены");
    }
    private long numberIn(String text,long min,long max){
        long n=Long.parseLong(text);
        if(n<min||n>max){validation="Допустимо от "+number(min)+" до "+number(max);return min;}
        return n;
    }
    private int free(){return book.free(ui.s.level);}
    private void pages(int count,int size,int x,int y){
        ui.maximum=Math.max(0,count-size);
        ui.offset=Math.clamp(ui.offset,0,ui.maximum);
        if(count<=size)return;
        button("‹",x,y,42,38,false,()->ui.scroll(-size));
        p.mid((ui.offset+1)+"–"+Math.min(count,ui.offset+size)+" / "+count,x+110,y+19,16,GRAY);
        button("›",x+178,y,42,38,false,()->ui.scroll(size));
    }

    void draw(Paint paint,long now){
        this.p=paint;this.now=now;
        if(pending!=null && pending.isDone())finish();
        p.line(288,258,1445,258,LINE,1);
        for(int i=0;i<4;i++){
            int x=294+248*i,idx=i;
            boolean active=book.view==i;
            p.mid(TABS[i],x+116,232,21,active?FG:ui.over(x,206,232,52)?ACC:GRAY);
            if(active)p.box(x+4,255,224,4,2,ACC);
            ui.hit(x,207,232,50,()->tab(idx));
        }
        if(pending!=null){p.mid("Сравниваю объёмы, цены и риски…",863,466,26,ACC);return;}
        if(manage!=null){manager(manage);return;}
        if(detail!=null){details(detail);return;}
        if(verify){checkOrders(book.current);return;}
        switch(book.view){
            case 1 -> portfolio(book.current);
            case 2 -> portfolios();
            case 3 -> overnight(book.current);
            default -> setup(book.config);
        }
    }
    private void setTime(int hours,int minutes){
        if(hours>168||minutes>59||hours*60+minutes>WEEK)validation="Срок до 168 ч, минуты от 0 до 59";
        else book.config.minutes=hours*60+minutes;
    }
    void drag(int x){
        if(slider)book.config.reserve=Math.clamp(Math.round((x-1040)*99f/300),0,99);
    }
    void release(){slider=false;}
    private void setup(Config c){
        p.bold("Настройка AFK Bazaar",299,295,31,FG);
        p.text("Название",1027,295,18,GRAY);
        input("name",c.name,1130,274,299,t->c.name=t);
        for(var s:Strategy.values()){
            int i=s.ordinal(),x=300+i*226;
            boolean on=s==c.strategy;
            button(STRATEGIES[i],x,335,220,47,on,()->c.strategy=s);
            if(on)p.symbol(10,x+35,358,ACC);
        }
        p.symbol(5,317,419,ACC);p.bold("Время отсутствия",345,419,22,FG);
        p.line(829,404,829,627,LINE,1);
        input("hour",format("%02d ч",c.minutes/60),301,448,225,t->
            setTime((int)Math.min(169,Long.parseLong(t)),c.minutes%60));
        input("min",format("%02d мин",c.minutes%60),545,448,232,t->
            setTime(c.minutes/60,(int)Math.min(60,Long.parseLong(t))));
        p.text("Возвращение в "+time(now+60_000L*c.minutes)+"   ·   до 7 дней",302,513,18,GRAY);
        p.bold("Свободные слоты",301,563,20,FG);
        c.slots=Math.min(c.slots,Math.max(1,free()));
        button("−",580,542,49,42,false,()->c.slots=Math.max(1,c.slots-1));
        p.mid(""+Math.min(free(),c.slots),678,563,21,FG);
        button("+",728,542,49,42,false,()->c.slots=Math.max(1,Math.min(free(),c.slots+1)));
        p.text("По планам доступно "+free()+"   ·   проверь Manage Orders",302,608,17,GRAY);
        p.bold("Источник средств",878,419,22,FG);
        button("Кошелёк",878,448,269,42,c.wallet,()->c.wallet=true);
        button("Вручную",1157,448,272,42,!c.wallet,()->c.wallet=false);
        p.text("Лимит",878,526,20,FG);
        input("limit",number(c.limit),1030,505,399,t->{
            long amount=numberIn(t,1,LIMIT);if(validation.isEmpty())c.limit=amount;
        });
        p.text("Резерв",878,577,20,FG);
        int fill=Math.round(300*c.reserve/99f);
        p.box(1040,574,300,6,3,LINE);p.box(1040,574,fill,6,3,ACC);
        p.dot(1040+fill,577,10,ACC);p.end(c.reserve+"%",1428,577,19,FG);
        ui.hit(1029,558,322,38,()->{slider=true;drag(ui.clickX);});
        if(c.strategy==Strategy.CUSTOM){
            p.text("Мин. ROI",878,616,17,GRAY);input("roi",c.minRoi+"%",975,595,110,t->{
                int n=(int)numberIn(t,0,100);if(validation.isEmpty())c.minRoi=n;
            });
            p.text("Риск до",1144,616,17,GRAY);input("risk",""+c.maxRisk,1241,595,188,t->{
                int n=(int)numberIn(t,0,100);if(validation.isEmpty())c.maxRisk=n;
            });
        }else{
            String hint=switch(c.strategy){
                case SAFE -> "Низкий риск и небольшие партии";
                case AGGRESSIVE -> "Приоритет прибыли при повышенном риске";
                case HIGH_FILL -> "Приоритет скорости исполнения обеих заявок";
                default -> "Баланс прибыли, скорости и риска";
            };
            p.text(hint,878,614,17,GRAY);
        }
        p.line(296,649,1432,649,LINE,1);
        p.bold("На закупку",300,687,23,FG);
        if(book.available()<0)p.bold("Кошелёк не виден • выбери «Вручную»",470,687,19,AMBER);
        else p.bold(money(book.budget()),470,687,29,GREEN);
        if(book.current!=null && (book.current.status!=Status.PLANNED ||
                book.current.rows.stream().anyMatch(r->r.filled>0))){
            primary("Создать новый план",998,662,431,()->{
                book.current=null;
                c.name="Портфель "+(book.saved.size()+1);
                ui.message("Новый план. Проверь слоты и нажми «Сформировать портфель»");
            });
        }else primary("Сформировать портфель",998,662,431,this::generate);
    }

    private JsonObject fresh(){
        var raw=ui.market.bz.raw;
        if(raw==null||!raw.has("lastUpdated"))return null;
        long age=now-raw.get("lastUpdated").getAsLong();
        if(age>180_000||age< -90_000)return null;
        return raw;
    }
    private void generate(){
        Config c=book.config.copy();
        Plan old=book.current;
        if(old!=null && (old.status!=Status.PLANNED || old.rows.stream().anyMatch(r->r.filled>0))){
            ui.message("Для активного портфеля создай новый план через «Мои портфели»");return;
        }
        if(!c.valid()){ui.message("Задай время от 1 минуты до 7 дней");return;}
        if(free()<c.slots){ui.message("Нет свободных слотов. Проверь планы и уровень Bazaar Flipper");return;}
        long funds=book.available(), budget=book.budget();
        if(budget<1){ui.message("Проверь баланс и лимит или выбери «Вручную»");return;}
        JsonObject raw=fresh();
        if(raw==null){ui.message("Нужен свежий снимок Bazaar. Дождись обновления API");return;}
        double tax=ui.s.tax(ui.market.quad);
        List<Pick> locks=old==null?List.of():old.rows.stream().filter(r->r.locked).map(r->r.pick).toList();
        if(!locks.isEmpty() && old.tax!=tax){
            ui.message("Налог изменился. Сними замки для пересчёта");return;
        }
        long start=now;
        pending=CompletableFuture.supplyAsync(()->{
            var picks=AfkPlanner.plan(raw,budget,c.slots,c.minutes,tax,c.strategy,c.minRoi,c.maxRisk,locks);
            if(picks.isEmpty())return null;
            Plan plan=new Plan(c,start,raw.get("lastUpdated").getAsLong(),funds,tax,picks);
            if(old!=null)plan.id=old.id;
            for(var row:plan.rows)row.locked=locks.contains(row.pick);
            return plan;
        });
    }
    private void finish(){
        Plan result;
        try{result=pending.join();}
        catch(RuntimeException e){ui.message("Ошибка расчёта. Проверь данные рынка");return;}
        finally{pending=null;}
        if(result==null){ui.message("Нет подходящих сделок. Проверь замки, бюджет, время и риск");return;}
        if(result.tax!=ui.s.tax(ui.market.quad)||now-result.stamp>180000||result.cost()>book.budget()+.001){
            ui.message("Условия изменились. Запусти расчёт ещё раз");return;
        }
        book.select(result);tab(1);
    }

    private boolean save(Plan plan){
        if(plan.slots()>book.free(ui.s.level) && plan==book.current){
            ui.message("Проверь занятые слоты и уровень Bazaar Flipper");return false;
        }
        if(!book.save(plan)){ui.message("Не удалось записать файл портфелей");return false;}
        ui.message("Портфель сохранён на этом компьютере");return true;
    }
    private void empty(){
        p.mid("Сначала сформируй портфель",860,432,27,FG);
        primary("К настройке",702,484,316,()->tab(0));
    }

    private void portfolio(Plan plan){
        if(plan==null){empty();return;}
        var c=plan.options;
        p.fit(c.name,300,293,30,FG,295);
        p.box(610,275,150,36,9,TINT);p.mid(strategy(c),685,293,19,ACC);
        p.text(length(c.minutes),780,293,19,GRAY);
        boolean saved=book.saved.contains(plan);
        if(plan.status==Status.PLANNED && plan.rows.stream().noneMatch(r->r.filled>0)){
            button("    Пересобрать",1203,273,225,42,false,this::generate);
            p.symbol(11,1236,294,ACC);
        }
        else button("К сверке",1203,273,225,42,true,()->tab(3));
        String[] labels={"Вложения","Остаток","Потенциал"};
        String[] sums={money(plan.cost()),money(plan.funds-plan.cost()),delta(plan.potential())};
        for(int i=0;i<3;i++){
            int x=301+i*379;
            p.text(labels[i],x,344,19,GRAY);
            p.bold(sums[i],x+140,344,24,i==2?GREEN:FG);
        }
        p.box(290,375,1153,39,7,BLOCK);
        String[] headings={"Кол-во","Закупка","Вложение","Прибыль ≈","AFK Score"};
        int[] xs={699,848,1007,1162,1316};
        p.bold("Предмет",309,394,18,GRAY);
        for(int i=0;i<xs.length;i++)p.mid(headings[i],xs[i],394,18,GRAY);
        pages(plan.rows.size(),5,289,674);
        for(int i=ui.offset;i<Math.min(ui.offset+5,plan.rows.size());i++){
            Position row=plan.rows.get(i);
            var f=row.flip();
            int y=437+46*(i-ui.offset);
            if(ui.over(292,y-22,1147,44))p.box(292,y-22,1147,44,8,BLOCK);
            p.icon(f.id(),305,y-16,32);p.fit(f.name(),350,y,19,FG,284);
            p.mid(number(f.quantity()),xs[0],y,19,FG);
            p.mid(number(f.buy()),xs[1],y,18,FG);
            p.mid(money(row.cost()),xs[2],y,19,FG);
            p.mid(delta(f.profit()),xs[3],y,19,GREEN);
            p.mid(""+row.pick.score(),xs[4],y,20,ACC);
            p.lock(1411,y,row.locked,row.locked||ui.over(1385,y-22,53,44)?ACC:GRAY);
            p.line(299,y+23,1434,y+23,LINE,1);
            ui.hit(293,y-22,1092,44,()->detail=row);
            ui.hit(1385,y-22,53,44,()->{
                row.locked=!row.locked;
                if(saved&&!save(plan)){row.locked=!row.locked;return;}
                ui.message(row.locked?"Замок сохранит партию и прежнюю оценку при пересборке":"Позиция разблокирована");
            });
        }
        boolean stale=now-plan.stamp>180000 || plan.tax!=ui.s.tax(ui.market.quad);
        String note=stale?"Оценка устарела • сверь цены":plan.rows.stream().anyMatch(r->r.locked)?
            "Замки сохраняют старые цены": "Ордера выставляются вручную";
        p.text(note,ui.maximum>0?533:302,693,18,stale?AMBER:GRAY);
        if(saved)primary("Управлять портфелем",1050,667,379,()->manage=plan);
        else primary("Сохранить портфель",1050,667,379,()->{if(save(plan))tab(2);});
    }

    private void details(Position row){
        var f=row.flip();
        p.icon(f.id(),301,280,40);p.fit(f.name(),359,298,28,FG,790);
        button("Назад",1243,277,184,42,false,()->detail=null);
        String[] labels={"Buy Order за штуку","Sell Offer за штуку","Объём и вложения","Ожидаемая прибыль после налога",
                "Примерное время покупки и продажи","Ликвидность и риск","Мгновенные покупки / продажи за неделю","Потеря при срочной продаже"};
        String[] values={number(f.buy()),number(f.sell()),number(f.quantity())+" × "+number(f.buy())+" = "+number(row.cost()),
                delta(f.profit())+"    •    ROI "+format("%.2f%%",f.roi()),duration(f.minMinutes(),f.maxMinutes()),
                f.liquidity()+"    •    "+Math.round(f.risk())+" / 100",number(f.buysWeek())+" / "+number(f.sellsWeek()),money(f.exitLoss())};
        for(int i=0;i<8;i++){
            int x=302+572*(i%2),y=365+i/2*73;
            p.text(labels[i],x,y,18,GRAY);
            p.fit(values[i],x,y+30,23,i==3?GREEN:i==7?RED:FG,535);
        }
        p.text("AFK Score "+row.pick.score()+" / 100    •    Относительная оценка сделки, не вероятность исполнения",302,655,18,ACC);
        p.fit("План на момент расчёта   •   "+f.id()+"   •   Проверь цены перед выставлением",302,697,18,AMBER,1110);
    }

    private void portfolios(){
        p.bold("Мои портфели",300,300,30,FG);
        primary("+   Новый портфель",1131,275,298,()->{book.select(null);tab(0);});
        var plans=book.saved;
        if(plans.isEmpty()){
            p.mid("Здесь появятся сохранённые портфели",860,455,24,GRAY);
            if(book.current!=null)primary("К текущему портфелю",675,502,370,()->tab(1));
            return;
        }
        double sum=plans.stream().filter(v->v.slots()>0).mapToDouble(Plan::cost).sum();
        int x=302;
        p.box(x,355,1126,13,6,BLOCK);
        for(int i=0;i<plans.size();i++){
            Plan plan=plans.get(i);
            if(plan.slots()==0)continue;
            int w=(int)Math.round(1126*plan.cost()/sum);
            p.box(x,355,Math.max(1,w-3),13,5,COLORS[i%COLORS.length]);x+=w;
        }
        pages(plans.size(),3,1197,675);
        for(int i=ui.offset;i<Math.min(ui.offset+3,plans.size());i++){
            var plan=plans.get(i);
            int xx=310+(i-ui.offset)*377;
            p.dot(xx,396,6,plan.slots()>0?COLORS[i%COLORS.length]:GRAY);
            p.fit(plan.options.name+"   ·   "+money(plan.cost()),xx+18,396,18,FG,341);
        }
        int[] xs={308,706,899,1050,1141};
        String[] labels={"Портфель","Стратегия","Бюджет","Слоты","Статус"};
        for(int i=0;i<5;i++)p.text(labels[i],xs[i],446,18,GRAY);
        for(int i=ui.offset;i<Math.min(ui.offset+3,plans.size());i++){
            Plan plan=plans.get(i);
            int y=492+63*(i-ui.offset),tone=COLORS[i%COLORS.length];
            if(ui.over(293,y-30,1143,60))p.box(293,y-30,1143,60,9,BLOCK);
            p.line(299,y-30,1431,y-30,LINE,1);
            p.box(307,y-21,43,43,10,0x28000000|tone);
            String name=plan.options.name.toLowerCase(Locale.ROOT);
            p.symbol(name.contains("ноч")?7:name.contains("днев")?9:
                plan.options.strategy==Strategy.SAFE?12:8,329,y,tone);
            long checked=plan.rows.stream().filter(r->r.filled>=0).count();
            p.fit(plan.options.name,367,checked>0?y-9:y,21,FG,316);
            if(checked>0)p.text("Сверено "+checked+" из "+plan.rows.size(),367,y+13,15,GRAY);
            p.bold(strategy(plan.options),xs[1],y,19,FG);
            p.bold(money(plan.cost()),xs[2],y,19,FG);
            p.mid(""+plan.slots(),1075,y,19,FG);
            p.dot(1148,y,6,switch(plan.status){case PLANNED->ACC;case SELLING->GREEN;case BUYING->AMBER;case DONE->GRAY;});
            p.text(plan.status.label,1167,y,19,FG);
            p.mid("•••",1404,y,19,GRAY);
            ui.hit(298,y-30,1080,60,()->{book.select(plan);tab(1);});
            ui.hit(1378,y-30,60,60,()->manage=plan);
        }
        p.line(299,655,1431,655,LINE,1);
        p.text("Всего в планах",301,692,20,GRAY);p.bold(money(sum),475,692,23,FG);
        int slots=14+ui.s.level*7-book.used();
        p.text("Свободно по планам",715,692,20,GRAY);p.bold(""+slots,952,692,22,slots<0?RED:ACC);
    }
    private void manager(Plan plan){
        p.fit(plan.options.name,299,305,30,FG,839);
        button("Назад",1250,280,179,42,false,()->{manage=null;deleting=false;});
        if(deleting){
            p.bold("Удалить портфель с этого компьютера?",302,410,25,FG);
            p.text("Заявки в игре останутся на месте.",302,451,20,GRAY);
            button("Отмена",300,510,183,46,false,()->deleting=false);
            button("Удалить",502,510,183,46,true,()->{
                if(book.delete(plan))tab(2);else ui.message("Не удалось удалить портфель");
            });
            return;
        }
        p.text("Отметь этап вручную. Заявки и сделки в игре мод не меняет.",300,370,20,GRAY);
        for(var stage:Status.values()){
            button(stage.label,301+stage.ordinal()*283,405,274,48,plan.status==stage,()->{
                var previous=plan.status;
                long started=plan.started;
                if(stage!=Status.DONE && book.used()-plan.slots()+plan.rows.size()>14+ui.s.level*7){
                    ui.message("Недостаточно слотов в планах");return;
                }
                if(stage==Status.BUYING && previous!=stage)plan.started=now;
                plan.status=stage;
                if(!save(plan)){plan.status=previous;plan.started=started;}
            });
        }
        p.text("«Закупка» запускает отсчёт от текущего времени. «Завершён» освобождает слоты в планах.",300,490,18,GRAY);
        button("Открыть портфель",301,552,260,47,false,()->{book.select(plan);tab(1);});
        button("Overnight Flip",578,552,245,47,true,()->{book.select(plan);tab(3);});
        button("Удалить",1244,552,183,47,false,()->deleting=true);
    }

    private void overnight(Plan plan){
        if(plan==null){empty();return;}
        p.dawn(259,260,1218,156);
        p.symbol(7,320,297,ACC);p.bold("Ночной флип",349,297,32,FG);
        p.box(1135,277,292,41,9,BLOCK);p.outline(1135,277,292,41,9,LINE);
        p.fit(plan.options.name,1152,298,19,FG,223);
        p.line(1396,295,1403,302,ACC,3);p.line(1403,302,1410,295,ACC,3);
        ui.hit(1135,277,292,41,()->{
            if(book.saved.isEmpty()){ui.message("Сначала сохрани портфель");return;}
            choosing=!choosing;ui.offset=0;
        });
        if(choosing){
            pages(book.saved.size(),6,1197,675);
            for(int i=ui.offset;i<Math.min(book.saved.size(),ui.offset+6);i++){
                Plan choice=book.saved.get(i);int y=338+(i-ui.offset)*54;
                boolean active=choice==plan;
                p.box(299,y,1129,49,8,active?TINT:ui.over(299,y,1129,49)?0x292d3a:BLOCK);
                p.fit(choice.options.name,322,y+24,21,active?ACC:FG,435);
                p.text(length(choice.options.minutes),797,y+24,18,GRAY);
                p.text(choice.status.label,1120,y+24,19,FG);
                ui.hit(299,y,1129,49,()->{book.select(choice);tab(3);});
            }
            return;
        }
        long interval=plan.options.minutes*60_000L;
        int step=now<plan.started+interval?0:now<plan.started+2*interval?1:2;
        p.line(510,403,1210,403,ACC,3);
        String[] stages={"Закупка","Сверка","Итоги"};
        for(int i=0;i<3;i++){
            int x=510+i*350;
            boolean on=step==i;
            if(on)p.box(x-36,367,72,72,36,0x5e9670ec);
            p.dot(x,403,29,on?ACC:0xcdc2f0);p.dot(x,403,on?25:27,BG);
            p.symbol(7+i,x,403,on?ACC:FG);
            long at=plan.started+i*interval;
            long days=Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault()).toLocalDate().toEpochDay()
                    -Instant.ofEpochMilli(plan.started).atZone(ZoneId.systemDefault()).toLocalDate().toEpochDay();
            p.mid(time(at),x,456,27,FG);
            if(days>0)p.text("+"+days+" д",x+56,457,16,ACC);
            p.mid(stages[i],x,487,19,on?ACC:GRAY);
        }
        p.line(299,510,1432,510,LINE,1);
        p.bold("Утренняя проверка",300,539,25,FG);
        int[] counts=new int[3];
        int unknown=0;
        for(var r:plan.rows){
            if(r.filled<0)unknown++;
            else counts[r.filled==r.flip().quantity()?0:r.filled==0?2:1]++;
        }
        p.end(unknown==0?"Сверены все позиции":"Не сверено: "+unknown,1428,540,18,unknown==0?GREEN:AMBER);
        String[] labels={"Заполнены","Частично","Без покупок"};
        for(int i=0;i<3;i++){
            int x=490+375*i;
            if(i!=0)p.line(x-188,573,x-188,634,LINE,2);
            p.mid(""+counts[i],x,586,36,i==0?GREEN:i==1?AMBER:FG);
            p.mid(labels[i],x,624,19,FG);
        }
        p.line(299,650,1432,650,LINE,1);
        button("Сверить с Manage Orders",300,667,340,48,false,()->{verify=true;ui.offset=0;});
        primary("Рассчитать цены продажи",922,666,506,()->{
            verify=true;ui.offset=0;calculate(plan);
        });
    }

    private void calculate(Plan plan){
        if(plan.rows.stream().noneMatch(r->r.filled>0)){ui.message("Укажи купленное количество хотя бы у одного товара");return;}
        if(fresh()==null){ui.message("Дождись свежих данных Bazaar");return;}
        prices=true;ui.offset=0;
    }

    private void checkOrders(Plan plan){
        p.bold(prices?"Цены продажи":"Сверка с Manage Orders",300,297,28,FG);
        button("Назад",1254,275,175,42,false,this::escape);
        p.text(prices?"Sell Offer за штуку по текущему снимку. Учтены только указанные покупки.":
            "Укажи количество и фактическую цену покупки за штуку. Прочерк означает, что ордер ещё не проверен.",301,339,18,GRAY);
        p.box(294,365,1145,39,7,BLOCK);
        p.bold("Предмет",310,384,18,GRAY);
        p.mid("План",689,384,17,GRAY);p.mid("Куплено",839,384,17,GRAY);
        p.mid("Закупка",1021,384,17,GRAY);
        p.mid(prices?"Sell Offer":"Заполнение",1212,384,17,GRAY);
        p.mid(prices?"Прибыль ≈":"Всё",1362,384,17,GRAY);
        pages(plan.rows.size(),5,295,674);
        var raw=fresh();
        double tax=ui.s.tax(ui.market.quad);
        for(int i=ui.offset;i<Math.min(plan.rows.size(),ui.offset+5);i++){
            Position r=plan.rows.get(i);
            var f=r.flip();int y=430+49*(i-ui.offset);
            p.icon(f.id(),305,y-16,32);p.fit(f.name(),351,y,19,FG,273);
            p.mid(number(f.quantity()),689,y,18,FG);
            String fill=r.filled<0?"—":number(r.filled);
            if(!prices){
                input("fill"+i,fill,761,y-21,150,t->{
                    int n=(int)numberIn(t,0,f.quantity());if(validation.isEmpty())r.filled=n;
                });
                input("paid"+i,number(r.paid),927,y-21,188,t->{
                    double value=Double.parseDouble(t);
                    if(value<=0||value>500_000_000||Math.abs(value*10-Math.rint(value*10))>.00001)
                        validation="Цена до 500 млн с шагом 0,1";
                    else r.paid=value;
                });
                p.mid(r.filled<0?"—":Math.round(r.filled*100d/f.quantity())+"%",1212,y,19,r.filled>0?GREEN:GRAY);
                button("",1323,y-19,79,38,r.filled==f.quantity(),()->r.filled=f.quantity());
                p.symbol(10,1362,y,r.filled==f.quantity()?ACC:FG);
            }else{
                p.mid(fill,839,y,19,FG);p.mid(number(r.paid),1021,y,18,FG);
                var quote=AfkPlanner.quote(raw,f.id(),r.filled,r.paid,tax);
                if(quote!=null){
                    p.mid(number(quote.sell()),1212,y-6,18,FG);
                    p.mid(quote.minutes()>0?"≈ "+quote.minutes()+" мин":"Срок неизвестен",1212,y+12,14,GRAY);
                    p.mid(delta(quote.profit()),1362,y,19,quote.profit()>=0?GREEN:RED);
                }else p.mid(r.filled>0?"Нет цены":"—",1212,y,17,GRAY);
            }
            p.line(299,y+24,1431,y+24,LINE,1);
        }
        if(prices){
            p.text(raw==null?"Снимок устарел":"Налог "+number(tax*100)+"% • ожидаемый результат",550,691,18,raw==null?AMBER:GRAY);
            primary("К сверке",1101,666,326,()->{prices=false;ui.offset=0;});
        }else{
            button("Сохранить сверку",548,670,267,43,false,()->{if(save(plan))tab(3);});
            primary("Рассчитать цены продажи",961,666,468,()->calculate(plan));
        }
    }
}
