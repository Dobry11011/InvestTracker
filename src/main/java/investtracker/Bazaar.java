package investtracker;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/** Pure, snapshot-based analysis of paired Buy Order / Sell Offer trades. */
public final class Bazaar {
    private Bazaar() {}

    /**
     * Prices and amounts are coins. ROI is a percentage. Risk is a relative 0–100
     * indicator, not a probability. Exit loss is positive if liquidating now costs money.
     * The two weekly counts correspond to instant purchases and instant sales.
     */
    public record Flip(String id, String name, double buy, double sell, int quantity,
                       double profit, double roi, double hourly, int minMinutes,
                       int maxMinutes, String liquidity, double risk, double exitLoss,
                       long buysWeek, long sellsWeek) {}

    static final int MAX_QUANTITY = 71_680;
    static final long MAX_OFFER_TICKS = 10_000_000_000L; // Conservative 1B per offer.
    static final int WEEK_MINUTES = 7 * 24 * 60;
    private static final Comparator<Flip> RANK = Comparator.comparingDouble(Flip::hourly)
            .reversed().thenComparingDouble(Flip::risk).thenComparing(Flip::id);

    /**
     * Tax is a fraction, e.g. 0.0125. Budget is available coins per candidate.
     * Returns an immutable list. Snapshot age and account-specific caps are the caller's concern.
     */
    public static List<Flip> analyze(JsonObject root, int quantity, double tax, long budget) {
        JsonObject products = products(root);
        if (products == null || quantity <= 0 || budget <= 0 || !(tax >= 0 && tax < 1)) {
            return List.of();
        }
        List<Flip> results = new ArrayList<>();
        for (var entry : products.entrySet()) {
            if (entry.getKey().isBlank() || !entry.getValue().isJsonObject()) continue;
            try {
                Flip flip = candidate(entry.getKey(), entry.getValue().getAsJsonObject(), quantity, tax, budget);
                if (flip != null) results.add(flip);
            } catch (IllegalStateException | ClassCastException | NumberFormatException | UnsupportedOperationException badRow) {
                // A malformed product should not invalidate other independent books.
            }
        }
        results.sort(RANK);
        return List.copyOf(results);
    }

    static JsonObject products(JsonObject root) {
        if (root == null || !root.has("products") || !root.get("products").isJsonObject()
                || (root.has("success") && !root.get("success").equals(new com.google.gson.JsonPrimitive(true))))
            return null;
        return root.getAsJsonObject("products");
    }

    static Flip candidate(String id, JsonObject product, int requested, double tax, long budget) {
        JsonObject stats = product.getAsJsonObject("quick_status");
        if (stats == null) return null;
        long buysWeek = count(stats, "buyMovingWeek");
        long sellsWeek = count(stats, "sellMovingWeek");
        if (Math.min(buysWeek, sellsWeek) < 14) return null;

        // API field names describe the instant taker's action, not the resting order.
        JsonArray bids = product.getAsJsonArray("sell_summary");
        JsonArray asks = product.getAsJsonArray("buy_summary");
        long bid = firstPrice(bids);
        long ask = firstPrice(asks);
        if (bid <= 0 || ask <= bid + 2 || ask > 2 * bid || bid + 1 > 5_000_000_000L) return null;
        // Work in tenths to avoid losing one item at an exact budget boundary.
        long buyTicks = bid + 1;
        long sellTicks = ask - 1;
        long affordable = (Math.min(budget, MAX_OFFER_TICKS / 10) * 10) / buyTicks;
        int limit = id.startsWith("ENCHANTMENT_") ? 256 : MAX_QUANTITY;
        int q = (int) Math.min(Math.min(requested, limit),
                Math.min(affordable, MAX_OFFER_TICKS / sellTicks));
        if (q <= 0) return null;
        double cost = q * buyTicks / 10.0;
        double profit = q * sellTicks / 10.0 * (1 - tax) - cost;
        if (profit <= 0.000001) return null;

        Book bidBook = inspect(bids, bid, q, false);
        Book askBook = inspect(asks, ask, q, true);
        if (bidBook == null || askBook == null) return null;
        double exitLoss = cost - bidBook.value * (1 - tax);
        double slip = exitLoss / cost;
        double askGap = askBook.value / (q * ask / 10.0) - 1;
        // Don't extrapolate through a price cliff or an isolated top quote.
        if (slip > .20 || askGap > .25) return null;

        // A sell-side taker fills our buy order. A buy-side taker fills our offer.
        // These are scenarios, not measured queue positions or an execution guarantee.
        double acquire = minutes(q, sellsWeek, bidBook.nearOrders);
        double distribute = minutes(q, buysWeek, askBook.nearOrders);
        double cycle = acquire + distribute + 0.5; // Allow for manual placement / claims.
        if (cycle > WEEK_MINUTES) return null;
        double coldSide = Math.max(acquire, distribute);
        String liquidity = coldSide <= 5 ? "Высокая" : coldSide <= 30 ? "Средняя" : "Низкая";
        double spread = (double) (ask - bid) / bid;
        double imbalance = 1 - (double) Math.min(buysWeek, sellsWeek) / Math.max(buysWeek, sellsWeek);
        double competition = Math.min(1, Math.log1p(bidBook.nearOrders + askBook.nearOrders) / Math.log(101));
        double fragility = Math.max(bidBook.fragility, askBook.fragility);
        // Transparent heuristic weights, deliberately punitive for wide or fragile books.
        double risk = 100 * Math.min(1, .25 * spread + .20 * Math.min(1, Math.max(slip, askGap) / .15)
                + .15 * imbalance + .10 * competition + .15 * fragility + .15 * Math.min(1, coldSide / 60));
        int min = Math.max(1, (int) Math.floor(cycle * .65));
        int max = Math.max(min + 1, (int) Math.ceil(cycle * (1.35 + risk / 100)));
        // Use the slower side of the time range, discounted for risk. No compounding.
        double hourly = profit * 60.0 / max * (1 - risk / 100);
        if (hourly <= 0) return null;
        return new Flip(id, displayName(id), buyTicks / 10.0, sellTicks / 10.0, q, profit,
                profit * 100 / cost, hourly, min, max, liquidity, risk, exitLoss, buysWeek, sellsWeek);
    }

