package investtracker;

import java.util.*;
import java.util.function.Consumer;
import static investtracker.Paint.*;
import static investtracker.OrderTracker.*;

final class Alerts {
    enum Kind {
        FILLED("Ордер заполнен",GREEN), OUTBID("Ордер перебит",RED),
        PARTIAL("Частичное заполнение",ACC), READY("Портфель закуплен",GREEN),
        DROP("Снижение прибыли",AMBER), LOSS("Угроза убытка",RED),
        REPRICE("Выгодно перевыставить",ACC), SLOT("Слот освобождён",GREEN),
        SYNC("Требуется сверка",AMBER), SOLD("Портфель продан",GREEN);
        final String title;
        final int color;
        Kind(String title,int color){this.title=title;this.color=color;}
        boolean important(){return color==RED||color==AMBER;}
    }
    static final class Options {
        boolean enabled=true,quiet,smart=true,left;
        int priceTenths=5,delay=10,loss=15,repeat=5,seconds=5,count=3,volume=50,windows=1;
        Set<Kind> off=EnumSet.of(Kind.PARTIAL);
        Set<Kind> sound=EnumSet.of(Kind.FILLED,Kind.READY,Kind.OUTBID,Kind.LOSS,Kind.SOLD);
    }
    static final class Notice {
        String id=UUID.randomUUID().toString(),order,text;
        Kind kind;
        long time;
        boolean read;
        Notice(Kind k,String order,String text,long time){
            kind=k;this.order=order;this.text=text;this.time=time;
        }
    }
    private final OrderTracker tracker;
    final List<Notice> notices=new ArrayList<>();
    final Deque<Notice> visible=new ArrayDeque<>();
    private final Map<String,Long> last=new HashMap<>();
    Options options=new Options();
    Consumer<Notice> output=n->{};
    Alerts(OrderTracker tracker){this.tracker=tracker;}
    void reset(){options=new Options();clear();}
    void clear(){notices.clear();visible.clear();last.clear();}
    void load(){
        for(var row:tracker.store.list(tracker.profile,"alerts",1))
            options=JSON.fromJson(row.json(),Options.class);
        for(var row:tracker.store.list(tracker.profile,"notifications",300))
            notices.add(JSON.fromJson(row.json(),Notice.class));
    }
    void save(){tracker.put("alerts","config",System.currentTimeMillis(),options);}
    void read(Notice n){
        if(!n.read){n.read=true;tracker.put("notifications",n.id,n.time,n);}
    }
    void readAll(){
        var changes=new ArrayList<OrderStore.Row>();
        for(Notice n:notices)if(!n.read){n.read=true;changes.add(tracker.row("notifications",n.id,n.time,n));}
        if(!changes.isEmpty())tracker.write(changes);
    }
    void send(Kind kind,Order order,String text,long time){
        if(!options.enabled||options.off.contains(kind))return;
        String id=order==null?"":order.id;
        String key=kind.name()+":"+id;
        Long previous=last.get(key);
        if(previous!=null&&time-previous<options.repeat*60000L)return;
        if(last.size()>1000)last.entrySet().removeIf(e->time-e.getValue()>3600000);
        last.put(key,time);
        Notice n=new Notice(kind,id,text,time);
        notices.addFirst(n);
        if(notices.size()>300)notices.removeLast();
        tracker.put("notifications",n.id,time,n);
        if(!options.quiet){
            visible.addFirst(n);
            while(visible.size()>Math.clamp(options.count,1,3))visible.removeLast();
            output.accept(n);
        }
    }
    void market(Order o,Advice a,long now){
        boolean useful=a.recommendation().startsWith("Перевыставить");
        boolean threshold=Math.abs(o.price-a.best())*1000>=o.price*options.priceTenths ||
                a.minutes()>0&&a.faster()>0&&a.minutes()-a.faster()>=options.delay;
        String line=o.item+"  ·  "+number(o.price)+" → "+number(a.best());
        if(o.outbid&&(!options.smart||threshold&&useful)){
            send(Kind.OUTBID,o,line,now);
        }
        if(useful&&(!options.smart||threshold))
            send(Kind.REPRICE,o,o.item+"  ·  "+number(a.suggested())+" за шт.",now);
        if(!Double.isFinite(a.keep()))return;
        if(a.keep()>o.peak){
            o.peak=a.keep();tracker.put("orders",o.id,o.updated,o);
        }
        if(a.keep()<0)send(Kind.LOSS,o,o.item+"  ·  "+delta(a.keep()),now);
        else if(o.peak>0 && a.keep()<=o.peak*(1-options.loss/100d))
            send(Kind.DROP,o,o.item+"  ·  −"+Math.round((1-a.keep()/o.peak)*100)+"%",now);
    }
}
