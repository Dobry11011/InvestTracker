package investtracker;

import com.google.gson.JsonParser;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.awt.image.BufferedImage;

/** Tests load the pinned client jar on the classpath, without launching a game. */
public final class ItemIconsTest {
    static ItemIcons preview(Market market){
        return new ItemIcons(market,(ns,path)->ItemIconsTest.class.getResourceAsStream("/assets/"+ns+"/"+path));
    }
    private static boolean same(BufferedImage a,BufferedImage b){
        if(a==null || b==null || a.getWidth()!=b.getWidth() || a.getHeight()!=b.getHeight())return false;
        for(int y=0;y<a.getHeight();y++)for(int x=0;x<a.getWidth();x++)
            if(a.getRGB(x,y)!=b.getRGB(x,y))return false;
        return true;
    }
    public static void main(String[] args){
        var market=new Market();
        var icons=preview(market);
        for(String id:new String[]{"ENCHANTED_GOLD","Enchanted Iron Ingot","ENCHANTED_DIAMOND_BLOCK",
                "LOG_2:1","SAND:1","ENCHANTED_CACTUS","RAW_FISH:2","ENCHANTMENT_SMITE_5",
                "SHARD_AXOLOTL","ESSENCE_GOLD","FACTION_RABBIT_WALKER","BAZAAR_COOKIE"})
            assert icons.icon(id)!=null:id;
        assert same(icons.icon("INK_SACK:4"),icons.icon("Lapis Lazuli"));
        assert !same(icons.icon("INK_SACK:3"),icons.icon("INK_SACK:4"));
        assert same(icons.icon("ENCHANTED_IRON"),icons.icon("§fEnchanted Iron Ingot"));
        assert icons.icon("CUSTOM_ID")==null;
        market.itemIndex=ItemIcons.index(JsonParser.parseString("""
            {"items":[{"id":"CUSTOM_ID","name":"Super Tool","material":"INK_SACK","durability":4},
                {"id":"MODEL_ID","item_model":"hypixel_skyblock:item/special","material":"PAPER"},
                {"id":"TEST_IGNORED","item_model":"hypixel_skyblock:../../unsafe"}]}
            """).getAsJsonObject());
        assert same(icons.icon("CUSTOM_ID"),icons.icon("Lapis Lazuli"));
        assert same(icons.icon("§aSuper Tool"),icons.icon("Lapis Lazuli"));
        var pack=new ItemIcons(market,(ns,path)->{
            assert !path.contains("..");
            if(!ns.equals("hypixel_skyblock"))return null;
            var json=switch(path){
                case "items/item/special.json" -> """
                    {"model":{"type":"minecraft:model","model":"hypixel_skyblock:item/other"}}""";
                case "models/item/other.json" -> """
                    {"textures":{"layer0":"hypixel_skyblock:item/sprite"}}""";
                default -> "";
            };
            if(path.equals("textures/item/sprite.png"))
                return ItemIconsTest.class.getResourceAsStream("/assets/minecraft/textures/item/diamond.png");
            return json.isEmpty()?null:new ByteArrayInputStream(json.getBytes(StandardCharsets.UTF_8));
        });
        assert same(pack.icon("MODEL_ID"),icons.icon("diamond"));
        assert pack.icon("TEST_IGNORED")==null;
        assert pack.icon("MODEL_ID")==pack.icon("MODEL_ID");
        market.close();
        System.out.println("ItemIconsTest OK");
    }
}
