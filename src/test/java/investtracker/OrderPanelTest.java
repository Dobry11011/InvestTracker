package investtracker;

import java.awt.image.BufferedImage;
import java.time.Instant;
import java.time.ZoneOffset;
import java.nio.file.*;
import java.util.List;
import javax.imageio.ImageIO;
import investtracker.OrderTracker.Order;

/** Render and click the actual controls without a Minecraft login.
 * Pass a folder as the sole argument to save illustrative QA images. */
public final class OrderPanelTest {
    private static final long NOW=Instant.parse("2026-12-25T12:00:00Z").toEpochMilli();
    private static final long HOUR=3600000;
    private final Market market=new Market();
    private final Dashboard ui=new Dashboard(new Settings(null),new Session(),market,()->{});
    private final BufferedImage image=new BufferedImage(Dashboard.W,Dashboard.H,BufferedImage.TYPE_INT_ARGB);
    private final ItemIcons icons=ItemIconsTest.preview(market);

    private static Order row(String id,int n,boolean buy,long start,int min,String state,boolean exact){
        Order o=new Order();
        o.id="order-"+n;o.item=id.equals("ENCHANTED_COAL")?"Enchanted Coal":"Enchanted Iron";
        o.product=id;o.buy=buy;o.quantity=10000;o.filled=4500;
        o.price=1200;o.cost=buy?-1:1080;o.state=state;
        o.started=start;o.updated=start+min*60000L;o.source="Manage Orders";
        if(List.of("FILLED","CLAIMED","FLIPPED").contains(state)){
            o.completed=o.updated;o.filled=o.quantity;o.exact=exact;
        }
        return o;
    }
    private static void statistics(){
        String item="ENCHANTED_COAL";
        var orders=List.of(
                row(item,0,true,NOW-HOUR,10,"FILLED",true),
                row(item,1,true,NOW-HOUR,19,"FLIPPED",true),
                row(item,2,true,NOW-HOUR,55,"CLAIMED",false),
                row(item,3,false,NOW-6*HOUR,41,"CLAIMED",true),
                row(item,4,false,NOW-HOUR,45,"CANCELLED",false),
                row(item,5,true,NOW-HOUR,18,"ACTIVE",false),
                row(item,6,true,NOW-200*HOUR,46,"FILLED",true),
                row("ENCHANTED_IRON",7,true,NOW-HOUR,56,"FILLED",true));
        var stats=OrderPanel.stats(orders,item,NOW,7,ZoneOffset.UTC);
        assert stats.total()==6 && stats.filled()==4 && stats.cancelled()==1;
        assert stats.samples()==3;
        assert stats.median()[0]==14.5 && stats.hours()[2][0]==14.5;
        assert stats.median()[1]==41 && stats.hours()[1][1]==41;
        assert OrderPanel.stats(orders,null,NOW,0,ZoneOffset.UTC).total()==8;
        assert OrderPanel.stats(orders,null,NOW,7,ZoneOffset.ofHours(2)).hours()[3][0]==19;
        assert OrderPanel.stats(List.of(),null,NOW,30,ZoneOffset.UTC).samples()==0;
        orders.getFirst().filled=-1;
        assert OrderPanel.amount(orders.getFirst()).equals("— / 10 000");
    }
    private void draw(){ui.render(image,icons::icon,-1,-1,NOW);}
    private void click(int x,int y){draw();ui.click(x,y);}
    private AfkBook.Plan sampleMarket(){
        market.bz.raw=com.google.gson.JsonParser.parseString("""
                {"products":{"ENCHANTED_COAL":{
                  "sell_summary":[{"pricePerUnit":1205,"amount":30000,"orders":1}],
                  "buy_summary":[{"pricePerUnit":1300.1,"amount":9000,"orders":4}],
                  "quick_status":{"sellMovingWeek":10080000,"buyMovingWeek":20160000}}}}
                """).getAsJsonObject();
        market.bz.raw.addProperty("lastUpdated",NOW);
        var alt=new Bazaar.Flip("IRON","Iron",1000,1100,5000,425000,8.5,400000,
                12,55,"Средняя",12,0,100000,100000);
        market.bz.page=new Market.Page(NOW,1,1,List.of(alt),List.of(),market.options(ui.s));
        ui.orders.monitor(NOW);
        var flip=new Bazaar.Flip("ENCHANTED_COAL","Enchanted Coal",1200,1300,10000,830000,6.9,500000,
                14,58,"Средняя",12,0,100000,100000);
        var plan=new AfkBook.Plan(new AfkBook.Config(),NOW-HOUR,NOW-HOUR,20000000,ui.s.tax(false),
                List.of(new AfkPlanner.Pick(flip,80)));
        ui.s.afk.saved.add(plan);
        return plan;
    }
    private void preview(String[] args,String name,BufferedImage frame)throws Exception{
        if(args.length>0){
            Path path=Files.createDirectories(Path.of(args[0]));
            ImageIO.write(frame,"png",path.resolve(name+".png").toFile());
        }
    }
    private void test(String[] args)throws Exception{
        ui.go(Dashboard.ORDERS);draw();
        ui.go(Dashboard.ANALYTICS);draw();
        ui.go(Dashboard.ORDERS);
        var rows=ui.orders.orders();
        for(int i=0;i<8;i++){
            var o=row(i==0?"ENCHANTED_COAL":"ENCHANTED_IRON",i,i%2==0,NOW-HOUR*(i+1),20,i==1?"FILLED":"ACTIVE",i==1);
            rows.add(o);
        }
        for(int i=0;i<12;i++){
            rows.add(row("ENCHANTED_IRON",10+i,i%2==0,NOW-(i*2+2)*HOUR,7+i,"CLAIMED",true));
        }
        var plan=sampleMarket();
        assert rows.getFirst().outbid && ui.orders.advice(rows.getFirst()).opportunity()>0;
        draw();assert ui.maximum==3;
        preview(args,"orders",image);
        click(1390,693);assert ui.offset==3;
        click(1101,252);assert ui.editing();
        ui.type("coal");ui.confirm();draw();assert ui.maximum==0;
        click(445,431);click(1220,250);click(1300,376);
        assert rows.getFirst().planId.equals(plan.id)&&plan.rows.getFirst().filled==4500;
        draw();preview(args,"order",image);
        click(1238,688);draw();preview(args,"advisor",image);
        ui.escape();
        ui.escape();assert ui.query.equals("coal");
        click(1410,250);assert ui.query.isEmpty();
        click(1330,316);draw();assert ui.maximum==7;
        click(1122,316);draw();assert ui.maximum==0;
        ui.go(Dashboard.ANALYTICS);draw();preview(args,"analytics",image);
        click(965,252);click(1120,249);assert ui.editing();
        ui.type("iron");ui.confirm();click(321,387);draw();
        click(1414,251);draw();
        assert Hud.height(true)==Hud.HEIGHT;
        BufferedImage hud=new BufferedImage(Hud.WIDTH,Hud.height(false),BufferedImage.TYPE_INT_ARGB);
        Hud.render(hud,icons::icon,ui.session.snapshot(false,NOW),false,0,ui.orders,21);
        assert (hud.getRGB(14,389)>>>24)>128;
        preview(args,"order-hud",hud);
    }
    public static void main(String[] args)throws Exception{
        statistics();
        OrderPanelTest test=new OrderPanelTest();
        try{test.test(args);}finally{test.market.close();}
        System.out.println("OrderPanelTest OK (order navigation, historical medians, HUD)");
    }
}
