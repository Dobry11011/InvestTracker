package investtracker;

import com.google.gson.JsonParser;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import static investtracker.Alerts.Kind.*;

/** Exercise the ledger through real chat and inventory parsers, including a database reopen. */
public final class OrderTrackerTest {
    private static final long NOW=1_800_000_000_000L;
    private static final String BUY="[Bazaar] Buy Order Setup! 1,000x Coal for 4,000 coins.";
    private static final String FULL="[Bazaar] Your Buy Order for 1,000x Coal was filled!";
    private static final String CLAIM="[Bazaar] Claimed 1,000x Coal worth 4,000 coins bought for 4 each!";

    private static OrderParser.Event partial(int slot){
        return OrderParser.row("Your Bazaar Orders","BUY Coal",List.of("Order amount: 1,000x",
                "Filled: 400/1k (40%)","Price per unit: 4 coins","You have 300 items to claim!"),slot,"Alex");
    }
    private static AfkBook.Plan plan(String name){
        var c=new AfkBook.Config();
        c.name=name;c.slots=1;c.wallet=false;
        var flip=new Bazaar.Flip("COAL","Coal",4,5,1000,937.5,23.44,100000,15,55,"Средняя",10,0,100000,100000);
        return new AfkBook.Plan(c,NOW-100,NOW-100,5000,.0125,List.of(new AfkPlanner.Pick(flip,80)));
    }

    private static void active(OrderTracker t,Settings settings,Market market){
        t.connect("alex");t.detect("Apple",true);
        assert t.profile.equals("alex:apple") && t.error.isEmpty():t.error;
        t.alerts.options.smart=false;
        t.alerts.options.off.remove(PARTIAL);
        t.alerts.save();
        var p=plan("Ночной");
        assert settings.afk.save(p);
        t.message(BUY,NOW);t.message(BUY,NOW+25);
        assert t.orders().size()==1 && t.slots()==1 && t.watching();
        var o=t.orders().getFirst();
        assert o.planId.equals(p.id) && p.status==AfkBook.Status.BUYING;
        assert o.quantity==1000 && o.price==4 && o.filled==0 && p.rows.getFirst().filled==0;
        market.bz.raw=JsonParser.parseString("""
                {"products":{"COAL":{
                  "sell_summary":[{"pricePerUnit":4.2,"amount":5000,"orders":2}],
                  "buy_summary":[{"pricePerUnit":5,"amount":3000,"orders":1}],
                  "quick_status":{"sellMovingWeek":10080000,"buyMovingWeek":20160000}}}}
                """).getAsJsonObject();
        market.bz.raw.addProperty("lastUpdated",NOW);
        t.monitor(NOW+100);
        assert t.advice(o)!=null && o.outbid && o.filled==0;
        assert t.alerts.notices.stream().anyMatch(n->n.kind==OUTBID);
        t.monitor(NOW+181000);
        assert t.advice(o)==null && !o.outbid && o.filled==0;
        t.scan(List.of(partial(1)),NOW+182000);
        assert o.filled==400 && o.claimed==100 && !o.exact && p.rows.getFirst().filled==400;
        int entries=t.events(o.id).size();
        t.scan(List.of(partial(2)),NOW+183000);
        var rounded=OrderParser.row("Your Bazaar Orders","BUY Coal",List.of("Order amount: 1,000x",
                "Filled: 0.5k/1k (50%)","Price per unit: 4 coins"),3,"Alex");
        t.scan(List.of(rounded),NOW+183500);
        assert o.filled==400&&o.claimed==100;
        t.scan(List.of(),NOW+184000);
        assert t.orders().size()==1 && t.events(o.id).size()==entries && o.active();
        assert t.alerts.notices.stream().filter(n->n.kind==PARTIAL).count()==1;
        t.message(FULL,NOW+185000);t.message(FULL,NOW+186000);
        assert o.exact && o.completed==NOW+185000 && o.state.equals("FILLED");
        assert !t.watching() && t.slots()==1 && p.rows.getFirst().filled==1000;
        assert t.alerts.notices.stream().filter(n->n.kind==FILLED).count()==1;
        assert t.alerts.notices.stream().anyMatch(n->n.kind==READY);
        t.message("[Bazaar] Claimed 900x Coal worth 3,600 coins bought for 4 each!",NOW+187000);
        assert o.state.equals("CLAIMED") && o.claimed==1000 && t.slots()==0;
        t.scan(List.of(partial(3)),NOW+187500);
        assert t.orders().size()==1;
        t.alerts.readAll();
        assert t.error.isEmpty():t.error;
    }

