package investtracker;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import java.nio.file.Path;
import java.util.*;
import static investtracker.OrderParser.Kind.*;
import static investtracker.Paint.*;

/** Client-thread ledger. Market snapshots affect advice only, never a personal fill. */
final class OrderTracker implements AutoCloseable {
    static final class Order {
        String id=UUID.randomUUID().toString(),item="",product="",portfolio="",planId="",source="",state="ACTIVE";
        boolean buy,exact;
        transient boolean outbid,continuous;
        int quantity,filled=-1,claimed,claimedMinimum;
        double price=-1,cost=-1,peak;
        long started,updated,completed;
        boolean active(){return state.equals("ACTIVE")||state.equals("FILLED");}
        boolean open(){return active()||state.equals("UNKNOWN");}
    }
    record Event(long time,String text){}
    private record Journal(String order,Event event){}
    record Advice(double best,double suggested,double sell,double keep,double replace,double cancel,
                  int minutes,int faster,double opportunity,String recommendation){}
    static final Gson JSON=new Gson();
    private final List<Order> rows=new ArrayList<>();
    private final Map<String,List<Event>> history=new HashMap<>();
    private final LinkedHashMap<OrderParser.Event,Long> recent=new LinkedHashMap<>();
    private final Settings settings;
    private final Session session;
    private final Market market;
    final Alerts alerts=new Alerts(this);
    OrderStore store;
    String profile="local:offline",error="";
    private String runId=UUID.randomUUID().toString();
    private long lastMarket;
    private Map<String,String> names=Map.of();
    private Map<String,String> catalog;
    private int productsCount=-1;
    private final Map<String,Advice> advice=new HashMap<>();
    private boolean refresh;
    private long generation;

