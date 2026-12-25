package investtracker;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.zip.GZIPOutputStream;

public final class AuctionsTest {
    private static final long END = System.currentTimeMillis() + 3_600_000L;

    public static void main(String[] args) throws Exception {
        JsonObject a = lot("A", "one", 1000), b = lot("B", "two", 1501), c = lot("C", "three", 1700);
        JsonObject sample = market(c, a, b, a.deepCopy());
        var deals = Auctions.analyze(sample, 1000, .03);
        check(deals.size() == 1, "deduplicate listings and include comparables beyond budget");
        var d = deals.getFirst();
        check(d.samples() == 3 && d.price() == 1000 && d.comparable() == 1501, "three sellers");
        check(d.name().equals("Ring") && d.tier().equals("RARE") && d.uuid().equals("A")
                && d.end() == END && d.itemId().equals("RING"), "preserve identity and item ID");
        check(Math.abs(d.profit() - 455) < .001 && Math.abs(d.roi() - 45.5) < .001, "undercut, tax, ROI");
        check(Auctions.analyze(sample, 999, .03).isEmpty(), "budget");
        check(Auctions.analyze(sample, 2000, .5).isEmpty(), "negative after fee");
        check(Auctions.analyze(sample, 2000, Double.NaN).isEmpty(), "invalid fee");
        check(Auctions.analyze(null, 1000, 0).isEmpty(), "empty root");
        check(Auctions.analyze(market(a, b), 1000, 0).isEmpty(), "too few comparables");
        check(Auctions.analyze(market(a, b, c, lot("D", "one", 1001)), 1000, .03).isEmpty(),
                "next cheapest even if from the original seller");

        for (String field : List.of("tier", "category", "item_lore", "item_name")) {
            JsonObject different = b.deepCopy();
            different.addProperty(field, "Other");
            reject(a, different, c, field);
        }
        for (String bytes : List.of("invalid", item("B", "RING", 2, false), item("B", "RING", 1, true),
                item("B", "UNRELATED", 1, false), item("B", "PET", 1, false))) {
            JsonObject different = b.deepCopy();
            different.addProperty("item_bytes", bytes);
            reject(a, different, c, "invalid or different NBT");
        }
        JsonObject wrapped = b.deepCopy();
        JsonObject data = new JsonObject();
        data.add("data", b.get("item_bytes"));
        wrapped.add("item_bytes", data);
        check(Auctions.analyze(market(a, wrapped, c), 1000, .03).size() == 1, "wrapped item bytes");
        for (String field : List.of("bin", "claimed", "end", "start", "highest_bid_amount", "bids",
                "auctioneer", "uuid", "starting_bid")) {
            JsonObject bad = b.deepCopy();
            switch (field) {
                case "bin" -> bad.addProperty(field, false);
                case "claimed" -> bad.addProperty(field, true);
                case "start" -> bad.addProperty(field, END);
                case "highest_bid_amount" -> bad.addProperty(field, 1);
                case "bids" -> bad.getAsJsonArray(field).add(new JsonObject());
                case "auctioneer" -> bad.addProperty(field, "one");
                case "uuid" -> bad.addProperty(field, "A");
                default -> bad.addProperty(field, 0);
            }
            reject(a, bad, c, field);
        }
        System.out.println("AuctionsTest OK");
        if (args.length == 1 && args[0].equals("--stdin")) {
            var page = JsonParser.parseReader(new InputStreamReader(System.in, StandardCharsets.UTF_8)).getAsJsonObject();
            var live = Auctions.analyze(page, Long.MAX_VALUE, .03);
            System.out.println("Active sample candidates: " + live.size());
            live.stream().limit(3).forEach(System.out::println);
        }
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    private static void reject(JsonObject a, JsonObject b, JsonObject c, String message) {
        check(Auctions.analyze(market(a, b, c), Long.MAX_VALUE, .03).isEmpty(), message);
    }

    private static JsonObject market(JsonObject... lots) {
        JsonObject result = new JsonObject();
        result.addProperty("success", true);
        JsonArray entries = new JsonArray();
        for (JsonObject lot : lots) entries.add(lot);
        result.add("auctions", entries);
        return result;
    }

    private static JsonObject lot(String uuid, String seller, long price) throws IOException {
        JsonObject lot = new JsonObject();
        lot.addProperty("uuid", uuid);
        lot.addProperty("auctioneer", seller);
        lot.addProperty("starting_bid", price);
        lot.addProperty("end", END);
        lot.addProperty("bin", true);
        lot.addProperty("claimed", false);
        lot.addProperty("highest_bid_amount", 0);
        lot.add("bids", new JsonArray());
        lot.addProperty("tier", "RARE");
        lot.addProperty("category", "accessories");
        lot.addProperty("item_name", "Ring");
        lot.addProperty("item_lore", "RARE ACCESSORY");
        lot.addProperty("item_bytes", item(uuid, "RING", 1, false));
        return lot;
    }

    private static String item(String uuid, String id, int count, boolean extra) throws IOException {
        var buffer = new ByteArrayOutputStream();
        try (var out = new DataOutputStream(new GZIPOutputStream(buffer))) {
            out.writeByte(10); out.writeUTF("");
            out.writeByte(9); out.writeUTF("i"); out.writeByte(10); out.writeInt(1);
            out.writeByte(1); out.writeUTF("Count"); out.writeByte(count);
            out.writeByte(10); out.writeUTF("tag");
            out.writeByte(10); out.writeUTF("display");
            out.writeByte(8); out.writeUTF("Name"); out.writeUTF("Ring"); out.writeByte(0);
            out.writeByte(10); out.writeUTF("ExtraAttributes");
            out.writeByte(8); out.writeUTF("uuid"); out.writeUTF(uuid);
            out.writeByte(8); out.writeUTF("id"); out.writeUTF(id);
            if (extra) {
                out.writeByte(3); out.writeUTF("rarity_upgrades"); out.writeInt(1);
            }
            out.writeByte(0); out.writeByte(0);
            out.writeByte(2); out.writeUTF("Damage"); out.writeShort(0);
            out.writeByte(0); out.writeByte(0);
        }
        return Base64.getEncoder().encodeToString(buffer.toByteArray());
    }
}