    private static void ambiguity(OrderTracker t,Settings settings){
        assert t.manualProfile("Banana");
        t.detect("apple",false);
        assert t.profile.equals("alex:banana") && settings.afk.saved.isEmpty();
        assert t.orders().isEmpty() && t.alerts.notices.isEmpty() && t.alerts.options.smart;
        var one=plan("Первый");
        assert settings.afk.save(one) && settings.afk.save(plan("Второй"));
        t.message(BUY,NOW);t.message(BUY,NOW+1000);
        assert t.slots()==2 && t.orders().stream().allMatch(o->o.planId.isEmpty());
        t.message(FULL,NOW+2000);
        t.message(CLAIM,NOW+3000);
        t.message("[Bazaar] Cancelled! Refunded 4,000 coins from cancelling Buy Order!",NOW+4000);
        assert t.orders().stream().allMatch(o->o.filled==0 && o.claimed==0 && o.state.equals("ACTIVE"));
        assert t.alerts.notices.stream().anyMatch(n->n.kind==SYNC);
        assert t.link(t.orders().getFirst(),one) && !t.link(t.orders().getLast(),one);
        t.detect("lime",true);
        assert t.profile.equals("alex:lime");
        t.scan(List.of(partial(10),partial(11)),NOW);
        t.scan(List.of(partial(11),partial(10)),NOW+1000);
        assert t.slots()==2 && t.orders().stream().allMatch(o->o.started==0 && o.filled==400);
        var updated=new OrderParser.Event(OrderParser.Kind.SNAPSHOT,true,"Coal",1000,550,100,4,-1,11);
        t.scan(List.of(updated,partial(10)),NOW+2000);
        assert t.slots()==2 && t.orders().stream().mapToInt(o->o.filled).sum()==950;
        t.connect("steve");t.detect("apple",true);
        assert t.profile.equals("steve:apple") && t.orders().isEmpty() && settings.afk.saved.isEmpty();
        t.message(BUY,NOW);
        t.message("[Bazaar] Cancelled! Refunded 4,000 coins from cancelling Buy Order!",NOW+1000);
        assert t.orders().getFirst().state.equals("CANCELLED") && t.slots()==0;
    }

    private static void splitPortfolio(OrderTracker t,Settings settings,Session session){
        t.connect("alex");t.detect("grape",true);
        var p=plan("Раздельная покупка");
        assert settings.afk.save(p);
        for(int i=0;i<2;i++){
            int n=i==0?300:700;
            long start=NOW+10000*i;
            t.message("[Bazaar] Buy Order Setup! "+n+"x Coal for "+(4*n)+" coins.",start);
            t.message("[Bazaar] Your Buy Order for "+n+"x Coal was filled!",start+100);
            String claim="[Bazaar] Claimed "+n+"x Coal worth "+(4*n)+" coins bought for 4 each!";
            t.message(claim,start+500);session.accept(claim,start+500);
            if(i==0){
                assert p.unplaced()==2800;
                assert t.clearHistory();
                t.reload();p=settings.afk.saved.getFirst();
                assert t.orders().isEmpty()&&session.unitCost("Coal",300)==4;
            }
        }
        assert p.rows.getFirst().filled==1000&&p.unplaced()==0;
        t.message("[Bazaar] Sell Offer Setup! 1,000x Coal for 6,000 coins.",NOW+30000);
        assert t.orders().getFirst().planId.equals(p.id);
        t.message("[Bazaar] Your Sell Offer for 1,000x Coal was filled!",NOW+40000);
        assert t.alerts.notices.stream().anyMatch(n->n.kind==SOLD);
        assert session.snapshot(false,NOW+40000).profit()==0;
    }
    private static void inventory(OrderTracker t,Session session){
        t.connect("alex");t.detect("apple",true);
        assert session.record(false,true,"Coal",600,2400,NOW);
        assert session.record(false,true,"Coal",400,2000,NOW+500);
        assert session.record(true,true,"Coal",1,100,NOW+1000);
        t.message("[Bazaar] Sell Offer Setup! 1,000x Coal for 6,000 coins.",NOW+200000);
        assert t.orders().getFirst().cost==4.4;
        assert t.store.list(t.profile,"transactions").size()==3;
        assert t.error.isEmpty():t.error;
    }

