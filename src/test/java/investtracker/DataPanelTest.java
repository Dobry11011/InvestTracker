package investtracker;

import java.awt.image.BufferedImage;
import java.nio.file.*;
import java.util.Comparator;
import javax.imageio.ImageIO;
import investtracker.OrderStore.Row;

/** Exercise the same confirmation buttons and SQLite files as the in-game screen. */
public final class DataPanelTest {
    private final Market market=new Market();
    private final Dashboard ui=new Dashboard(new Settings(null),new Session(),market,()->{});
    private final BufferedImage image=new BufferedImage(Dashboard.W,Dashboard.H,BufferedImage.TYPE_INT_ARGB);
    private final long now=System.currentTimeMillis();
    private void draw(){ui.render(image,null,-1,-1,now);}
    private void click(int x,int y){draw();ui.click(x,y);}
    private void save(int x,int y)throws Exception{
        ui.notice="";
        click(x,y);
        long deadline=System.nanoTime()+10_000_000_000L;
        while(ui.notice.isEmpty()&&System.nanoTime()<deadline){Thread.sleep(20);draw();}
        assert ui.notice.startsWith("Сохранено"):ui.notice;
    }

    private void test(Path dir,String[] args)throws Exception{
        ui.go(11);draw(); // No SQLite yet
        var tracker=ui.orders;
        tracker.initialize(dir);
        tracker.connect("test-account");
        click(1260,320);
        assert ui.editing();
        ui.type("Apple");ui.confirm();click(606,546);
        String profile=tracker.profile,other="test-account:lemon";
        assert profile.equals("test-account:apple"):profile;
        var db=tracker.store;
        db.put(new Row(profile,"transactions","last-trade",now,"{}"));
        db.put(new Row(profile,"transactions","old-trade",now-9*86400000L,"{}"));
        db.put(new Row(profile,"sessions","another-type",now,"{}"));
        db.put(new Row(other,"transactions","another-account",now,"{}"));
        click(560,620);click(320,447); // Transactions
        click(812,625);click(730,355); // Seven days
        save(1280,628);save(1070,628);
        try(var stream=Files.list(dir.resolve("exports"))){
            var files=stream.toList();
            assert files.size()==2;
            for(var file:files){
                String data=Files.readString(file);
                assert data.contains("last-trade")&&!data.contains("old-trade")
                        &&!data.contains("another-type")&&!data.contains("another-account"):data;
            }
        }
        save(1000,550);
        assert db.latestBackup()!=null;
        if(args.length>0)ImageIO.write(image,"png",Path.of(args[0],"data.png").toFile());
        db.put(new Row(profile,"transactions","after-backup",now,"{}"));
        click(1250,550);click(420,540); // Cancel restoration
        assert db.count(profile,"transactions")==3;
        click(1250,550);click(622,542);
        assert db.count(profile,"transactions")==2;
        click(466,685);ui.escape();draw();
        assert db.count(profile,"transactions")==2;
        click(466,685);
        tracker.manualProfile("lemon");click(622,542); // Reject stale confirmation
        assert db.count(other,"transactions")==1 && db.count(profile,"transactions")==2;
        tracker.manualProfile("apple");
        click(466,685);click(622,542);
        assert db.count(profile,"sessions")==0 && db.count(profile,"transactions")==0;
        assert db.count(other,"transactions")==1;
    }
    public static void main(String[] args)throws Exception{
        var test=new DataPanelTest();
        Path dir=Files.createTempDirectory("InvestTracker-ui-");
        try{test.test(dir,args);}
        finally{
            test.ui.orders.close();
            test.market.close();
            try(var files=Files.walk(dir)){
                for(var path:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(path);
            }
        }
        System.out.println("DataPanelTest OK (profiles, exports, restoration, confirmation)");
    }
}
