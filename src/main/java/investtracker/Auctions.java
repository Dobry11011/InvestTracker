package investtracker;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.GZIPInputStream;

/** Compares active BIN listings in the supplied sample. Neither sales nor global lowest BINs. */
public final class Auctions {
    private Auctions() {}

    /** Prices in coins. ROI in percent. Samples counts distinct sellers, including the cheapest. */
    public record Deal(String name, String tier, String uuid, long price, long comparable,
                       double profit, double roi, int samples, long end, String itemId) {}

    private record Display(String name, String tier, String category, String lore) {}
    private record Listing(String uuid, String seller, long price, long end, String bytes) {}

    /** Fee is a user-configured fraction of a hypothetical resale, not an exact listing quote. */
    public static List<Deal> analyze(JsonObject root, long budget, double fee) {
        if (budget <= 0 || !(fee >= 0 && fee < 1) || root == null ||
                !root.has("auctions") || !root.get("auctions").isJsonArray() ||
                (root.has("success") && !flag(root, "success"))) return List.of();

        long now = System.currentTimeMillis();
        Set<String> seen = new HashSet<>();
        Map<Display, List<Listing>> groups = new HashMap<>();
        for (JsonElement row : root.getAsJsonArray("auctions")) {
            if (!row.isJsonObject()) continue;
            JsonObject a = row.getAsJsonObject();
            if (!flag(a, "bin") || flag(a, "claimed") || number(a, "highest_bid_amount", 0) != 0 ||
                    (a.has("bids") && (!a.get("bids").isJsonArray() || !a.getAsJsonArray("bids").isEmpty())))
                continue;
            long end = number(a, "end", -1), price = number(a, "starting_bid", -1);
            if (end <= now || number(a, "start", 0) > now || price <= 0) continue;
            String uuid = string(a, "uuid"), seller = string(a, "auctioneer");
            String name = string(a, "item_name"), tier = string(a, "tier"), lore = string(a, "item_lore");
            String data = string(a, "item_bytes");
            if (a.has("item_bytes") && a.get("item_bytes").isJsonObject())
                data = string(a.getAsJsonObject("item_bytes"), "data");
            if (uuid.isBlank() || seller.isBlank() || name.isBlank() || tier.isBlank() ||
                    lore.isBlank() || data.isBlank() || data.length() > 65536 || !seen.add(uuid)) continue;
            Display display = new Display(name, tier, string(a, "category"), lore);
            groups.computeIfAbsent(display, key -> new ArrayList<>())
                    .add(new Listing(uuid, seller, price, end, data));
        }

        List<Deal> result = new ArrayList<>();
        groups.forEach((display, matches) -> {
            if (matches.size() < 3) return;
            // Do the more expensive item check only where the displayed descriptions match.
            Map<Map<String, String>, List<Listing>> variants = new HashMap<>();
            for (Listing match : matches) {
                try {
                    Map<String, String> attrs = Item.attributes(match.bytes());
                    variants.computeIfAbsent(attrs, key -> new ArrayList<>()).add(match);
                } catch (IOException | IllegalArgumentException ignored) {
                    // A corrupted, unsupported or multi-item lot cannot serve as a price reference.
                }
            }
            for (var variant : variants.entrySet()) {
                List<Listing> lots = variant.getValue();
                int samples = (int) lots.stream().map(Listing::seller).distinct().count();
                if (samples < 3) continue;
                lots.sort(Comparator.comparingLong(Listing::price));
                Listing buy = lots.getFirst();
                if (buy.price() > budget) continue;
                // Any remaining cheaper listing, even from the same seller, caps the resale.
                long next = lots.get(1).price();
                double net = (next - 1) * (1 - fee) - buy.price();
                if (net <= 0) continue;
                result.add(new Deal(display.name(), display.tier(), buy.uuid(), buy.price(),
                        next, net, net / buy.price() * 100, samples, buy.end(), variant.getKey().get("id")));
            }
        });
        result.sort(Comparator.comparingDouble(Deal::profit).reversed().thenComparing(Deal::uuid));
        return List.copyOf(result);
    }

    private static String string(JsonObject object, String key) {
        JsonElement value = object.get(key);
        return value != null && value.isJsonPrimitive() ? value.getAsString() : "";
    }

