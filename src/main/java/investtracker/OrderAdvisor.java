package investtracker;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.List;
import static java.lang.Double.NaN;
import static java.lang.Double.isFinite;
import investtracker.OrderTracker.Advice;
import investtracker.OrderTracker.Order;

/** Optional scenarios for a manually placed order. Never generates a fill or changes inventory. */
final class OrderAdvisor {
    private OrderAdvisor(){}
    private static final String UNKNOWN="Недостаточно данных";

    static Advice evaluate(Order o,JsonObject raw,double tax,List<Order> history,List<Bazaar.Flip> alternatives,long now){
        if(o==null || o.product==null || o.product.isBlank() || !(tax>=0&&tax<1))return null;
        try{
            JsonObject products=Bazaar.products(raw);
            if(products==null || !raw.has("lastUpdated") || !products.has(o.product))return null;
            long stamp=raw.get("lastUpdated").getAsLong();
            if(stamp<=0 || stamp<now-180_000 || stamp>now+90_000)return null;
            var product=products.getAsJsonObject(o.product);
            Bazaar.Side bid=Bazaar.side(product,false), ask=Bazaar.side(product,true);
            if(bid==null || ask==null || bid.ticks()>=ask.ticks())return null;
            Bazaar.Side side=o.buy?bid:ask;
            double best=side.ticks()/10d;
            long own=Math.round(o.price*10);
            if(o.quantity<=0 || o.filled<0 || o.filled>=o.quantity || own<=0 ||
                    own>Bazaar.MAX_OFFER_TICKS || Math.abs(o.price*10-own)>.00001 ||
                    (o.buy?own>=ask.ticks():own<=bid.ticks())){
                return new Advice(best,NaN,NaN,NaN,NaN,NaN,0,0,NaN,UNKNOWN);
            }
            return compare(o,product,bid,ask,own,tax,history==null?List.of():history,alternatives,now);
        }catch(IllegalStateException | ClassCastException | NumberFormatException | UnsupportedOperationException malformed){
            return null;
        }
    }

    private static Advice compare(Order o,JsonObject product,Bazaar.Side bid,Bazaar.Side ask,long own,
                                  double tax,List<Order> history,List<Bazaar.Flip> alternatives,long now){
        int left=o.quantity-o.filled;
        boolean outbid=o.buy?bid.ticks()>own:ask.ticks()<own;
        Bazaar.Side side=o.buy?bid:ask;
        boolean gap=ask.ticks()-bid.ticks()>1;
        long newTicks=outbid?side.ticks()+(gap?(o.buy?1:-1):0):own;
        double suggested=newTicks/10d;
        if((o.buy?newTicks>5_000_000_000L:newTicks>Bazaar.MAX_OFFER_TICKS/left))suggested=NaN;
        // Only re-price the remaining quantity. The filled part keeps the original price.
        double sell=o.buy?(ask.ticks()-(ask.ticks()-Math.max(own,bid.ticks())>1?1:0))/10d:suggested;
        double keep=NaN,replace=NaN,cancel=NaN;
        if(o.buy){
            double margin=sell*(1-tax)-o.price;
            keep=o.quantity*margin;
            replace=keep-left*(suggested-o.price);
            cancel=o.filled*margin;
        }else if(isFinite(o.cost)&&o.cost>0){
            keep=o.quantity*(o.price*(1-tax)-o.cost);
            replace=keep+left*(suggested-o.price)*(1-tax);
            double instant=liquidate(product.getAsJsonArray("sell_summary"),left,history,o.product);
            cancel=(o.filled*o.price+instant)*(1-tax)-o.quantity*o.cost;
        }

        var levels=product.getAsJsonArray(o.buy?"sell_summary":"buy_summary");
        double unit=adjusted(o,side.minutesPerUnit(),history,now);
        // Count only strictly better levels. At the same price the public book
        // does not reveal an individual's queue position. The visible tail can be incomplete.
        double ahead=0;
        for(var element:levels){
            var row=element.getAsJsonObject();
            long ticks=Math.round(row.get("pricePerUnit").getAsDouble()*10);
            if(o.buy?ticks<=own:ticks>=own)break;
            ahead+=row.get("amount").getAsLong();
        }
        double visibleDelay=0;
        if(ahead>0 && isFinite(unit)){
            long week=product.getAsJsonObject("quick_status").get(o.buy?"sellMovingWeek":"buyMovingWeek").getAsLong();
            visibleDelay=Bazaar.WEEK_MINUTES*ahead/week;
        }
        int minutes=estimate(left*unit+visibleDelay);
        int faster=!isFinite(suggested)?0:outbid?estimate(left*unit+.5):minutes;
        double released=o.buy?left*o.price:Math.max(0,cancel+o.quantity*o.cost-o.filled*o.price*(1-tax));
        double elapsed=o.started<=0||o.started>now?0:(now-o.started)/60000d;
        double opportunity=alternative(o.product,alternatives,released,elapsed);
        String recommendation=UNKNOWN;
        if(isFinite(keep) && "ACTIVE".equals(o.state)){
            if(o.buy && keep<=cancel)recommendation="Отменить остаток • маржа исчерпана";
            else if(!outbid)recommendation="Оставить • цена конкурентна";
            else if(minutes>0 && faster>0 && isFinite(replace)){
                double saved=minutes-faster;
                double freed=alternative(o.product,alternatives,released,saved);
                if(!o.buy && isFinite(cancel) && cancel>0 && cancel+alternative(o.product,alternatives,released,minutes)>keep
                        && cancel+alternative(o.product,alternatives,released,faster)>replace)
                    recommendation="Продать сразу • есть выгодная альтернатива";
                else if(saved>=2 && replace>(o.buy?Math.max(0,cancel):0)
                        && gap && (isFinite(freed)?freed>keep-replace:
                            replace>=keep*.95 && faster*2<=minutes))
                    recommendation="Перевыставить • быстрее при сохранении прибыли";
                else recommendation="Оставить • проверь альтернативы";
            }
        }
        return new Advice(side.ticks()/10d,suggested,sell,keep,replace,cancel,minutes,faster,opportunity,recommendation);
    }

