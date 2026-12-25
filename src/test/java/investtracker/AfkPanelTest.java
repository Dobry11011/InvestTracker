package investtracker;

import java.awt.image.BufferedImage;
import java.nio.file.*;
import com.google.gson.*;
import javax.imageio.ImageIO;

/** Click the actual rendered controls. Optional arguments export previews from a cached snapshot. */
public final class AfkPanelTest {
    private final Market market=new Market();
    private final Settings s;
    private final Dashboard ui;
    private final AfkBook book;
    private final BufferedImage frame=new BufferedImage(Dashboard.W,Dashboard.H,BufferedImage.TYPE_INT_ARGB);
    private final ItemIcons icons=ItemIconsTest.preview(market);
    private final Path out;
    private long now;

    public static void main(String[] args)throws Exception{
        Path dir=Files.createTempDirectory("investtracker-test-");
        try{
            var test=new AfkPanelTest(dir,args);
            try{test.flow(dir);}finally{test.market.close();}
        }finally{
            Files.deleteIfExists(dir.resolve("investtracker-portfolios.json"));
            Files.deleteIfExists(dir);
        }
        System.out.println("AfkPanelTest OK (navigation, strategies, wallet, save/reload, pins, fills, pricing)");
    }

    private AfkPanelTest(Path dir,String[] args)throws Exception{
        s=new Settings(dir.resolve("test.properties"));book=s.afk;
        ui=new Dashboard(s,new Session(),market,()->{});
        out=args.length==0?null:Files.createDirectories(Path.of(args[0]));
        JsonObject raw;
        if(out==null){
            now=System.currentTimeMillis();
            raw=JsonParser.parseString("{\"products\":{}}").getAsJsonObject();
            raw.addProperty("lastUpdated",now);
            for(String id:new String[]{"COAL","ENCHANTED_IRON","ENCHANTED_GOLD","CARROT_ITEM","DIAMOND","WHEAT","LAPIS"}){
                raw.getAsJsonObject("products").add(id,JsonParser.parseString("""
                    {"buy_summary":[{"amount":200000,"orders":3,"pricePerUnit":1150}],
                     "sell_summary":[{"amount":200000,"orders":3,"pricePerUnit":1000}],
                     "quick_status":{"buyMovingWeek":80000000,"sellMovingWeek":80000000}}
                    """));
            }
        }else{
            raw=JsonParser.parseString(Files.readString(Path.of(args[1]))).getAsJsonObject();
            now=raw.get("lastUpdated").getAsLong()+10000;
            market.itemIndex=ItemIcons.index(JsonParser.parseString(Files.readString(Path.of(args[2]))).getAsJsonObject());
            market.quad=Market.quadrupled(JsonParser.parseString(Files.readString(Path.of(args[3]))).getAsJsonObject().getAsJsonObject("mayor"));
        }
        s.level=1;market.mayorKnown=true;
        market.bz.raw=raw;
        market.bz.page=Market.analyze(raw,false,market.options(s));
    }
    private void draw(){ui.render(frame,icons::icon,-1,-1,now);}
    private void click(int x,int y){draw();ui.click(x,y);}
    private void edit(int x,int y,String value){
        click(x,y);assert ui.editing();
        value.codePoints().forEach(i->ui.type(Character.toString(i)));
        ui.confirm();assert !ui.editing():ui.notice;
    }
    private void capture(String name)throws Exception{
        draw();
        if(out!=null)ImageIO.write(frame,"png",out.resolve(name+".png").toFile());
    }
    private void waitForPlan(AfkBook.Plan previous)throws Exception{
        for(int i=0;i<100 && (book.current==previous||book.current==null);i++){
            Thread.sleep(15);draw();
        }
        assert book.current!=null && book.current!=previous && book.view==1:ui.notice;
    }
    private void flow(Path dir)throws Exception{
        assert AfkBook.parsePurse("§6Purse: §e150,400,001.8 (+200)") == 150400001;
        assert AfkBook.parsePurse("Piggy: 0")==0;
        assert AfkBook.parsePurse("Bank: 5,000")==-1;
        assert AfkBook.parsePurse("Purse: 5M")==-1;
        click(116,230);assert ui.tab==Dashboard.AFK;
        click(1144,685);assert book.current==null;
        click(1233,468);edit(1190,527,"50000000");
        assert !book.config.wallet && book.budget()==45000000L;
        book.purse=12300000;
        click(960,463);assert book.budget()==11070000;
        book.purse=150400000;
        click(1110,578);ui.afk.drag(1070);ui.afk.release();assert book.config.reserve==10;
        click(1300,361);edit(1010,615,"3");edit(1331,616,"39");
        assert book.config.maxRisk==39 && book.config.minRoi==3;
        click(611,360);edit(428,467,"8");edit(630,467,"00");edit(1215,292,"Ночной");
        now+=181000;click(1144,685);assert book.current==null;
        now-=181000;ui.notice="";
        capture("AFK-1");
        click(1144,685);waitForPlan(null);
        var old=book.current;
        assert old.rows.size()==5 && old.cost()<=45000000;
        click(1411,437);assert old.rows.getFirst().locked;
        click(1304,295);waitForPlan(old);
        var first=book.current;
        assert first.id.equals(old.id) && first.rows.getFirst().pick.equals(old.rows.getFirst().pick);
        ui.notice="";capture("AFK-2");
        click(1102,688);assert book.saved.size()==1 && book.view==2;
        click(1211,297);assert book.current==null && book.free(1)==16;
        assert book.available()==50000000;
        book.purse=50000000;assert book.available()==50000000-(long)Math.ceil(first.cost());
        book.purse=150400000;
        for(String name:new String[]{"Дневной","Резервный"}){
            edit(1211,291,name);edit(1189,522,name.equals("Дневной")?"35000000":"20000000");
            click(name.equals("Дневной")?1080:440,354);
            click(1170,689);waitForPlan(null);click(1132,694);
            click(1403,492);click(name.equals("Дневной")?960:700,429);click(1322,303);
            if(name.equals("Дневной"))click(1190,294);
        }
        assert book.saved.size()==3;
        ui.notice="";capture("AFK-3");
        click(496,620);assert book.current==first;
        click(1140,233);click(409,692);
        for(int i=0;i<3;i++)click(1362,430+49*i);
        edit(850,577,"1");edit(1050,577,"1500,2");edit(835,626,"0");
        assert first.rows.get(3).paid==1500.2 && first.rows.get(4).filled==0;
        click(627,690);
        ui.notice="";capture("AFK-4");
        click(1257,695);capture("AFK-5");
        ui.escape();ui.escape();
        var path=dir.resolve("investtracker-portfolios.json");
        var loaded=new AfkBook(path);
        assert !loaded.readError && loaded.saved.size()==3 && loaded.current.id.equals(first.id);
        assert loaded.current.rows.get(3).paid==1500.2 && loaded.current.rows.getFirst().locked;
        assert loaded.current.rows.get(4).filled==0 && loaded.saved.get(1).rows.getFirst().filled==-1;
        click(888,233);click(1403,493);click(1290,578);click(592,533);
        assert new AfkBook(path).saved.size()==2;
        Files.writeString(path,"[null]");
        var corrupt=new AfkBook(path);
        assert corrupt.readError && !corrupt.save(first) && Files.readString(path).equals("[null]");
    }
}
