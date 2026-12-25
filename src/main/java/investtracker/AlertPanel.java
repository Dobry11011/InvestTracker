package investtracker;

import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.function.IntConsumer;
import static investtracker.Alerts.*;
import static investtracker.Paint.*;

/** Notification history and client-only settings. A link opens advice, never a trade. */
final class AlertPanel {
    private static final String[] FILTERS={"Все","Непрочитанные","Важные"};
    private static final String[] WINDOWS={"Только в игре","Когда игра свёрнута","Также в Windows"};
    private static final DateTimeFormatter CLOCK=DateTimeFormatter.ofPattern("HH:mm");
    private static final DateTimeFormatter DATE=DateTimeFormatter.ofPattern("dd.MM  HH:mm");
    private static final Kind[] EVENTS=Kind.values();
    private final Dashboard ui;
    private final Alerts alerts;
    private Paint p;
    private int filter;
    private IntConsumer slider;
    private Options editing;
    private boolean moved;

    AlertPanel(Dashboard ui){this.ui=ui;alerts=ui.orders.alerts;}
    void draw(Paint paint,long now,boolean smart){
        p=paint;
        if(smart)settings(alerts.options);else inbox(now);
    }
    private void inbox(long now){
        p.bold("Уведомления",300,248,32,FG);
        ui.button("Прочитать все",1193,225,239,45,false,alerts::readAll);
        List<Notice> rows=alerts.notices.stream().filter(n->filter==0||filter==1&&!n.read||
                filter==2&&n.kind.important()).toList();
        for(int i=0;i<FILTERS.length;i++){
            int tab=i;
            ui.button(FILTERS[i],300+219*i,287,206,41,i==filter,()->{filter=tab;ui.offset=0;});
        }
        long unread=alerts.notices.stream().filter(n->!n.read).count();
        p.end("Непрочитанных   "+unread,1430,307,18,unread>0?ACC:GRAY);
        ui.maximum=Math.max(0,rows.size()-4);ui.offset=Math.clamp(ui.offset,0,ui.maximum);
        var zone=ZoneId.systemDefault();
        var today=Instant.ofEpochMilli(now).atZone(zone).toLocalDate();
        for(int i=ui.offset;i<Math.min(ui.offset+4,rows.size());i++){
            Notice n=rows.get(i);
            int y=381+79*(i-ui.offset);
            boolean hover=ui.over(294,y-38,1145,76);
            if(hover||!n.read)p.box(294,y-38,1145,76,9,hover?0x272838:0x181923);
            if(!n.read)p.dot(306,y,4,ACC);
            int c=n.kind.color;
            p.box(323,y-26,52,52,10,0x29000000|c);
            symbol(n.kind,349,y);
            p.bold(n.kind.title,398,y-14,22,n.read?GRAY:FG);
            p.label(n.text,398,y+15,19,GRAY,false,0,688);
            var at=Instant.ofEpochMilli(n.time).atZone(zone);
            p.end((today.equals(at.toLocalDate())?CLOCK:DATE).format(at),1416,y-17,16,GRAY);
            ui.hit(294,y-38,1145,76,()->alerts.read(n));
            if(n.order!=null&&!n.order.isBlank()){
                boolean compare=n.kind==Kind.OUTBID||n.kind==Kind.REPRICE;
                ui.button(compare?"Сравнить цены":"К ордеру",1204,y-1,212,34,!n.read,()->{
                    alerts.read(n);ui.switchMarket(false);ui.go(Dashboard.ORDERS);
                    if(compare)ui.orderPanel.compare(n.order);else ui.orderPanel.open(n.order);
                });
            }
            p.line(302,y+39,1430,y+39,LINE,1);
        }
        if(rows.isEmpty())p.mid(switch(filter){
            case 1->"Все уведомления прочитаны";
            case 2->"Важных уведомлений нет";
            default->"Здесь появятся события Bazaar";
        },856,498,22,GRAY);
        ui.button("Настроить уведомления",300,671,303,43,false,()->ui.go(Dashboard.SMART));
        if(!alerts.options.enabled||alerts.options.quiet)
            p.text(alerts.options.enabled?"Не беспокоить":"Уведомления выключены",630,692,18,AMBER);
        if(!rows.isEmpty())p.end((ui.offset+1)+"–"+Math.min(rows.size(),ui.offset+4)+" из "+rows.size(),1283,692,18,GRAY);
        if(ui.offset>0)ui.button("‹",1309,674,54,38,false,()->ui.scroll(-4));
        if(ui.offset<ui.maximum)ui.button("›",1378,674,54,38,false,()->ui.scroll(4));
    }
    private void symbol(Kind k,int x,int y){
        int c=k.color;
        switch(k){
            case OUTBID,REPRICE,DROP->{
                int dir=k==Kind.DROP?-1:1;
                p.line(x-11,y+7*dir,x-5,y+dir,c,3);p.line(x-5,y+dir,x,y+4*dir,c,3);
                p.line(x,y+4*dir,x+11,y-7*dir,c,3);
                p.line(x+11,y-7*dir,x+4,y-7*dir,c,3);p.line(x+11,y-7*dir,x+11,y,c,3);
            }
            case LOSS,SYNC->{p.outline(x-11,y-11,22,22,11,c);p.mid("!",x,y,17,c);}
            case FILLED,SOLD->{p.outline(x-12,y-12,24,24,12,c);p.symbol(10,x,y,c);}
            case PARTIAL->p.symbol(5,x,y,c);
            case SLOT->p.symbol(2,x,y,c);
            case READY->p.symbol(7,x,y,c);
        }
    }
    private void toggle(int x,int y,boolean on,Runnable change){
        p.box(x,y-12,47,24,12,on?ACC:0x424657);
        p.dot(x+(on?35:12),y,9,on?FG:GRAY);
        if(ui.over(x-6,y-17,59,34))p.outline(x-2,y-14,51,28,14,FG);
        ui.hit(x-6,y-17,59,34,()->{
            change.run();
            var o=alerts.options;
            if(o.quiet||!o.enabled)alerts.visible.clear();
            alerts.visible.removeIf(n->o.off.contains(n.kind));
            alerts.save();
        });
    }
    private static void flip(Set<Kind> set,Kind kind){if(!set.remove(kind))set.add(kind);}

