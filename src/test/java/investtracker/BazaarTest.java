package investtracker;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/** Standalone test. Optional argument: path to a saved Bazaar endpoint response. */
public final class BazaarTest {
    private static final long BUDGET = 10_000_000;
    private static final double TAX = .0125;

    public static void main(String[] args) throws IOException {
        pricingAndExecution();
        ranking();
        invalidBooks();
        if (args.length == 1) snapshot(JsonParser.parseString(Files.readString(Path.of(args[0]))).getAsJsonObject());
        System.out.println("Bazaar tests passed");
    }

    private static void pricingAndExecution() {
        JsonObject root = market(product(100, 110, 1_000_000, 1_000_000, 3));
        Bazaar.Flip trade = first(root, 1000, TAX, BUDGET);
        eq(100.1, trade.buy());
        eq(109.9, trade.sell());
        eq(1000 * (109.9 * (1 - TAX) - 100.1), trade.profit());
        eq(trade.profit() / 100_100 * 100, trade.roi());
        // 400 at 100 and 600 at 99.9. No hidden liquidity at the first quote.
        eq(100_100 - (400 * 100 + 600 * 99.9) * (1 - TAX), trade.exitLoss());
        eq(1000, first(root, 2000, TAX, 100_100).quantity());
        eq(999, first(root, 2000, TAX, 100_099).quantity());
        check(first(root, 1000, .01, BUDGET).profit() > trade.profit(), "lower tax");
        check(first(root, 1000, .05, BUDGET).profit() < trade.profit(), "Derpy");
        check(Bazaar.analyze(root, 1000, TAX, 100).isEmpty(), "insufficient budget");
        check(Bazaar.analyze(root, 1000, Double.NaN, BUDGET).isEmpty(), "invalid tax");
        check(Bazaar.analyze(root, 0, TAX, BUDGET).isEmpty(), "zero quantity");
        check(Bazaar.analyze(root, 100_000, TAX, BUDGET).isEmpty(), "insufficient visible depth");
        check(Bazaar.analyze(market(product(100, 101, 1_000_000, 1_000_000, 2)),
                100, TAX, BUDGET).isEmpty(), "negative net profit");
    }

    private static void ranking() {
        JsonObject root = market(product(100, 110, 8_000_000, 8_000_000, 3));
        JsonObject products = root.getAsJsonObject("products");
        products.add("SLOW_EXIT", product(100, 130, 20_000, 5_000_000, 3));
        products.add("SLOW_ENTRY", product(100, 130, 5_000_000, 20_000, 3));
        products.add("CROWDED", product(100, 110, 8_000_000, 8_000_000, 100));
        List<Bazaar.Flip> list = Bazaar.analyze(root, 1000, TAX, BUDGET);
        check(list.size() == 4 && list.getFirst().id().equals("ENCHANTED_COAL"), "rank by both flows");
        check(list.get(1).id().equals("CROWDED"), "competition penalty");
        check(list.getLast().roi() > list.getFirst().roi(), "ROI alone does not rank");
        check(list.getLast().risk() > list.getFirst().risk(), "imbalance penalty");
        check(list.getFirst().maxMinutes() < list.getLast().minMinutes(), "time depends on slower side");
        check(list.getFirst().liquidity().equals("Высокая") && list.getLast().liquidity().equals("Низкая"),
                "liquidity grades");
        check(first(root, 100, TAX, BUDGET).maxMinutes() < list.getFirst().maxMinutes(), "size changes time");
    }

    private static void invalidBooks() {
        JsonObject root = market(product(100, 110, 1_000_000, 1_000_000, 3));
        JsonObject products = root.getAsJsonObject("products");
        products.add("EMPTY", new JsonObject());
        products.add("NO_BUYERS", product(100, 110, 0, 50_000, 3));
        products.add("SUSPICIOUS", product(5, 900, 50_000, 50_000, 3));
        products.add("CROSSED", product(100, 95, 50_000, 50_000, 3));
        JsonObject bad = product(100, 110, 1_000_000, 1_000_000, 3);
        bad.getAsJsonArray("sell_summary").remove(0);
        bad.getAsJsonArray("sell_summary").remove(0);
        products.add("ONE_SIDED", bad);
        bad = product(100, 110, 1_000_000, 1_000_000, 3);
        bad.getAsJsonArray("buy_summary").set(0, null);
        products.add("BAD_LEVEL", bad);
        bad = product(100, 110, 1_000_000, 1_000_000, 3);
        bad.getAsJsonArray("sell_summary").get(1).getAsJsonObject().addProperty("pricePerUnit", 1);
        products.add("CLIFF", bad);
        List<Bazaar.Flip> list = Bazaar.analyze(root, 1000, TAX, BUDGET);
        check(list.size() == 1 && list.getFirst().name().equals("Enchanted Coal"), "skip malformed books");
        root.addProperty("success", false);
        check(Bazaar.analyze(root, 1000, TAX, BUDGET).isEmpty(), "API failure");
    }

    private static void snapshot(JsonObject data) {
        List<Bazaar.Flip> list = Bazaar.analyze(data, 1000, TAX, BUDGET);
        check(!list.isEmpty(), "no candidates in test snapshot");
        double previous = Double.POSITIVE_INFINITY;
        for (var flip : list) {
            check(flip.hourly() <= previous && flip.hourly() > 0, "ranking");
            check(flip.quantity() > 0 && flip.quantity() <= 1000, "quantity");
            check(flip.buy() * flip.quantity() <= BUDGET + .001, "budget");
            check(flip.exitLoss() > 0 && flip.risk() >= 0 && flip.risk() <= 100, "exit risk");
            check(flip.minMinutes() >= 1 && flip.maxMinutes() > flip.minMinutes(), "time range");
            previous = flip.hourly();
        }
        System.out.println(list.size() + " flips from " + data.get("lastUpdated"));
    }

    private static JsonObject market(JsonObject book) {
        JsonObject products = new JsonObject();
        products.add("ENCHANTED_COAL", book);
        JsonObject root = new JsonObject();
        root.add("products", products);
        root.addProperty("success", true);
        return root;
    }

    private static JsonObject product(int bid, int ask, long buys, long sells, int orders) {
        return JsonParser.parseString("""
                {
                    "sell_summary":[{"pricePerUnit":%d,"amount":400,"orders":%d},
                                    {"pricePerUnit":%d.9,"amount":4000,"orders":2}],
                    "buy_summary":[{"pricePerUnit":%d,"amount":400,"orders":%d},
                                   {"pricePerUnit":%d.1,"amount":4000,"orders":2}],
                    "quick_status":{"buyMovingWeek":%d,"sellMovingWeek":%d}
                }
                """.formatted(bid, orders, bid - 1, ask, orders, ask, buys, sells)).getAsJsonObject();
    }

    private static Bazaar.Flip first(JsonObject root, int quantity, double tax, long budget) {
        return Bazaar.analyze(root, quantity, tax, budget).getFirst();
    }

    private static void eq(double expected, double actual) {
        check(Math.abs(expected - actual) < .000001, expected + " != " + actual);
    }

    private static void check(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }
}
