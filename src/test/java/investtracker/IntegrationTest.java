package investtracker;

import com.google.gson.JsonParser;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.loader.api.Version;
import net.fabricmc.loader.impl.metadata.*;
import java.awt.image.BufferedImage;
import java.nio.file.*;
import java.util.*;

public final class IntegrationTest {
    private static void check(boolean ok,String what){if(!ok)throw new AssertionError(what);}
    public static void main(String[] args)throws Exception{
        Path work=Files.createTempDirectory("it-fabric-test");
        try{
            try(var stream=IntegrationTest.class.getResourceAsStream("/fabric.mod.json")){
                var mod=ModMetadataParser.parseMetadata(stream,"InvestTracker",List.of(),
                        new VersionOverrides(),new DependencyOverrides(work),false);
                check(mod.getId().equals("investtracker"),"metadata");
                var versions=Map.of("minecraft","26.3","java","25","fabric-api","0.170.0+26.3","fabricloader","0.20.1");
                for(var dep:mod.getDependencies())
                    check(dep.matches(Version.parse(versions.get(dep.getModId()))),dep.getModId());
                var type=Class.forName(mod.getEntrypoints("client").getFirst().getValue(),false,IntegrationTest.class.getClassLoader());
                check(ClientModInitializer.class.isAssignableFrom(type),"entrypoint");
                Class.forName("investtracker.InvestTracker$Panel",false,IntegrationTest.class.getClassLoader());
            }
            panel(work.resolve("settings"));
        }finally{
            Files.deleteIfExists(work.resolve("settings"));Files.deleteIfExists(work);
        }
        System.out.println("IntegrationTest OK (Fabric metadata, panel, settings, HUD)");
    }
    private static void panel(Path path){
        var s=new Settings(path);
        Session t=new Session();
        var m=new Market();
        long now=System.currentTimeMillis();
        var d=new Dashboard(s,t,m,()->{});
        var frame=new BufferedImage(Dashboard.W,Dashboard.H,BufferedImage.TYPE_INT_ARGB);
        Runnable draw=()->d.render(frame,null,0,0,now);
        check(Market.quadrupled(JsonParser.parseString("{\"perks\":[{\"name\":\"QUAD TAXES!!!\"}]}").getAsJsonObject()),"Derpy");
        check(s.tax(true)==.05,"Default tax");
        d.go(6);draw.run();d.click(960,385);draw.run();
        check(s.level==1,"Flipper");
        d.click(700,310);d.type("4");d.type("2");d.confirm();draw.run();
        check(new Settings(path).budget==42,"Budget persistence");
        d.go(1);draw.run();d.click(490,319);d.type("0");d.confirm();
        check(s.quantity==1000,"Invalid quantity");
        d.escape();draw.run();d.click(490,319);d.type("5");d.confirm();
        check(s.quantity==5,"New lot");
        m.bz.page=new Market.Page(now,1,1,List.of(new Bazaar.Flip("COAL","Coal",1,2,5,4,80,1,1,5,"Высокая",5,2,10,10)),
                List.of(),m.options(s));
        draw.run();d.click(720,426);draw.run();d.click(1000,250);
        check(new Settings(path).favorites.contains("bz.COAL"),"Open row and save favorite");
        d.escape();draw.run();d.click(810,250);d.type("c");d.type("о");d.backspace();
        check(d.query.equals("c"),"search input");
        d.escape();draw.run();d.click(790,33);check(d.auction,"AH");
        t.record(false,true,"Coal",50,123,now-1000);
        for(boolean auction:new boolean[]{true,false}){
            d.switchMarket(auction);
            for(int i=0;i<Dashboard.SIDE.length;i++){d.go(i);draw.run();}
        }
        check(t.holdings(false).size()==1,"inventory");
        d.click(99,692);draw.run();d.click(600,475);
        check(t.holdings(false).isEmpty(),"Reset");
        check(Hud.menu("Bazaar ➜ Farming")==1 && Hud.menu("§8Manage Auctions")==2 && Hud.menu("Chest")==0,"HUD visibility");
        var hud=new BufferedImage(Hud.WIDTH,Hud.HEIGHT,BufferedImage.TYPE_INT_ARGB);
        Hud.render(hud,null,t.snapshot(false,now),false,0);
        int alpha=hud.getRGB(8,80)>>>24;
        check(alpha>110&&alpha<200,"overlay alpha");
        m.close();
    }
}