    OrderTracker(){this(new Settings(null),new Session(),new Market());}
    OrderTracker(Settings settings,Session session,Market market){
        this.settings=settings;this.session=session;this.market=market;
    }
    void initialize(Path dir){
        try{store=new OrderStore(dir);reload();}
        catch(RuntimeException|LinkageError e){error="SQLite недоступна • изменения не сохраняются";}
    }
    long generation(){return generation;}
    List<Order> orders(){return rows;}
    List<Event> events(String id){return history.getOrDefault(id,List.of());}
    int slots(){return (int)rows.stream().filter(Order::active).count();}
    boolean watching(){return rows.stream().anyMatch(o->o.state.equals("ACTIVE"));}
    Advice advice(Order o){return o.state.equals("ACTIVE")?advice.get(o.id):null;}
    private String account="";
    private boolean manual;
    void connect(String uuid){
        if(account.equals(uuid))return;
        account=uuid;manual=false;
        change(uuid+":unknown");
    }
    void disconnect(){
        if(account.isEmpty())return;
        account="";manual=false;change("local:offline");
    }
    void detect(String name,boolean explicit){
        if(name==null||name.isBlank()||account.isEmpty()||manual&&!explicit)return;
        if(!explicit&&profile.equals(account+":"+new StringBuilder(name.toLowerCase(Locale.ROOT)).reverse()))return;
        if(explicit)manual=false;
        change(account+":"+name.toLowerCase(Locale.ROOT));
    }
    boolean manualProfile(String name){
        name=name.strip().toLowerCase(Locale.ROOT);
        if(account.isEmpty()||!name.matches("[a-z0-9_]{1,24}( [a-z0-9_]{1,24})?"))return false;
        manual=true;change(account+":"+name);
        return true;
    }
    private void change(String scope){
        if(!profile.equals(scope)){
            profile=scope;
            reload();
        }
    }
    void reload(){
        generation++;
        session.onReset=null;session.onTrade=null;session.reset();
        runId=UUID.randomUUID().toString();
        rows.clear();history.clear();advice.clear();recent.clear();lastMarket=0;alerts.reset();
        if(store==null)return;
        try{
            error="";
            settings.afk.bind(store,profile,!profile.endsWith(":unknown")&&!profile.equals("local:offline"));
            for(var row:store.list(profile,"orders")){
                Order o=JSON.fromJson(row.json(),Order.class);
                if(o.quantity<=0||o.item.isBlank()||o.filled>o.quantity||!row.id().equals(o.id))
                    throw new IllegalStateException();
                // A player could have changed orders offline. Wait for an observation.
                if(o.state.equals("ACTIVE"))o.state="UNKNOWN";
                rows.add(o);
            }
            for(var row:store.list(profile,"events",5000)){
                Journal j=JSON.fromJson(row.json(),Journal.class);
                history.computeIfAbsent(j.order(),k->new ArrayList<>()).add(j.event());
            }
            for(var row:store.list(profile,"stock",1))
                session.restoreStock(Arrays.asList(JSON.fromJson(row.json(),Session.Trade[].class)));
            alerts.load();
            session.onTrade=t->write(List.of(row("transactions",UUID.randomUUID().toString(),t.time(),t),
                    row("stock","fifo",t.time(),session.stock()),
                    row("sessions",runId,t.time(),session.snapshot(t.time()))));
            session.onReset=()->{
                runId=UUID.randomUUID().toString();
                put("stock","fifo",System.currentTimeMillis(),List.of());
            };
        }catch(RuntimeException e){error="Не удалось загрузить данные профиля";settings.afk.readError=true;}
    }
    OrderStore.Row row(String type,String id,long time,Object object){
        return new OrderStore.Row(profile,type,id,time,JSON.toJson(object));
    }
    void put(String type,String id,long time,Object value){write(List.of(row(type,id,time,value)));}
    void write(List<OrderStore.Row> batch){
        if(store==null||!error.isEmpty())return;
        try{store.putAll(batch);}
        catch(RuntimeException e){error="Не удалось сохранить историю • проверь SQLite";}
    }
    boolean clearHistory(){
        if(store==null||!error.isEmpty()||settings.afk.readError)return false;
        try{
            // Keep only totals required by ongoing portfolios, never their deleted order IDs.
            for(var plan:settings.afk.saved)for(var r:plan.rows)for(var o:rows){
                if(o.open()||!o.planId.equals(plan.id)||!o.product.equals(r.flip().id())||o.filled<=0)continue;
                if(o.buy){r.archivedBought+=o.filled;r.archivedCost+=o.filled*o.price;}
                else r.archivedSold+=o.filled;
            }
            store.clearHistory(profile,JSON.toJson(settings.afk.saved));
            rows.removeIf(o->!o.open());
            session.clearHistory();history.clear();alerts.clear();runId=UUID.randomUUID().toString();
            refresh=true;
            return true;
        }catch(RuntimeException e){reload();error="Ошибка очистки • проверь резервную копию";return false;}
    }
    @Override public void close(){if(store!=null)store.close();}

    private void log(Order o,long now,String text){
        var entry=new Journal(o.id,new Event(now,text));
        history.computeIfAbsent(o.id,k->new ArrayList<>()).addFirst(entry.event);
        write(List.of(row("orders",o.id,o.updated,o),row("events",UUID.randomUUID().toString(),now,entry)));
    }
    private static String key(String text){
        return text.strip().replace('_',' ').toLowerCase(Locale.ROOT);
    }
    private void index(JsonObject products){
        if(catalog==market.itemNames && productsCount==products.size())return;
        catalog=market.itemNames;productsCount=products.size();
        var map=new HashMap<String,String>();
        for(String id:products.keySet()){
            for(String name:List.of(id,Bazaar.displayName(id),catalog.getOrDefault(id,""))){
                if(!name.isBlank())map.merge(key(name),id,(a,b)->a.equals(b)?a:"");
            }
        }
        names=map;
    }
    private String product(String name){
        var raw=Bazaar.products(market.bz.raw);
        if(raw!=null)index(raw);
        return names.getOrDefault(key(name),"");
    }
    private static boolean same(Order o,OrderParser.Event e){
        return o.open()&&o.buy==e.buy()&&o.item.equalsIgnoreCase(e.item())
                && (e.price()<=0 || o.price<=0 || Math.abs(e.price()-o.price)<.001);
    }
    private Order create(OrderParser.Event e,long now){
        Order o=new Order();
        o.item=e.item();o.quantity=e.quantity();o.price=e.price();o.buy=e.buy();o.product=product(o.item);
        if(e.kind()==SETUP){o.started=now;o.continuous=true;}
        else o.claimed=e.claimed();
        if(!o.buy)o.cost=session.unitCost(o.item,o.quantity);
        rows.addFirst(o);return o;
    }

