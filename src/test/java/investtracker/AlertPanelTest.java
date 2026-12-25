package investtracker;

import java.awt.image.BufferedImage;
import java.nio.file.*;
import java.time.Instant;
import javax.imageio.ImageIO;
import static investtracker.Alerts.Kind.*;

/** Exercises rendered hit targets, including a jump to the Bazaar advisor from Auction House. */
public final class AlertPanelTest {
    private static final long NOW=Instant.parse("2026-12-25T12:00:00Z").toEpochMilli();
    private final Market market=new Market();
    private final Dashboard ui=new Dashboard(new Settings(null),new Session(),market,()->{});
    private final Alerts alerts=ui.orders.alerts;
    private final BufferedImage frame=new BufferedImage(Dashboard.W,Dashboard.H,BufferedImage.TYPE_INT_ARGB);
    private void draw(){ui.render(frame,null,-1,-1,NOW);}
    private void click(int x,int y){draw();ui.click(x,y);}
    private void preview(String[] args,String name)throws Exception{
        draw();
        if(args.length>0)ImageIO.write(frame,"png",
                Files.createDirectories(Path.of(args[0])).resolve(name+".png").toFile());
    }
    private void inbox(String[] args)throws Exception{
        ui.go(Dashboard.ALERTS);draw();assert ui.maximum==0;
        var order=new OrderTracker.Order();
        order.quantity=800;order.price=1200;order.item="Enchanted Coal";order.buy=true;
        order.updated=order.started=NOW-3600000;
        ui.orders.orders().add(order);
        alerts.send(SYNC,null,"Открой Manage Orders для сверки",NOW-86400000);
        alerts.send(DROP,order,"Enchanted Coal  ·  −17%",NOW-3600000);
        alerts.send(READY,null,"Ночной портфель  ·  4 из 4",NOW-600000);
        alerts.send(FILLED,order,"Enchanted Coal  ·  800 / 800",NOW-300000);
        alerts.send(OUTBID,order,"Enchanted Coal  ·  1 200 → 1 215",NOW-60000);
        alerts.read(alerts.notices.get(3));
        preview(args,"alerts");assert ui.maximum==1;
        click(1390,691);assert ui.offset==1;
        click(800,308);draw();assert ui.offset==0&&ui.maximum==0;
        click(510,381);assert alerts.notices.getFirst().read;
        click(614,308);click(510,381);assert alerts.notices.get(1).read;
        click(1300,247);assert alerts.notices.stream().allMatch(n->n.read);
        click(400,307);click(810,42);assert ui.auction;
        click(1274,42);assert ui.tab==Dashboard.ALERTS;
        click(1312,396);draw();
        assert ui.tab==Dashboard.ORDERS&&!ui.auction;
        assert ui.orderPanel.escape()&&ui.orderPanel.escape()&&!ui.orderPanel.escape();
        click(1274,42);click(1304,470);draw();
        assert ui.tab==Dashboard.ORDERS&&ui.orderPanel.escape()&&!ui.orderPanel.escape();
    }
    private void settings(String[] args)throws Exception{
        click(1274,42);click(446,693);assert ui.tab==Dashboard.SMART;
        preview(args,"smart");
        var o=alerts.options;
        click(660,428);assert !o.off.contains(PARTIAL);
        click(757,344);assert !o.sound.contains(FILLED);
        click(576,550);assert ui.offset==5;
        click(660,344);assert o.off.contains(LOSS);
        click(445,680);assert o.count==1&&alerts.visible.size()==1;
        click(820,680);assert o.left;
        click(1061,245);assert o.quiet&&alerts.visible.isEmpty();
        click(834,245);assert !o.enabled;
        click(1391,245);assert !o.smart;
        click(766,615);assert o.windows==0;
        click(1255,615);assert o.windows==2;
        click(1074,344);assert o.priceTenths==1;
        click(1311,386);assert o.delay==60;
        click(1311,428);assert o.loss==100;
        click(1074,470);assert o.repeat==1;
        click(1074,554);assert o.seconds==2;
        click(1074,512);assert o.volume==0;
        ui.alertPanel.drag(1440);assert o.volume==100;
        ui.alertPanel.release();ui.alertPanel.drag(1080);assert o.volume==100;
        click(1270,680);assert ui.tab==Dashboard.ALERTS;
        ui.orders.reload();
        assert ui.orders.error.isEmpty();
        assert alerts.options.volume==100&&alerts.options.windows==2;
        assert alerts.options.off.contains(LOSS)&&!alerts.options.sound.contains(FILLED);
        assert alerts.notices.size()==5&&alerts.notices.stream().allMatch(n->n.read);
    }
    public static void main(String[] args)throws Exception{
        var dir=Files.createTempDirectory("investtracker-alerts-");
        var t=new AlertPanelTest();
        try{
            t.ui.orders.initialize(dir);
            assert t.ui.orders.store!=null;
            t.inbox(args);t.settings(args);
        }finally{
            t.ui.orders.close();t.market.close();
            Files.deleteIfExists(dir.resolve("investtracker.db"));
            Files.delete(dir);
        }
        System.out.println("AlertPanelTest OK (inbox, navigation, controls, profile persistence)");
    }
}
