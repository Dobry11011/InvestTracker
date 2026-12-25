package investtracker;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.util.List;

import static investtracker.AfkPlanner.Strategy.*;

public final class AfkPlannerTest {
    private static final double TAX = .0125;
    private static final long CAPITAL = 9_000_000L;

    public static void main(String[] args) {
        sizing();
        portfolio();
        limits();
        strategies();
        morning();
        System.out.println("AFK planner tests passed");
    }

    private static void limits() {
        var expensive = book(1_000_000, 1_000_000, 4);
        expensive.getAsJsonArray("buy_summary").get(0).getAsJsonObject().addProperty("pricePerUnit", 1_100_000);
        expensive.getAsJsonArray("sell_summary").get(0).getAsJsonObject().addProperty("pricePerUnit", 1_000_000);
        var root = market(expensive);
        var products = root.getAsJsonObject("products");
        for (int i = 1; i < 28; i++) products.add("ITEM_" + i, expensive);
        var plan = AfkPlanner.plan(root, 15_000_000_000L, 28, 480, TAX, BALANCED, 0, 100, List.of());
        double turnover = plan.stream().map(AfkPlanner.Pick::flip)
                .mapToDouble(f -> (f.buy() + f.sell()) * f.quantity()).sum();
        check(plan.size() == 28 && turnover <= 15_000_000_000L, "aggregate turnover");
        var single = AfkPlanner.plan(root, 2_000_000_000L, 1, 480, TAX, BALANCED, 0, 100, List.of());
        var f = single.getFirst().flip();
        check(f.sell() * f.quantity() <= 1_000_000_000, "single offer limit");
        check(AfkPlanner.quote(root, f.id(), f.quantity() + 1, f.buy(), TAX) == null,
                "oversized morning sale");
    }

    private static void sizing() {
        var root = market(book(1_000_000, 1_000_000, 3));
        int hour = size(root, 60, BALANCED);
        check(hour > 0 && hour < size(root, 480, BALANCED), "duration");
        check(size(root, 60, SAFE) < hour && hour < size(root, 60, AGGRESSIVE), "participation");
        check(size(root, 60, HIGH_FILL) < size(root, 60, SAFE), "fill margin");
        check(hour > size(market(book(100_000, 1_000_000, 3)), 60, BALANCED), "slow sale");
        check(hour > size(market(book(1_000_000, 100_000, 3)), 60, BALANCED), "slow acquisition");
        check(hour > size(market(book(1_000_000, 1_000_000, 100)), 60, BALANCED), "competition");
        check(size(market(book(0, 1_000_000, 3)), 60, BALANCED) == 0, "missing flow");
        check(size(root, 0, SAFE) == 0, "invalid duration");
        var shallow = book(1_000_000, 1_000_000, 3);
        shallow.getAsJsonArray("buy_summary").get(0).getAsJsonObject().addProperty("amount", 40);
        check(size(market(shallow), 480, BALANCED) == 20, "near supply");
        shallow.getAsJsonArray("sell_summary").get(0).getAsJsonObject().addProperty("amount", 10);
        check(size(market(shallow), 480, BALANCED) == 5, "near demand");
    }

    private static void portfolio() {
        var root = market(book(1_000_000, 1_000_000, 3));
        var products = root.getAsJsonObject("products");
        products.add("FASTER", book(10_000_000, 10_000_000, 3));
        products.add("MALFORMED", JsonParser.parseString("{\"buy_summary\":2,\"sell_summary\":[null]}"));
        var plan = AfkPlanner.plan(root, 200_200, 2, 480, TAX, BALANCED, 0, 100, List.of());
        check(plan.size() == 2 && plan.getFirst().flip().id().equals("FASTER"), "rank by both sides");
        for (var p : plan) {
            check(p.score() > 0 && p.score() <= 100, "score scale");
            check(p.flip().quantity() == 1000, "equal budget");
            equal(1000 * (109.9 * (1 - TAX) - 100.1), p.flip().profit());
        }
        var pinned = List.of(plan.getLast());
        products.add("FASTER", book(0, 10_000_000, 3));
        products.add("NEW", book(10_000_000, 10_000_000, 3));
        var next = AfkPlanner.plan(root, 200_199, 2, 480, TAX, SAFE, 0, 100, pinned);
        check(next.size() == 2 && next.getFirst().equals(pinned.getFirst()), "preserve pin");
        check(next.getLast().flip().id().equals("NEW") && next.getLast().flip().quantity() == 999,
                "reserve pin budget, exclude duplicates");
        check(AfkPlanner.plan(root, 100_099, 2, 480, TAX, SAFE, 0, 100, pinned).isEmpty(),
                "unaffordable pin");
        check(AfkPlanner.plan(root, CAPITAL, 1, 480, TAX, SAFE, 0, 100, plan).isEmpty(),
                "insufficient slots");
        root.addProperty("success", false);
        check(size(root, 480, BALANCED) == 0 && AfkPlanner.quote(root, "COAL", 1, 10, TAX) == null,
                "bad response");
    }