    private static double minutes(int q, long weekly, long nearOrders) {
        // Heuristic participation share: at most half of historical flow, lower on crowded books.
        return (double) WEEK_MINUTES * q / weekly * (1 + Math.sqrt(nearOrders));
    }

    private record Book(double value, long nearOrders, long nearDepth, double fragility) {}

    /** Sizing information before a batch is chosen. Resting asks are filled by instant buyers. */
    record Side(long ticks, long nearDepth, double minutesPerUnit) {}
    static Side side(JsonObject product, boolean asks) {
        JsonArray levels = product.getAsJsonArray(asks ? "buy_summary" : "sell_summary");
        long best = firstPrice(levels);
        if (best <= 0) return null;
        Book book = inspect(levels, best, 1, asks);
        if (book == null) return null;
        JsonObject stats = product.getAsJsonObject("quick_status");
        long weekly = stats == null ? 0 : count(stats, asks ? "buyMovingWeek" : "sellMovingWeek");
        return new Side(best, book.nearDepth, weekly == 0 ? Double.POSITIVE_INFINITY
                : minutes(1, weekly, book.nearOrders));
    }

    private static Book inspect(JsonArray levels, long best, int q, boolean ascending) {
        long totalTicks = 0, nearOrders = 0, nearDepth = 0, previous = best;
        int remaining = q;
        for (JsonElement element : levels) {
            JsonObject row = element.getAsJsonObject();
            long ticks = price(row);
            long amount = count(row, "amount");
            long orders = count(row, "orders");
            if (ticks <= 0 || amount <= 0 || orders <= 0 || orders > amount
                    || (ascending ? ticks < previous : ticks > previous)) return null;
            previous = ticks;
            long fill = Math.min(remaining, amount);
            totalTicks += fill * ticks;
            remaining -= (int) fill;
            // Competition within half a percent (at least one tick) of the touch.
            if (Math.abs(ticks - best) <= Math.max(1, best / 200)) {
                nearOrders += orders;
                nearDepth += amount;
            }
        }
        if (remaining > 0) return null;
        double fragility = Math.max(1.0 / nearOrders, Math.min(1, (double) q / nearDepth));
        return new Book(totalTicks / 10.0, nearOrders, nearDepth, fragility);
    }

    private static long firstPrice(JsonArray rows) {
        return rows == null || rows.size() == 0 ? 0 : price(rows.get(0).getAsJsonObject());
    }

    private static long price(JsonObject level) {
        JsonElement raw = level.get("pricePerUnit");
        if (raw == null || !raw.isJsonPrimitive() || !raw.getAsJsonPrimitive().isNumber()) return 0;
        double ticks = raw.getAsDouble() * 10;
        return ticks > 0 && ticks <= MAX_OFFER_TICKS && Math.abs(ticks - Math.rint(ticks)) < .00001
                ? Math.round(ticks) : 0;
    }

    private static long count(JsonObject object, String field) {
        JsonElement raw = object.get(field);
        if (raw == null || !raw.isJsonPrimitive() || !raw.getAsJsonPrimitive().isNumber()) return 0;
        double value = raw.getAsDouble();
        return value > 0 && value <= Long.MAX_VALUE / 100.0 && value == Math.rint(value) ? (long) value : 0;
    }

    private static String displayName(String id) {
        if(id.startsWith("SHARD_"))return displayName(id.substring(6))+" Shard";
        if(id.startsWith("ENCHANTMENT_")) {
            int split=id.lastIndexOf('_');
            if(split>12){
                String[] roman={"","I","II","III","IV","V","VI","VII","VIII","IX","X"};
                String level=id.substring(split+1);
                for(int i=1;i<roman.length;i++)if(Integer.toString(i).equals(level)){level=roman[i];break;}
                return displayName(id.substring(12,split))+" "+level;
            }
        }
        return switch (id) {
            case "ENCHANTED_IRON" -> "Enchanted Iron Ingot";
            case "ENCHANTED_GOLD" -> "Enchanted Gold Ingot";
            case "ENCHANTED_REDSTONE" -> "Enchanted Redstone Dust";
            case "INK_SACK:3" -> "Cocoa Beans";
            case "INK_SACK:4" -> "Lapis Lazuli";
            case "LOG" -> "Oak Wood";
            case "LOG:1" -> "Spruce Wood";
            case "LOG:2" -> "Birch Wood";
            case "LOG:3" -> "Jungle Wood";
            case "LOG_2" -> "Acacia Wood";
            case "LOG_2:1" -> "Dark Oak Wood";
            case "RAW_FISH:1" -> "Raw Salmon";
            case "RAW_FISH:2" -> "Clownfish";
            case "RAW_FISH:3" -> "Pufferfish";
            case "SAND:1" -> "Red Sand";
            default -> {
                StringBuilder result = new StringBuilder();
                for (String word : id.toLowerCase(Locale.ROOT).split("_")) {
                    if (!word.isEmpty()) result.append(Character.toUpperCase(word.charAt(0)))
                            .append(word.substring(1)).append(' ');
                }
                yield result.toString().stripTrailing();
            }
        };
    }
}
