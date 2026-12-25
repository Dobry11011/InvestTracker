package investtracker;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.fabricmc.fabric.api.resource.v1.ResourceLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.resources.ResourceManagerReloadListener;

import javax.imageio.ImageIO;
import javax.imageio.stream.MemoryCacheImageInputStream;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** Resolve SkyBlock IDs to sprites in active packs. No downloads of player skins or textures. */
final class ItemIcons {
    record Entry(String model,String material,String category) {}
    interface Resources { InputStream open(String namespace,String path) throws IOException; }
    private final Resources resources;
    private final Market market;
    private Map<String,Entry> index=Map.of();
    private final Map<String,Optional<BufferedImage>> cache=new LinkedHashMap<>(128,.75f,true);

    ItemIcons(Market market){
        this(market,(ns,path)->{
            var r=Minecraft.getInstance().getResourceManager().getResource(Identifier.fromNamespaceAndPath(ns,path));
            return r.isPresent()?r.get().open():null;
        });
        ResourceLoader.get(PackType.CLIENT_RESOURCES).registerReloadListener(
                Identifier.fromNamespaceAndPath("investtracker","icons"),
                (ResourceManagerReloadListener)manager->cache.clear());
    }
    ItemIcons(Market market,Resources resources){this.resources=resources;this.market=market;}

    private static String field(JsonObject o,String key){
        return o.has(key) && o.get(key).isJsonPrimitive()?o.get(key).getAsString():"";
    }
    private static String key(String text){
        return text.replaceAll("§.","").strip().toLowerCase(Locale.ROOT).replace(' ','_');
    }
    static Map<String,Entry> index(JsonObject catalogue){
        Map<String,Entry> entries=new HashMap<>();
        for(var row:catalogue.getAsJsonArray("items")){
            if(!row.isJsonObject())continue;
            JsonObject item=row.getAsJsonObject();
            String id=key(field(item,"id")), name=key(field(item,"name"));
            if(id.isEmpty())continue;
            String material=key(field(item,"material")), damage=field(item,"durability");
            if(!damage.isEmpty()&&!damage.equals("0"))material+=":"+damage;
            Entry entry=new Entry(field(item,"item_model"),alias(material),field(item,"category"));
            entries.put(id,entry);
            if(!name.isEmpty())entries.putIfAbsent(name,entry);
        }
        return Map.copyOf(entries);
    }
    BufferedImage icon(String item){
        if(index!=market.itemIndex){index=market.itemIndex;cache.clear();}
        String id=key(item);
        var image=cache.computeIfAbsent(id,this::load);
        if(cache.size()>384)cache.remove(cache.keySet().iterator().next());
        return image.orElse(null); // Paint draws a distinct pixel marker for unknown items.
    }
    private Optional<BufferedImage> load(String id){
        var entry=index.get(id);
        BufferedImage image=null;
        if(entry!=null && !entry.model().isEmpty())image=model(entry.model());
        String local=alias(id.equals("enchanted_book")?id:id.replaceFirst("^enchanted_",""));
        if(image==null && (local.equals("chest")||id.endsWith("_enchanted_chest")))image=chest();
        if(image==null)image=vanilla(local);
        if(image==null && entry!=null && !entry.material().equals(local)
                && !(entry.material().equals("paper")&&!entry.model().isEmpty())){
            image=vanilla(entry.material());
        }
        if(image==null)image=vanilla(category(id,entry));
        return Optional.ofNullable(image);
    }
    // A chest is a block entity. Its lid, base and latch are separate regions on one skin.
    private BufferedImage chest(){
        BufferedImage sheet=png("minecraft:entity/chest/normal");
        if(sheet==null||sheet.getWidth()!=64)return null;
        BufferedImage front=new BufferedImage(16,16,BufferedImage.TYPE_INT_ARGB);
        var g=front.createGraphics();
        try{
            g.drawImage(sheet,1,1,15,6,42,19,56,14,null);
            g.drawImage(sheet,1,6,15,16,42,43,56,33,null);
            g.drawImage(sheet,7,4,9,8,1,5,3,1,null);
        }finally{g.dispose();}
        return front;
    }
    private BufferedImage vanilla(String id){
        if(id.isEmpty()||!id.matches("[a-z0-9_]{1,100}"))return null;
        BufferedImage image=png("minecraft:item/"+id);
        if(image==null)image=png("minecraft:block/"+id);
        if(image==null)image=png("minecraft:block/"+id+"_side");
        return image;
    }