    private static void strategies() {
        var root = market(book(1_000_000, 1_000_000, 3));
        check(!AfkPlanner.plan(root, CAPITAL, 1, 480, TAX, CUSTOM, 8, 100, List.of()).isEmpty(),
                "low enough minimum ROI");
        check(AfkPlanner.plan(root, CAPITAL, 1, 480, TAX, CUSTOM, 9, 100, List.of()).isEmpty(),
                "high minimum ROI");
        check(AfkPlanner.plan(root, CAPITAL, 1, 480, TAX, CUSTOM, 0, 1, List.of()).isEmpty(),
                "low risk tolerance");
        check(AfkPlanner.plan(root, CAPITAL, 1, 480, .05, CUSTOM, 8, 100, List.of()).isEmpty(),
                "tax changes suitability");
        check(AfkPlanner.plan(root, CAPITAL, 1, 480, .10, AGGRESSIVE, 0, 100, List.of()).isEmpty(),
                "negative margin");
    }

    private static void morning() {
        var book = book(1_000_000, 100_000, 3);
        var root = market(book);
        var quote = AfkPlanner.quote(root, "COAL", 50, 140, TAX);
        equal(109.9, quote.sell());
        equal(50 * (109.9 * (1 - TAX) - 140), quote.profit());
        check(quote.minutes() == 2, "sale time uses instant buys only");
        check(AfkPlanner.quote(root, "COAL", 0, 140, TAX) == null, "no fill");
        check(AfkPlanner.quote(root, "GONE", 1, 140, TAX) == null, "delisted");
        book.getAsJsonArray("buy_summary").get(0).getAsJsonObject().addProperty("pricePerUnit", 100.1);
        equal(100.1, AfkPlanner.quote(root, "COAL", 10, 80, TAX).sell());
        book.remove("quick_status");
        check(AfkPlanner.quote(root, "COAL", 1, 80, TAX).minutes() == 0, "unknown flow");
        book.getAsJsonArray("sell_summary").get(0).getAsJsonObject().addProperty("amount", 0);
        check(AfkPlanner.quote(root, "COAL", 1, 80, TAX) == null, "malformed bid");
        book.remove("sell_summary");
        book.getAsJsonArray("buy_summary").get(0).getAsJsonObject().addProperty("pricePerUnit", .1);
        equal(.1, AfkPlanner.quote(root, "COAL", 1, 80, TAX).sell());
        book.remove("buy_summary");
        check(AfkPlanner.quote(root, "COAL", 1, 80, TAX) == null, "no ask");
    }

    private static int size(JsonObject root, int minutes, AfkPlanner.Strategy strategy) {
        var result = AfkPlanner.plan(root, CAPITAL, 1, minutes, TAX, strategy, 0, 100, List.of());
        return result.isEmpty() ? 0 : result.getFirst().flip().quantity();
    }

    private static JsonObject market(JsonObject book) {
        var products = new JsonObject();
        products.add("COAL", book);
        var root = new JsonObject();
        root.add("products", products);
        return root;
    }

    private static JsonObject book(int buys, int sells, int orders) {
        return JsonParser.parseString("""
                {"sell_summary":[{"pricePerUnit":100,"amount":90000,"orders":%d}],
                 "buy_summary":[{"pricePerUnit":110,"amount":90000,"orders":%d}],
                 "quick_status":{"buyMovingWeek":%d,"sellMovingWeek":%d}}
                """.formatted(orders, orders, buys, sells)).getAsJsonObject();
    }

    private static void equal(double expected, double actual) {
        check(Math.abs(expected - actual) < 1e-6, expected + " != " + actual);
    }

    private static void check(boolean success, String message) {
        if (!success) throw new AssertionError(message);
    }
}