    // Exclude the player's own live buy orders from immediately executable bids.
    private static double liquidate(JsonArray bids,int left,List<Order> history,String product){
        double revenue=0;
        for(var element:bids){
            JsonObject level=element.getAsJsonObject();
            long ticks=Math.round(level.get("pricePerUnit").getAsDouble()*10);
            long available=level.get("amount").getAsLong();
            for(var order:history){
                if(order.buy && order.active() && product.equals(order.product) && Math.round(order.price*10)==ticks)
                    available=Math.max(0,available-(order.quantity-Math.max(0,order.filled)));
            }
            int quantity=(int)Math.min(left,available);
            revenue+=quantity*(double)ticks/10;
            left-=quantity;
            if(left==0)return revenue;
        }
        return NaN;
    }

    private static int estimate(double minutes){
        return !isFinite(minutes)||minutes<=0?0:(int)Math.ceil(minutes);
    }

    // Blend with median duration per unit for the same side, item and similar lot size.
    // Only complete, timed observations are valid. A later GUI check is not a timestamp.
    private static double adjusted(Order o,double model,List<Order> history,long now){
        if(!isFinite(model))return model;
        List<Double> samples=new ArrayList<>();
        for(Order sample:history){
            if(sample==o || !sample.exact || sample.buy!=o.buy || !o.product.equals(sample.product)
                    || sample.started<=0 || sample.completed<=sample.started || sample.completed>now
                    || sample.filled!=sample.quantity || sample.quantity<o.quantity*.5 || sample.quantity>o.quantity*1.5
                    || !("FILLED".equals(sample.state)||"CLAIMED".equals(sample.state)||"FLIPPED".equals(sample.state)))continue;
            samples.add((sample.completed-sample.started)/60000d/sample.quantity);
        }
        int n=samples.size();
        if(n<5)return model;
        samples.sort(Double::compare);
        double median=(samples.get((n-1)/2)+samples.get(n/2))/2;
        double weight=n<15?.15:n<30?.30:n<60?.45:.60;
        return model*(1-weight)+median*weight;
    }

    // One competing trade at a time, capped by its risk-adjusted batch and available
    // capital. This counterfactual assumes today's opportunities, not historical quotes.
    private static double alternative(String product,List<Bazaar.Flip> alternatives,double capital,double minutes){
        if(alternatives==null || !(capital>0) || !(minutes>0))return NaN;
        double best=0;
        for(var f:alternatives){
            if(product.equals(f.id()) || f.risk()>55 || f.quantity()<=0 || !(f.buy()>0))continue;
            int affordable=(int)Math.min(f.quantity(),Math.floor(capital/f.buy()));
            double time=Math.min(minutes,f.maxMinutes());
            double gain=f.hourly()*time/60*affordable/f.quantity();
            if(isFinite(gain))best=Math.max(best,gain);
        }
        return best>0?best:NaN;
    }
}