    private static void directFlip(OrderTracker t,Session session){
        t.detect("kiwi",true);
        t.message(BUY,NOW);
        var buy=t.orders().getFirst();
        t.message(FULL,NOW+500);
        t.message("[Bazaar] Order Flipped! 1,000x Coal for 937.5 coins of total expected profit.",NOW+1000);
        var sell=t.orders().getFirst();
        assert buy.state.equals("FLIPPED") && t.slots()==1 && !sell.buy && sell.cost==4;
        assert sell.price<0 && t.store.list(t.profile,"transactions").isEmpty();
        assert session.snapshot(false,NOW+1000).profit()==0;
        var offer=OrderParser.row("Your Bazaar Orders","SELL Coal",
                List.of("Offer amount: 1,000x","Price per unit: 5 coins","Filled: 250/1k (25%)"),2,"Alex");
        t.scan(List.of(offer),NOW+1500);
        assert t.orders().size()==2 && sell.price==5 && sell.filled==250;
        t.message("[Bazaar] Claimed 1,234.4 coins from selling 250x Coal at 5 each!",NOW+2000);
        assert sell.claimed==250 && sell.filled==250 && sell.active();
        t.message("[Bazaar] Cancelled! Returned 750x Coal from cancelling Sell Offer!",NOW+2500);
        assert sell.state.equals("CANCELLED") && sell.filled==250 && t.slots()==0;
    }

    private static void reopen(OrderTracker t,Settings settings,Session session){
        t.connect("alex");t.detect("apple",true);
        assert t.error.isEmpty():t.error;
        assert t.orders().size()==2 && t.orders().getFirst().state.equals("UNKNOWN") && !t.watching();
        var closed=t.orders().getLast();
        assert closed.exact && closed.state.equals("CLAIMED") && t.events(closed.id).size()>=4;
        assert !t.alerts.options.smart && !t.alerts.notices.isEmpty() && t.alerts.notices.stream().allMatch(n->n.read);
        assert settings.afk.saved.getFirst().rows.getFirst().filled==1000;
        assert session.unitCost("Coal",1000)==4.4 && session.holdings(true).getFirst().cost()==100;
        assert t.store.list(t.profile,"transactions").size()==3;
        t.message("[Bazaar] Your Sell Offer for 1,000x Coal was filled!",NOW+300000);
        var sell=t.orders().getFirst();
        assert !sell.exact && sell.state.equals("FILLED") && t.slots()==1;
        assert session.record(false,false,"Coal",700,4200,NOW+301000);
        assert session.snapshot(false,NOW+301000).profit()==1300 && session.unitCost("Coal",300)==5;
        assert t.clearHistory():t.error;
        t.reload();
        assert t.error.isEmpty() && t.orders().size()==1 && t.orders().getFirst().id.equals(sell.id);
        assert t.events(sell.id).isEmpty() && t.alerts.notices.isEmpty() && !t.alerts.options.smart;
        for(String type:List.of("transactions","sessions","events","notifications"))assert t.store.list(t.profile,type).isEmpty();
        assert session.unitCost("Coal",300)==5 && settings.afk.saved.size()==1;
        t.detect("banana",true);
        assert t.orders().size()==2 && !t.alerts.notices.isEmpty() && session.stock().isEmpty();
        assert !t.events(t.orders().getFirst().id).isEmpty();
        t.disconnect();
        assert t.orders().isEmpty() && !t.manualProfile("apple");
    }

    public static void main(String[] args) throws Exception {
        Path root=Files.createTempDirectory("investtracker-ledger-");
        var market=new Market();
        try{
            var settings=new Settings(null);
            var session=new Session();
            try(var t=new OrderTracker(settings,session,market)){
                t.initialize(root);
                active(t,settings,market);
                ambiguity(t,settings);
                splitPortfolio(t,settings,session);
                directFlip(t,session);
                inventory(t,session);
            }
            settings=new Settings(null);
            session=new Session();
            try(var t=new OrderTracker(settings,session,market)){
                t.initialize(root);
                reopen(t,settings,session);
            }
        }finally{
            market.close();
            try(var paths=Files.walk(root)){
                for(Path path:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(path);
            }
        }
        System.out.println("OrderTrackerTest OK");
    }
}