    private static boolean flag(JsonObject object, String key) {
        return "true".equals(string(object, key));
    }

    private static long number(JsonObject object, String key, long fallback) {
        if (!object.has(key)) return fallback;
        try {
            return Long.parseLong(string(object, key));
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    /**
     * Bounded, read-only lookup of i[0].Count and tag.ExtraAttributes in Hypixel's gzipped
     * NBT. Keep the item ID as text for resource lookup. Compare other encoded
     * attribute values exactly except unique creation metadata.
     * Unknown variants remain separate rather than guessing that upgrades have zero value.
     */
    private static final class Item {
        private static final int LIMIT = 128 * 1024;
        private final byte[] raw;
        private final DataInputStream in;

        private Item(byte[] raw) {
            this.raw = raw;
            in = new DataInputStream(new ByteArrayInputStream(raw));
        }

        static Map<String, String> attributes(String data) throws IOException {
            try (var gzip = new GZIPInputStream(new ByteArrayInputStream(Base64.getDecoder().decode(data)))) {
                byte[] raw = gzip.readNBytes(LIMIT + 1);
                if (raw.length > LIMIT) throw new IOException("Item too large");
                return new Item(raw).read();
            }
        }

        private Map<String, String> read() throws IOException {
            if (in.readUnsignedByte() != 10) throw new IOException("Missing root");
            in.readUTF();
            find("i", 9);
            if (in.readUnsignedByte() != 10 || in.readInt() != 1) throw new IOException("Invalid item list");
            Map<String, String> attrs = new HashMap<>();
            int count = 0;
            for (int type; (type = in.readUnsignedByte()) != 0;) {
                String key = in.readUTF();
                if (type == 1 && key.equals("Count")) count = in.readByte();
                else if (type == 10 && key.equals("tag")) {
                    find("ExtraAttributes", 10);
                    readAttributes(attrs);
                    skip(10, 0); // remaining entries inside tag
                } else skip(type, 0);
            }
            if (count != 1 || !attrs.containsKey("id")) throw new IOException("Not a single SkyBlock item");
            return Map.copyOf(attrs);
        }

        private void find(String name, int kind) throws IOException {
            for (int type; (type = in.readUnsignedByte()) != 0;) {
                String key = in.readUTF();
                if (type == kind && key.equals(name)) return;
                skip(type, 0);
            }
            throw new IOException("Missing " + name);
        }

        private void readAttributes(Map<String, String> attrs) throws IOException {
            for (int type; (type = in.readUnsignedByte()) != 0;) {
                int offset = raw.length - in.available() - 1;
                String name = in.readUTF();
                if (name.equals("id")) {
                    if (type != 8) throw new IOException("Invalid ID type");
                    String id = in.readUTF();
                    if (id.isBlank() || id.equals("PET")) throw new IOException("Unsupported ID");
                    attrs.put(name,id);
                    continue;
                } else skip(type, 0);
                if (name.equals("uuid") || name.equals("timestamp")) continue;
                int size = raw.length - in.available() - offset;
                attrs.put(name, new String(raw, offset, size, java.nio.charset.StandardCharsets.ISO_8859_1));
            }
        }

        private int length() throws IOException {
            int n = in.readInt();
            if (n < 0 || n > in.available()) throw new IOException("Invalid length");
            return n;
        }

        private void skip(int type, int depth) throws IOException {
            if (depth > 32) throw new IOException("NBT too deep");
            switch (type) {
                case 1 -> in.skipNBytes(1);
                case 2 -> in.skipNBytes(2);
                case 3, 5 -> in.skipNBytes(4);
                case 4, 6 -> in.skipNBytes(8);
                case 7 -> in.skipNBytes(length());
                case 8 -> in.skipNBytes(in.readUnsignedShort());
                case 9 -> {
                    int kind = in.readUnsignedByte(), n = length();
                    for (int i = 0; i < n; i++) skip(kind, depth + 1);
                }
                case 10 -> {
                    for (int kind; (kind = in.readUnsignedByte()) != 0;) {
                        in.skipNBytes(in.readUnsignedShort());
                        skip(kind, depth + 1);
                    }
                }
                case 11 -> in.skipNBytes(length() * 4L);
                case 12 -> in.skipNBytes(length() * 8L);
                default -> throw new IOException("Unsupported NBT tag");
            }
        }
    }
}