    // Hypixel's item_model points to an item definition, which in turn references
    // a model and its texture. None of the three paths need share the same name.
    private BufferedImage model(String id){
        JsonObject definition=json(id,"items");
        if(definition!=null && definition.has("model") && definition.get("model").isJsonObject()){
            String model=field(definition.getAsJsonObject("model"),"model");
            JsonObject data=json(model,"models");
            if(data!=null && data.has("textures") && data.get("textures").isJsonObject()){
                JsonObject textures=data.getAsJsonObject("textures");
                for(String key:List.of("layer0","all","side","particle","top")){
                    BufferedImage image=png(field(textures,key));
                    if(image!=null)return image;
                }
            }
        }
        return id.startsWith("minecraft:")?vanilla(id.substring(10)):png(id);
    }
    private InputStream open(String key,String dir,String ext) throws IOException {
        if(key.isEmpty()||key.length()>240||!key.matches("(?:[a-z0-9_-]+:)?[a-z0-9_-]+(?:/[a-z0-9_-]+)*"))return null;
        int split=key.indexOf(':');
        String ns=split<0?"minecraft":key.substring(0,split);
        return resources.open(ns,dir+"/"+key.substring(split+1)+ext);
    }
    private JsonObject json(String id,String dir){
        try(var in=open(id,dir,".json")){
            if(in!=null)return JsonParser.parseReader(new InputStreamReader(in,StandardCharsets.UTF_8)).getAsJsonObject();
        }catch(IOException|RuntimeException ignored){}
        return null;
    }
    private BufferedImage png(String id){
        try(var in=open(id,"textures",".png")){
            if(in==null)return null;
            try(var source=new MemoryCacheImageInputStream(in)){
                var reader=ImageIO.getImageReadersByFormatName("PNG").next();
                try{
                    reader.setInput(source);
                    int w=reader.getWidth(0),h=reader.getHeight(0);
                    if(w>1024||h<w||h>16384)return null;
                    var param=reader.getDefaultReadParam();
                    param.setSourceRegion(new java.awt.Rectangle(0,0,w,w));
                    int step=Math.max(1,(w+63)/64);
                    param.setSourceSubsampling(step,step,0,0);
                    BufferedImage image=reader.read(0,param);
                    for(int y=0;y<image.getHeight();y++)for(int x=0;x<image.getWidth();x++)
                        if((image.getRGB(x,y)>>>24)>0)return image;
                }finally{reader.dispose();}
            }
        }catch(IOException|RuntimeException ignored){}
        return null;
    }

