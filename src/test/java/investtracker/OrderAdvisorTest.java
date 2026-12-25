package investtracker;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.util.ArrayList;
import java.util.List;
import investtracker.OrderTracker.Order;

public final class OrderAdvisorTest {
    private static final long NOW=1_800_000_000_000L;
    private static final double TAX=.01125;

    private static Order order(boolean buy,double price,int quantity,int filled){
        var o=new Order();
        o.product="COAL";o.buy=buy;o.quantity=quantity;o.price=price;o.filled=filled;
        o.started=NOW-60*60000L;o.state="ACTIVE";o.cost=1100;
        return o;
    }

    private static JsonObject market(){
        var raw=JsonParser.parseString("""
            {"products":{"COAL":{
                "sell_summary":[{"pricePerUnit":1205,"amount":30000,"orders":1},
                                {"pricePerUnit":1200,"amount":11000,"orders":2}],
                "buy_summary":[{"pricePerUnit":1300.1,"amount":9000,"orders":4},
                               {"pricePerUnit":1310,"amount":7000,"orders":10}],
                "quick_status":{"sellMovingWeek":10080000,"buyMovingWeek":20160000}}}}
            """).getAsJsonObject();
        raw.addProperty("lastUpdated",NOW);
        return raw;
    }

    private static void equal(double a,double b){assert Math.abs(a-b)<.00001:a+" vs "+b;}
    public static void main(String[] args){
        var buy=order(true,1200,10000,4500);
        var raw=market();
        var alt=new Bazaar.Flip("IRON","Iron",1000,1100,5000,425000,8.5,400000,
                12,55,"Средняя",12,0,100000,100000);
        var a=OrderAdvisor.evaluate(buy,raw,TAX,List.of(),List.of(alt),NOW);
        equal(a.best(),1205);equal(a.suggested(),1205.1);equal(a.sell(),1300);
        equal(a.keep(),853750);equal(a.replace(),825700);equal(a.cancel(),384187.5);
        assert a.minutes()>a.faster() && a.faster()>0 && a.opportunity()>0;
        assert a.recommendation().startsWith("Перевыставить");
        equal(buy.price,1200);assert buy.filled==4500;
        var low=OrderAdvisor.evaluate(buy,raw,.10,List.of(),List.of(),NOW);
        assert low.recommendation().startsWith("Отменить");
        var fresh=OrderAdvisor.evaluate(order(true,1205,10000,0),raw,TAX,List.of(),List.of(),NOW);
        assert fresh.recommendation().startsWith("Оставить");
        equal(fresh.suggested(),1205);
        assert OrderAdvisor.evaluate(buy,raw,TAX,List.of(),List.of(),NOW+180001)==null;
        assert OrderAdvisor.evaluate(buy,raw,TAX,List.of(),List.of(),NOW-90001)==null;

        var sell=order(false,1310,34000,2000);
        var b=OrderAdvisor.evaluate(sell,raw,TAX,List.of(),List.of(),NOW);
        equal(b.best(),1300.1);equal(b.suggested(),1300);
        equal(b.keep(),34000*(1310*(1-TAX)-1100));
        equal(b.replace(),(2000*1310+32000*1300)*(1-TAX)-34000*1100);
        equal(b.cancel(),(2000*1310+30000*1205+2000*1200)*(1-TAX)-34000*1100);
        var ownBid=order(true,1205,12000,0);
        var excluded=OrderAdvisor.evaluate(sell,raw,TAX,List.of(ownBid),List.of(),NOW);
        assert Double.isNaN(excluded.cancel());
        sell.cost=-1;
        var unknown=OrderAdvisor.evaluate(sell,raw,TAX,List.of(),List.of(),NOW);
        assert Double.isNaN(unknown.replace()) && Double.isNaN(unknown.keep())
                && Double.isNaN(unknown.cancel()) && unknown.recommendation().startsWith("Недостаточно");
        sell.filled=-1;
        assert Double.isNaN(OrderAdvisor.evaluate(sell,raw,TAX,List.of(),List.of(),NOW).keep());

        var history=new ArrayList<Order>();
        for(int i=0;i<6;i++){
            Order previous=order(true,1205,10000,10000);
            previous.completed=previous.started+55*60000L;
            previous.state="FILLED";previous.exact=i<4;history.add(previous);
        }
        var unadjusted=OrderAdvisor.evaluate(buy,raw,TAX,history,List.of(),NOW);
        assert unadjusted.minutes()==a.minutes();
        history.get(4).exact=true;
        var adjusted=OrderAdvisor.evaluate(buy,raw,TAX,history,List.of(),NOW);
        assert adjusted.minutes()>a.minutes() && adjusted.faster()>a.faster();
        history.get(4).product="IRON";
        assert OrderAdvisor.evaluate(buy,raw,TAX,history,List.of(),NOW).minutes()==a.minutes();
        var product=raw.getAsJsonObject("products").getAsJsonObject("COAL");
        product.remove("quick_status");
        assert OrderAdvisor.evaluate(buy,raw,TAX,List.of(),List.of(),NOW).minutes()==0;
        product.remove("buy_summary");
        assert OrderAdvisor.evaluate(buy,raw,TAX,List.of(),List.of(),NOW)==null;
        System.out.println("OrderAdvisorTest OK (tax, remainder, depth, ownership, timing, stale quotes)");
    }
}
