package investtracker;

import com.google.gson.*;
import java.net.URI;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.io.IOException;
import java.util.*;
import java.util.concurrent.*;

/** No credentials or player data. Shared public snapshots for the panel and order monitor. */
final class Market {
    record Options(int quantity,long budget,double tax,double ahFee){}
    record Page(long updated, int size, int pages, List<Bazaar.Flip> flips,
                List<Auctions.Deal> deals, Options options) {
        boolean old(long now){return updated==0 || now-updated>180_000;}
    }
    static final class Feed {
        volatile JsonObject raw; // Snapshots are immutable after publication.
        volatile Page page;
        volatile String error="";
        volatile boolean busy;
        private volatile long next;
    }
    final Feed bz=new Feed(), ah=new Feed();
    volatile boolean quad, mayorKnown;
    volatile Map<String,ItemIcons.Entry> itemIndex=Map.of();
    volatile Map<String,String> itemNames=Map.of();
    private long itemRetry;
    private long mayorNext;
    private final ExecutorService worker=Executors.newSingleThreadExecutor(
        Thread.ofPlatform().daemon().name("InvestTracker-API").factory());
    private HttpClient http;
    private volatile boolean loadingMayor;

    private JsonObject get(String path) throws Exception {
        if(http==null) http=HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(9))
                .version(HttpClient.Version.HTTP_1_1).build();
        var request=HttpRequest.newBuilder(URI.create("https://api.hypixel.net/v2/"+path))
            .timeout(Duration.ofSeconds(18)).header("User-Agent","InvestTracker/0.3.0-beta.1 (Fabric)").GET().build();
        var res=http.send(request,HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        if(res.statusCode()!=200)throw new IOException("HTTP "+res.statusCode());
        JsonObject o=JsonParser.parseString(res.body()).getAsJsonObject();
        if(!o.has("success") || !o.get("success").getAsBoolean())throw new IOException("API");
        return o;
    }

    static boolean quadrupled(JsonObject mayor){
        for(var p:mayor.getAsJsonArray("perks"))if(quadPerk(p.getAsJsonObject()))return true;
        if(mayor.has("minister") && mayor.get("minister").isJsonObject()){
            var minister=mayor.getAsJsonObject("minister");
            if(minister.has("perk") && minister.get("perk").isJsonObject())
                return quadPerk(minister.getAsJsonObject("perk"));
        }
        return false;
    }
    private static boolean quadPerk(JsonObject perk) {
        return perk.has("name") && perk.get("name").getAsString().toUpperCase(Locale.ROOT).contains("QUAD TAXES");
    }
    Options options(Settings s){return new Options(s.quantity,s.budget,s.tax(quad),s.ahFee/100d);}
    Feed feed(boolean auction){return auction?ah:bz;}

    // Called on client tick. Parameter changes can re-price a cached snapshot offline.
    void tick(boolean auction,Settings settings,long now) {
        Feed f=feed(auction);
        Options opt=options(settings);
        boolean request=now>=f.next;
        if(!f.busy && (request || f.page!=null && !f.page.options().equals(opt))) {
            f.busy=true;
            if(request) f.next=now+(auction?90_000:30_000);
            worker.execute(()->{
                try {
                    if(request){
                        try {
                            JsonObject o=get(auction?"skyblock/auctions?page=0":"skyblock/bazaar");
                            long stamp=o.get("lastUpdated").getAsLong();
                            if(stamp<=0 || stamp>System.currentTimeMillis()+90_000 ||
                                (f.page!=null && stamp<f.page.updated) ||
                                (auction ? !o.get("auctions").isJsonArray() : !o.get("products").isJsonObject()))
                                    throw new IOException("timestamp");
                            f.raw=o;
                            f.error="";
                        }catch(Exception e){
                            f.error=e.getMessage()!=null && e.getMessage().startsWith("HTTP ") ?
                                e.getMessage():"Нет свежего ответа";
                            f.next=System.currentTimeMillis()+120_000;
                        }
                    }
                    if(f.raw!=null) f.page=analyze(f.raw,auction,opt);
                }catch(RuntimeException invalid){
                    f.error="Формат данных изменился";
                    f.raw=null; f.page=null;
                }finally{f.busy=false;}
            });
        }
        if(settings.derpy==0 && !loadingMayor && now>=mayorNext){
            mayorNext=now+300_000;
            loadingMayor=true;
            worker.execute(()->{
                try {
                    quad=quadrupled(get("resources/skyblock/election").getAsJsonObject("mayor"));
                    mayorKnown=true;
                } catch(Exception e){mayorKnown=false;} finally{loadingMayor=false;}
            });
        }
        // One shared catalogue for Bazaar, auction NBT IDs and chat display names.
        // Never block a render on the network or issue a request per icon.
        if(itemIndex.isEmpty() && now>=itemRetry){
            itemRetry=now+600_000;
            worker.execute(()->{
                try {
                    JsonObject catalogue=get("resources/skyblock/items");
                    itemIndex=ItemIcons.index(catalogue);
                    var names=new HashMap<String,String>();
                    for(var row:catalogue.getAsJsonArray("items")){
                        var item=row.getAsJsonObject();
                        if(item.has("name")&&item.has("id"))
                            names.put(item.get("id").getAsString(),item.get("name").getAsString().replaceAll("§.",""));
                    }
                    itemNames=Map.copyOf(names);
                }
                catch(Exception ignored){ /* Local sprites still work offline. */ }
            });
        }
    }
    static Page analyze(JsonObject raw,boolean auction,Options opt){
        long stamp=raw.get("lastUpdated").getAsLong();
        if(auction) return new Page(stamp,raw.getAsJsonArray("auctions").size(),
            raw.get("totalPages").getAsInt(),List.of(),Auctions.analyze(raw,opt.budget,opt.ahFee),opt);
        return new Page(stamp,raw.getAsJsonObject("products").size(),1,
            Bazaar.analyze(raw,opt.quantity,opt.tax,opt.budget),List.of(),opt);
    }
    void close(){worker.shutdownNow();}
}