    void message(String text,long now){
        var e=OrderParser.message(text);
        if(e==null)return;
        Long previous=recent.put(e,now);
        if(previous!=null&&now>=previous&&now-previous<100)return;
        if(recent.size()>128)recent.pollFirstEntry();
        if(e.kind()==SETUP){
            if(!e.buy()){
                var pending=rows.stream().filter(v->same(v,e)&&v.quantity==e.quantity()&&v.price<0&&
                        v.source.equals("Flip Order")&&now-v.started<2500).toList();
                if(pending.size()==1){
                    Order sale=pending.getFirst();sale.price=e.price();
                    confirmed(sale,now,"Чат","Цена продажи подтверждена");
                    return;
                }
            }
            Order o=create(e,now);o.filled=0;
            confirmed(o,now,"Чат","Заявка размещена");
            return;
        }
        var possible=new ArrayList<Order>();
        for(Order o:rows){
            if(!o.open()||o.buy!=e.buy())continue;
            if(e.kind()==CANCEL && e.buy()){
                // Refund may have no product name. Only an exact match to an outstanding amount is usable.
                if(!o.state.equals("FILLED") && o.filled>=0 && o.price>0 &&
                        Math.abs(o.price*(o.quantity-o.filled)-e.coins())<.001)possible.add(o);
                continue;
            }
            if(!same(o,e))continue;
            if(e.kind()==CLAIM && e.quantity()<=o.quantity-Math.max(o.claimedMinimum,o.claimed) ||
                    e.kind()==CANCEL && o.filled>=0 && e.quantity()==o.quantity-o.filled ||
                    (e.kind()==FILLED||e.kind()==FLIP) && e.quantity()==o.quantity)possible.add(o);
        }
        if(possible.size()!=1){
            if(possible.isEmpty()&&e.kind()==FILLED){
                boolean duplicate=rows.stream().anyMatch(o->o.item.equals(e.item())&&o.buy==e.buy()&&
                        o.quantity==e.quantity()&&o.completed>0&&now-o.completed<2000);
                if(!duplicate)possible.add(create(e,now));
                else return;
            }else{
                alerts.send(Alerts.Kind.SYNC,null,"Проверь Manage Orders",now);
                return;
            }
        }
        Order o=possible.getFirst();
        if(o.price<=0&&e.price()>0)o.price=e.price();
        switch(e.kind()){
            case FILLED -> {
                if(o.state.equals("FILLED"))return;
                o.exact=o.continuous&&o.started>0&&now>o.started;
                o.filled=o.quantity;confirmed(o,now,"Чат","Заявка заполнена");
            }
            case CLAIM -> {
                o.claimedMinimum=Math.max(o.claimedMinimum,o.claimed)+e.quantity();
                if(o.claimed>=0||o.claimedMinimum==o.quantity)o.claimed=o.claimedMinimum;
                o.filled=Math.max(o.filled,o.claimedMinimum);
                if(o.claimed==o.quantity)o.state="CLAIMED";
                confirmed(o,now,"Получение","Получено ×"+number(e.quantity()));
                if(o.state.equals("CLAIMED"))alerts.send(Alerts.Kind.SLOT,o,o.item,now);
            }
            case FLIP -> {
                if(o.claimed>0||o.claimedMinimum>0){
                    alerts.send(Alerts.Kind.SYNC,o,"Частичный Flip • проверь "+o.item,now);
                    return;
                }
                if(o.price>0)session.prepareFlip(o.item,o.quantity,o.price);
                o.state="FLIPPED";o.filled=o.claimed=o.quantity;
                confirmed(o,now,"Чат","Перевод в Sell Offer");
                var offer=new OrderParser.Event(SETUP,false,o.item,o.quantity,0,0,-1,-1,-1);
                var sale=create(offer,now);sale.cost=o.price;sale.filled=0;
                sale.planId=o.planId;sale.portfolio=o.portfolio;sale.product=o.product;
                confirmed(sale,now,"Flip Order","Продажа • сверь цену");
            }
            case CANCEL -> {
                o.state="CANCELLED";confirmed(o,now,"Чат","Остаток отменён");
                alerts.send(Alerts.Kind.SLOT,o,o.item,now);
            }
            default -> {}
        }
    }