    // Legacy Bukkit material names and damage variants still present in the API.
    private static String alias(String id){
        return switch(id){
            case "iron","gold","copper" -> id+"_ingot";
            case "redstone_dust" -> "redstone";
            case "ink_sack" -> "ink_sac";
            case "ink_sack:1" -> "red_dye";
            case "ink_sack:2" -> "green_dye";
            case "ink_sack:3" -> "cocoa_beans";
            case "ink_sack:4" -> "lapis_lazuli";
            case "ink_sack:5" -> "purple_dye";
            case "ink_sack:6" -> "cyan_dye";
            case "ink_sack:7" -> "light_gray_dye";
            case "ink_sack:8" -> "gray_dye";
            case "ink_sack:9" -> "pink_dye";
            case "ink_sack:10" -> "lime_dye";
            case "ink_sack:11" -> "yellow_dye";
            case "ink_sack:12" -> "light_blue_dye";
            case "ink_sack:13" -> "magenta_dye";
            case "ink_sack:14" -> "orange_dye";
            case "ink_sack:15" -> "bone_meal";
            case "raw_fish" -> "cod";
            case "raw_fish:1","raw_salmon" -> "salmon";
            case "raw_fish:2","clownfish" -> "tropical_fish";
            case "raw_fish:3" -> "pufferfish";
            case "cooked_fish" -> "cooked_cod";
            case "cooked_fish:1" -> "cooked_salmon";
            case "sulphur" -> "gunpowder";
            case "carrot_item" -> "carrot";
            case "potato_item" -> "potato";
            case "bazaar_cookie","booster_cookie" -> "cookie";
            case "log","oak_wood" -> "oak_log";
            case "log:1","spruce_wood" -> "spruce_log";
            case "log:2","birch_wood" -> "birch_log";
            case "log:3","jungle_wood" -> "jungle_log";
            case "log_2","acacia_wood" -> "acacia_log";
            case "log_2:1","dark_oak_wood" -> "dark_oak_log";
            case "sand:1" -> "red_sand";
            case "exp_bottle" -> "experience_bottle";
            case "nether_stalk" -> "nether_wart";
            case "water_lily" -> "lily_pad";
            case "pork" -> "porkchop";
            case "grilled_pork" -> "cooked_porkchop";
            case "raw_chicken" -> "chicken";
            case "raw_beef" -> "beef";
            case "ender_stone" -> "end_stone";
            case "eye_of_ender" -> "ender_eye";
            case "snow_ball" -> "snowball";
            case "snow_block" -> "snow";
            case "melon" -> "melon_slice";
            case "melon_block" -> "melon";
            case "mycel" -> "mycelium";
            case "seeds" -> "wheat_seeds";
            case "wool" -> "white_wool";
            case "firework" -> "firework_rocket";
            case "yellow_flower" -> "dandelion";
            case "red_rose" -> "poppy";
            case "red_rose:1" -> "blue_orchid";
            case "double_plant","sunflower" -> "sunflower_front";
            case "double_plant:3" -> "large_fern_top";
            case "double_plant:4" -> "rose_bush_top";
            case "speckled_melon" -> "glistering_melon_slice";
            case "web" -> "cobweb";
            case "nether_brick_item" -> "nether_brick";
            case "huge_mushroom_1" -> "brown_mushroom_block";
            case "huge_mushroom_2" -> "red_mushroom_block";
            default -> id;
        };
    }
    // Representative sprites for categories without a visible custom pack.
    private static String category(String id,Entry entry){
        if(id.startsWith("enchantment_"))return "enchanted_book";
        if(id.startsWith("shard_"))return "amethyst_shard";
        if(id.startsWith("faction_rabbit_"))return "rabbit_foot";
        if(id.startsWith("essence_"))return "experience_bottle";
        if(entry!=null){
            switch(entry.category()){
                case "REFORGE_STONE": return "prismarine_crystals";
                case "BAIT": return "tropical_fish";
                case "ABILITY_SCROLL": return "paper";
                case "MUTATION": return "glow_berries";
                case "GARDEN_CHIP": return "comparator";
                case "BOOSTER": return "experience_bottle";
                case "PET_ITEM": return "name_tag";
                case "ARROW_POISON": return "tipped_arrow_base";
            }
        }
        if(id.endsWith("_gem")||id.endsWith("_gemstone")||id.equals("gemstone_mixture"))return "emerald";
        if(id.endsWith("mithril")||id.equals("mithril_plate"))return "prismarine_shard";
        if(id.endsWith("titanium")||id.endsWith("_tungsten"))return "iron_ingot";
        if(id.endsWith("umber"))return "raw_copper";
        if(id.equals("refined_diamond"))return "diamond";
        if(id.endsWith("_handle"))return "stick";
        if(id.endsWith("_skin")||id.endsWith("_cloth"))return "leather";
        if(id.endsWith("_membrane"))return "phantom_membrane";
        if(id.endsWith("_tooth")||id.endsWith("_fang"))return "ghast_tear";
        if(id.endsWith("_pearl"))return "ender_pearl";
        if(id.endsWith("_egg"))return "egg";
        if(id.endsWith("_shuriken"))return "nether_star";
        if(id.endsWith("_ticket")||id.endsWith("_draft"))return "paper";
        if(id.endsWith("_silk")||id.endsWith("_string"))return "string";
        if(id.endsWith("_candle"))return "candle";
        if(id.endsWith("_coal"))return "coal";
        if(id.endsWith("_core"))return "magma_cream";
        if(id.endsWith("_bone"))return "bone";
        if(id.endsWith("_wing"))return "elytra";
        if(id.endsWith("_pot_of_honeycomb"))return "honeycomb";
        if(id.endsWith("_mushroom"))return "red_mushroom";
        if(id.endsWith("_ice_hunk")||id.equals("ice_hunk"))return "ice";
        if(id.endsWith("_pufferfish"))return "pufferfish";
        if(id.endsWith("_fish")||id.endsWith("_fin"))return "tropical_fish";
        if(id.endsWith("_plate"))return "gold_ingot";
        if(id.endsWith("_powder"))return "blaze_powder";
        if(id.endsWith("_guide"))return "book";
        if(id.endsWith("_fragment")||id.endsWith("_shard")||id.contains("_fragment_"))return "amethyst_shard";
        if(id.startsWith("generator_upgrade_stone_"))return "netherite_upgrade_smithing_template";
        if(id.startsWith("goblin_egg_"))return "egg";
        if(id.startsWith("magma_fish_"))return "tropical_fish";
        if(id.endsWith("_key"))return "trial_key";
        if(id.endsWith("_engine")||id.endsWith("_motor"))return "comparator";
        if(id.endsWith("_gabagool"))return "blaze_powder";
        if(id.endsWith("_jewel")||id.endsWith("_crystal"))return "prismarine_crystals";
        if(id.endsWith("_ender_pearl"))return "ender_pearl";
        if(id.endsWith("_feather"))return "feather";
        if(id.endsWith("_coins")||id.endsWith("_coin"))return "gold_nugget";
        if(id.endsWith("_gift")||id.startsWith("jerry_box_"))return "bundle";
        if(id.endsWith("_heart")||id.endsWith("_orb"))return "heart_of_the_sea";
        if(id.endsWith("_flask")||id.endsWith("_juice"))return "glass_bottle";
        if(id.endsWith("_scute")||id.endsWith("_scale"))return "armadillo_scute";
        if(id.endsWith("_bucket"))return "bucket";
        if(id.endsWith("_star"))return "nether_star";
        if(id.endsWith("_bait"))return "tropical_fish";
        if(id.endsWith("_bottle"))return "experience_bottle";
        if(id.endsWith("_book"))return "enchanted_book";
        if(id.endsWith("_scroll"))return "paper";
        if(id.endsWith("_sword"))return "iron_sword";
        if(id.endsWith("_ingot"))return "iron_ingot";
        if(id.endsWith("_log"))return "oak_log";
        if(id.endsWith("_boots"))return "diamond_boots";
        if(id.endsWith("_helmet"))return "diamond_helmet";
        if(id.endsWith("_leggings"))return "diamond_leggings";
        if(id.endsWith("_chestplate"))return "diamond_chestplate";
        return "";
    }
}