    private void settings(Options o){
        p.bold("Умные уведомления",300,245,30,FG);
        p.text("Включить",716,245,18,FG);toggle(813,245,o.enabled,()->o.enabled=!o.enabled);
        p.text("Не беспокоить",898,245,18,FG);toggle(1046,245,o.quiet,()->o.quiet=!o.quiet);
        p.text("Умный фильтр",1188,245,18,FG);toggle(1380,245,o.smart,()->o.smart=!o.smart);
        p.line(297,277,1433,277,LINE,1);
        p.bold("События",302,303,22,FG);
        p.mid("Показ",665,303,17,GRAY);p.mid("Звук",761,303,17,GRAY);
        p.line(823,292,823,568,LINE,1);
        ui.maximum=Math.max(0,EVENTS.length-5);ui.offset=Math.clamp(ui.offset,0,ui.maximum);
        for(int i=ui.offset;i<Math.min(EVENTS.length,ui.offset+5);i++){
            int y=344+(i-ui.offset)*42;
            Kind kind=EVENTS[i];
            symbol(kind,316,y);
            p.text(kind.title,347,y,18,o.off.contains(kind)?GRAY:FG);
            toggle(641,y,!o.off.contains(kind),()->flip(o.off,kind));
            toggle(737,y,o.sound.contains(kind),()->flip(o.sound,kind));
        }
        if(ui.offset>0)ui.button("‹",303,533,51,34,false,()->ui.scroll(-5));
        p.mid((ui.offset+1)+"–"+(ui.offset+5)+" из "+EVENTS.length,455,550,17,GRAY);
        if(ui.offset<ui.maximum)ui.button("›",552,533,51,34,false,()->ui.scroll(5));

        p.bold("Пороги срабатывания",858,303,22,FG);
        scale("Изменение цены",344,o.priceTenths,1,50,number(o.priceTenths/10d)+"%",v->o.priceTenths=v);
        scale("Рост ожидания",386,o.delay,1,60,o.delay+" мин",v->o.delay=v);
        scale("Снижение прибыли",428,o.loss,1,100,o.loss+"%",v->o.loss=v);
        scale("Повтор через",470,o.repeat,1,60,o.repeat+" мин",v->o.repeat=v);
        scale("Громкость",512,o.volume,0,100,o.volume+"%",v->o.volume=v);
        scale("Время показа",554,o.seconds,2,20,o.seconds+" с",v->o.seconds=v);

        p.line(297,584,1433,584,LINE,1);
        p.text("Уведомления Windows",302,615,19,FG);
        for(int i=0;i<WINDOWS.length;i++){
            int key=i;
            ui.button(WINDOWS[i],605+i*279,595,267,41,o.windows==i,()->{o.windows=key;alerts.save();});
        }
        p.text("На экране",302,681,18,FG);
        for(int i=1;i<=3;i++){
            int count=i;
            ui.button(""+i,358+i*57,661,50,40,o.count==i,()->{
                o.count=count;
                while(alerts.visible.size()>count)alerts.visible.removeLast();
                alerts.save();
            });
        }
        ui.button(o.left?"Сверху слева":"Сверху справа",614,661,222,40,false,()->{o.left=!o.left;alerts.save();});
        p.text("Звук только в игре",864,681,17,GRAY);
        p.box(1115,657,317,49,10,ui.over(1115,657,317,49)?0xc7baff:ACC);
        p.mid("К уведомлениям",1273,681,21,BG);
        ui.hit(1115,657,317,49,()->ui.go(Dashboard.ALERTS));
    }
    private void scale(String label,int y,int value,int low,int high,String formatted,IntConsumer change){
        int left=1074,width=237;
        int fill=Math.round(width*(Math.clamp(value,low,high)-low)/(float)(high-low));
        p.text(label,858,y,18,FG);
        p.box(left,y-3,width,6,3,LINE);
        p.box(left,y-3,fill,6,3,ACC);
        p.dot(left+fill,y,ui.over(left-9,y-15,width+18,30)?10:8,ACC);
        p.end(formatted,1429,y,18,FG);
        ui.hit(left-9,y-15,width+18,30,()->{
            editing=alerts.options;
            slider=x->change.accept(Math.clamp(Math.round((x-left)*(high-low)/(float)width)+low,low,high));
            slider.accept(ui.clickX);
            alerts.save();
        });
    }
    void drag(int x){
        if(slider!=null&&editing==alerts.options&&ui.tab==Dashboard.SMART){slider.accept(x);moved=true;}
    }
    void release(){
        if(moved&&editing==alerts.options)alerts.save();
        slider=null;editing=null;moved=false;
    }
}