    // Only visible matching slots are reconciled. Paging or closing the GUI never cancels an order.
    void scan(List<OrderParser.Event> observations,long now){
        if(observations.isEmpty())return;
        // First reserve exact matches. A changed duplicate in the first slot
        // must not take the unchanged order that is still visible further down.
        var ordered=new ArrayList<>(observations);
        ordered.sort(Comparator.comparing(e->rows.stream().noneMatch(o->same(o,e)&&
                o.quantity==e.quantity()&&o.filled==e.filled()&&(e.claimed()<0||o.claimed==e.claimed()))));
        Set<Order> used=new HashSet<>();
        for(var e:ordered){
            if(e.kind()!=SNAPSHOT||e.quantity()<=0)continue;
            var candidates=rows.stream().filter(o->!used.contains(o)&&same(o,e)&&o.quantity==e.quantity()).toList();
            Order o;
            if(candidates.isEmpty()){
                // Ignore stale inventory updates immediately following a claim or cancellation.
                if(rows.stream().anyMatch(r->!r.open()&&r.buy==e.buy()&&r.item.equals(e.item())&&
                        r.quantity==e.quantity()&&now-r.updated<2500))continue;
                o=create(e,now);
            }else{
                var matched=candidates.stream().filter(v->v.filled==e.filled()).toList();
                if(candidates.size()>1&&matched.isEmpty()){
                    alerts.send(Alerts.Kind.SYNC,null,"Несколько одинаковых заявок • "+e.item(),now);
                    continue;
                }
                o=matched.isEmpty()?candidates.getFirst():matched.getFirst();
            }
            used.add(o);
            if(e.filled()>=0&&e.filled()<o.filled)continue;
            int count=e.filled();
            if(count<0&&e.claimable()>=0&&o.continuous&&o.claimed>=0)count=o.claimed+e.claimable();
            if(count>o.quantity||count>=0&&count<Math.max(o.filled,Math.max(o.claimed,o.claimedMinimum)))continue;
            if(count<0&&o.filled>0)continue;
            boolean unchanged=o.updated!=0 && o.source.equals("Manage Orders")&&
                    o.filled==count && (e.claimed()<0||e.claimed()<=o.claimed) &&
                    o.price==e.price() && !o.state.equals("UNKNOWN");
            if(unchanged){
                if(now-o.updated>=30000){o.updated=now;put("orders",o.id,now,o);}
                continue;
            }
            o.price=e.price();
            if(e.claimed()>=o.claimedMinimum)o.claimed=Math.max(o.claimed,e.claimed());
            else if(count==0)o.claimed=0;
            int before=o.filled;
            o.filled=count;
            String progress=count<0?"Сверка • объём округлён":"Заполнено "+number(count)+" из "+number(o.quantity);
            confirmed(o,now,"Manage Orders",progress);
            if(count>Math.max(0,before)&&count<o.quantity)
                alerts.send(Alerts.Kind.PARTIAL,o,o.item+" • "+number(count)+" / "+number(o.quantity),now);
        }
    }

