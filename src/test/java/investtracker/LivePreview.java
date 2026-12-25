package investtracker;

import java.nio.file.*;
import java.awt.image.BufferedImage;
import javax.imageio.ImageIO;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.time.Instant;

/** Optional developer preview. Uses the actual panel renderer, no game login. */
public final class LivePreview {
    private static final BufferedImage image=new BufferedImage(Dashboard.W,Dashboard.H,BufferedImage.TYPE_INT_ARGB);
    private static Path out;
    private static void render(Dashboard d,String name) throws IOException{
        d.render(image,null,-1,-1,System.currentTimeMillis());
        ImageIO.write(image,"png",out.resolve(name+".png").toFile());
    }
    public static void main(String[] args) throws Exception{
        out=Files.createDirectories(Path.of(args[0]));
        Settings s=new Settings(null);
        Market m=new Market();
        Session t=new Session();
        long now=System.currentTimeMillis();
        // Controlled partial fill lets us see timer, remaining quantity, and cost.
        t.record(false,true,"Enchanted Coal",1000,1100000,now-4500000);
        t.record(false,false,"Enchanted Coal",600,723000,now-120000);
        Dashboard d=new Dashboard(s,t,m,()->{});
        try {
            if(args.length>1){
                for(boolean ah:new boolean[]{false,true}){
                    Path file=Path.of(args[1],ah?"auctions.json":"bazaar.json");
                    var o=JsonParser.parseString(Files.readString(file)).getAsJsonObject();
                    m.feed(ah).page=Market.analyze(o,ah,m.options(s));
                }
            }else{
                m.tick(false,s,now);m.tick(true,s,now);
                for(int i=0;i<650 && (m.bz.busy||m.ah.busy);i++)Thread.sleep(100);
            }
            for(var f:new Market.Feed[]{m.bz,m.ah}){
                if(f.page==null)throw new IOException(f.error);
                System.out.println(Instant.ofEpochMilli(f.page.updated())+" sample "+f.page.size()+" matches "+
                        (f.page.flips().size()+f.page.deals().size())+" quad="+m.quad+" mayorKnown="+m.mayorKnown);
            }
            render(d,"Bazaar");
            d.click(640,425);render(d,"Details");
            d.escape();
            for(int i=0;i<Dashboard.SIDE.length;i++){d.go(i);render(d,"Tab-"+i);}
            d.switchMarket(true);render(d,"Auction");
            d.click(530,425);render(d,"Auction-details");
            BufferedImage hud=new BufferedImage(Hud.WIDTH,Hud.HEIGHT,BufferedImage.TYPE_INT_ARGB);
            Hud.render(hud,null,t.snapshot(false,System.currentTimeMillis()),false,1);
            ImageIO.write(hud,"png",out.resolve("HUD.png").toFile());
        }finally{m.close();}
    }
}