    private void confirmed(Order o,long now,String source,String text){
        o.updated=now;o.source=source;
        boolean full=o.filled==o.quantity && o.completed==0;
        if(full)o.completed=now;
        if(o.open())o.state=o.filled==o.quantity?"FILLED":"ACTIVE";
        if(!o.active()||full){o.outbid=false;o.continuous=false;}
        if(o.product.isEmpty())o.product=product(o.item);
        if(o.planId.isEmpty()&&o.active()){
            if(o.buy)autoLink(o);
            else if(o.continuous)linkSale(o);
        }
        if(!o.planId.isEmpty()){
            if(o.buy)sync(o,now);
            else if(full)checkSold(o,now);
        }
        log(o,now,text);
        advice.remove(o.id);refresh=true;
        if(full)alerts.send(Alerts.Kind.FILLED,o,o.item+" × "+number(o.quantity),now);
    }

    private AfkBook.Position position(Order o,AfkBook.Plan plan){
        if(!o.buy || plan.status==AfkBook.Status.DONE || o.price<=0)return null;
        for(var r:plan.rows){
            var f=r.flip();
            if(!o.product.isBlank()?!o.product.equals(f.id()):!key(o.item).equals(key(f.name())))continue;
            long assigned=rows.stream().filter(v->v!=o && v.buy&&v.planId.equals(plan.id)&&v.product.equals(f.id()))
                    .mapToLong(v->v.state.equals("CANCELLED")?Math.max(0,v.filled):v.quantity).sum();
            if(r.archivedBought+assigned+o.quantity<=f.quantity())return r;
        }
        return null;
    }
    private void attach(Order o,AfkBook.Plan p,AfkBook.Position slot){
        o.planId=p.id;o.portfolio=p.options.name;o.product=slot.flip().id();
        if(p.status==AfkBook.Status.PLANNED){
            p.status=AfkBook.Status.BUYING;
            if(o.started>0)p.started=o.started;
        }
    }
    private void autoLink(Order o){
        if(o.price<=0)return;
        AfkBook.Plan candidate=null;
        AfkBook.Position slot=null;
        for(var p:settings.afk.saved){
            if(p.status==AfkBook.Status.SELLING || p.started>o.updated ||
                    o.updated-p.started>7*86400000L)continue;
            var r=position(o,p);
            if(r==null || Math.abs(r.flip().buy()-o.price)>Math.max(.10001,r.flip().buy()*.001))continue;
            if(candidate!=null)return;
            candidate=p;slot=r;
        }
        if(candidate!=null)attach(o,candidate,slot);
    }
    boolean link(Order o,AfkBook.Plan plan){
        if(!o.planId.isEmpty()||!settings.afk.saved.contains(plan))return false;
        var slot=position(o,plan);
        if(slot==null)return false;
        attach(o,plan,slot);
        long now=System.currentTimeMillis();
        sync(o,now);log(o,now,"Портфель • "+o.portfolio);
        return true;
    }
    private long sold(AfkBook.Plan plan,AfkBook.Position r,boolean reserved){
        return r.archivedSold+rows.stream().filter(v->!v.buy&&v.planId.equals(plan.id)&&v.product.equals(r.flip().id()))
                .mapToLong(v->reserved&&v.open()?v.quantity:Math.max(0,v.filled)).sum();
    }
    // Require a unique portfolio with enough claimed, unreserved stock. An unrelated
    // sale or two possible portfolios must not silently complete a plan.
    private void linkSale(Order sale){
        if(sale.cost<=0)return;
        AfkBook.Plan candidate=null;
        String product="";
        for(var p:settings.afk.saved)if(p.status==AfkBook.Status.BUYING||p.status==AfkBook.Status.SELLING){
            for(var r:p.rows){
                var f=r.flip();
                if(!sale.product.isEmpty()?!sale.product.equals(f.id()):!key(sale.item).equals(key(f.name())))continue;
                if(Math.abs(sale.cost-r.paid)>.001)continue;
                long claimed=r.archivedBought+rows.stream().filter(v->v.buy&&v.planId.equals(p.id)&&v.product.equals(f.id()))
                        .mapToLong(v->Math.max(0,v.claimed)).sum();
                if(claimed-sold(p,r,true)<sale.quantity)continue;
                if(candidate!=null)return;
                candidate=p;product=f.id();
            }
        }
        if(candidate!=null){sale.planId=candidate.id;sale.portfolio=candidate.options.name;sale.product=product;}
    }
    private void checkSold(Order sale,long now){
        for(var p:settings.afk.saved)if(p.id.equals(sale.planId)&&p.status!=AfkBook.Status.DONE&&
                p.rows.stream().allMatch(r->r.filled==r.flip().quantity()&&sold(p,r,false)==r.filled))
            alerts.send(Alerts.Kind.SOLD,sale,p.options.name+" • проверь получение монет",now);
    }
    private void sync(Order o,long now){
        for(var plan:settings.afk.saved)if(plan.id.equals(o.planId)){
            for(var r:plan.rows)if(r.flip().id().equals(o.product)){
                long total=r.archivedBought,booked=total;double paid=r.archivedCost;boolean uncertain=false;
                for(var v:rows)if(v.buy&&v.planId.equals(plan.id)&&v.product.equals(o.product)){
                    booked+=v.state.equals("CANCELLED")?Math.max(0,v.filled):v.quantity;
                    if(v.filled<0||v.price<=0){uncertain=true;continue;}
                    total+=v.filled;paid+=v.filled*v.price;
                }
                r.booked=(int)Math.min(booked,r.flip().quantity());
                if(!uncertain && total<=r.flip().quantity() && total>=r.filled){
                    boolean changed=total!=r.filled;
                    r.filled=(int)total;
                    if(total>0)r.paid=paid/total;
                    if(changed && plan.rows.stream().allMatch(s->s.filled==s.flip().quantity()))
                        alerts.send(Alerts.Kind.READY,o,plan.options.name+" • куплены все позиции",now);
                }
            }
            if(!settings.afk.sync())error="Не удалось записать портфель";
            return;
        }
    }

    void monitor(long now){
        var raw=market.bz.raw;
        if(raw==null||!raw.has("lastUpdated")||now-raw.get("lastUpdated").getAsLong()>180000){
            advice.clear();for(var o:rows)o.outbid=false;lastMarket=0;return;
        }
        long time=raw.get("lastUpdated").getAsLong();
        var page=market.bz.page;
        if(!refresh&&time==lastMarket&&catalog==market.itemNames&&lastTax==settings.tax(market.quad)&&page==lastPage)return;
        var products=Bazaar.products(raw);
        if(products==null)return;
        index(products);
        lastMarket=time;lastTax=settings.tax(market.quad);refresh=false;advice.clear();
        lastPage=page;
        List<Bazaar.Flip> alternatives=page!=null&&page.updated()==time&&page.options().tax()==lastTax?page.flips():List.of();
        for(var o:rows){
            if(!o.state.equals("ACTIVE"))continue;
            if(o.product.isEmpty()){
                o.product=product(o.item);
                if(o.product.isEmpty())continue;
                if(o.planId.isEmpty()&&o.buy){
                    autoLink(o);
                    if(!o.planId.isEmpty())sync(o,now);
                }
                put("orders",o.id,o.updated,o);
            }
            Advice a=OrderAdvisor.evaluate(o,raw,lastTax,rows,alternatives,now);
            if(a==null){o.outbid=false;continue;}
            advice.put(o.id,a);
            boolean was=o.outbid;
            o.outbid=o.price>0&&a.best()>0&&(o.buy?a.best()>o.price:a.best()<o.price);
            if(was!=o.outbid)log(o,now,o.outbid?"Перебит • "+number(a.best()):"Цена снова лучшая");
            alerts.market(o,a,now);
        }
    }
    private double lastTax;
    private Market.Page lastPage;
}
