package investtracker;

import com.google.gson.JsonObject;
import java.util.*;

/** Local advice only. The two orders are placed manually, one AFK window apart. */
final class AfkPlanner {
    private AfkPlanner() {}
    private static final long TURNOVER_LIMIT = 15_000_000_000L;

    enum Strategy {
        // Portion of each window, portion of near depth, risk limit, profit and fill weights.
        SAFE       (.35, .25, 36, .24, .21),
        BALANCED   (.55, .50, 55, .48, .22),
        AGGRESSIVE (.80, .80, 80, .75, .10),
        HIGH_FILL  (.20, .20, 46, .22, .58),
        CUSTOM     (.55, .50, 100, .48, .22);

        final double window, depth, profitWeight, fillWeight;
        final int risk;
        Strategy(double window, double depth, int risk, double profitWeight, double fillWeight) {
            this.window = window;
            this.depth = depth;
            this.risk = risk;
            this.profitWeight = profitWeight;
            this.fillWeight = fillWeight;
        }
    }

    record Pick(Bazaar.Flip flip, int score) {}
    record Quote(double sell, double profit, int minutes) {}

    /**
     * Budget excludes the cash reserve. Each open slot gets an equal cap. Do not force
     * money into thin books. Preserve pinned rows verbatim, including their old estimates.
     */
    static List<Pick> plan(JsonObject root, long budget, int slots, int minutes, double tax,
                           Strategy strategy, int minRoi, int maxRisk, List<Pick> locked) {
        JsonObject products = Bazaar.products(root);
        if (products == null || budget <= 0 || budget > TURNOVER_LIMIT || minutes <= 0
                || slots <= 0 || slots > 28 || !(tax >= 0 && tax < 1) || strategy == null
                || locked == null || locked.size() > slots) return List.of();
        Set<String> pinned = new HashSet<>();
        long capital = budget * 10;
        // Conservative same-day allowance, in tenths. Prior account activity is unknown.
        long turnover = TURNOVER_LIMIT * 10;
        for (Pick row : locked) {
            if (row == null || row.flip == null) return List.of();
            Bazaar.Flip f = row.flip;
            if (f.id() == null || f.id().isBlank() || !pinned.add(f.id()) || !(f.buy() > 0 && f.sell() > f.buy())
                    || f.quantity() <= 0 || f.quantity() > Bazaar.MAX_QUANTITY
                    || Math.round(f.sell() * 10 * f.quantity()) > Bazaar.MAX_OFFER_TICKS) return List.of();
            capital -= Math.round(f.buy() * 10) * f.quantity();
            turnover -= Math.round((f.buy() + f.sell()) * 10) * f.quantity();
        }
        if (capital < 0 || turnover < 0) return List.of();
        int open = slots - locked.size();
        if (open == 0 || capital < 10L * open) return List.copyOf(locked);
        long cap = capital / (10L * open);
        int horizon = Math.min(minutes, Bazaar.WEEK_MINUTES);
        List<Pick> choices = new ArrayList<>();
        for (var entry : products.entrySet()) {
            String id = entry.getKey();
            if (id.isBlank() || pinned.contains(id) || !entry.getValue().isJsonObject()) continue;
            try {
                Pick pick = evaluate(id, entry.getValue().getAsJsonObject(), cap, turnover / open,
                        horizon, tax, strategy, minRoi, maxRisk);
                if (pick != null) choices.add(pick);
            } catch (IllegalStateException | ClassCastException | NumberFormatException | UnsupportedOperationException badRow) {
                // Ignore only the malformed product.
            }
        }
        choices.sort(Comparator.comparingInt(Pick::score).reversed()
                .thenComparingDouble(p -> -p.flip.profit()).thenComparing(p -> p.flip.id()));
        List<Pick> result = new ArrayList<>(locked);
        result.addAll(choices.subList(0, Math.min(open, choices.size())));
        return List.copyOf(result);
    }

    private static Pick evaluate(String id, JsonObject product, long cap, long turnover, int horizon,
                                 double tax, Strategy strategy, int minRoi, int maxRisk) {
        Bazaar.Side entry = Bazaar.side(product, false);
        Bazaar.Side exit = Bazaar.side(product, true);
        if (entry == null || exit == null || exit.ticks() <= entry.ticks() + 2) return null;
        double slower = Math.max(entry.minutesPerUnit(), exit.minutesPerUnit());
        double cycle = entry.minutesPerUnit() + exit.minutesPerUnit();
        double byTime = Math.min(horizon * strategy.window / slower, (Bazaar.WEEK_MINUTES - .5) / cycle);
        double byDepth = Math.min(entry.nearDepth(), exit.nearDepth()) * strategy.depth;
        long byTurnover = turnover / (entry.ticks() + exit.ticks());
        int requested = (int) Math.min(Math.min(byTime, byDepth), byTurnover);
        if (requested < 1) return null;
        Bazaar.Flip flip = Bazaar.candidate(id, product, requested, tax, cap);
        if (flip == null || flip.risk() > strategy.risk) return null;
        if (strategy == Strategy.CUSTOM && (flip.roi() < minRoi || flip.risk() > maxRisk)) return null;

        // Score is a preference, never a fill probability. Scale net return to the
        // entire slot so a huge spread on a negligible batch cannot dominate.
        double gain = flip.profit() / (flip.profit() + cap * .04);
        double fill = 1.0 / (1.0 + 4 * slower * flip.quantity() / horizon);
        double safety = 1 - flip.risk() / 100;
        double score = strategy.profitWeight * gain + strategy.fillWeight * fill
                + (1 - strategy.profitWeight - strategy.fillWeight) * safety;
        return new Pick(flip, (int) Math.round(100 * score));
    }

    /** Estimate a new Sell Offer from the actual buy price and quantity, including losses.
     * A missing quote returns null. Zero minutes means unknown weekly volume. */
    static Quote quote(JsonObject root, String id, int quantity, double buy, double tax) {
        JsonObject products = Bazaar.products(root);
        if (products == null || id == null || !products.has(id) || !products.get(id).isJsonObject()
                || quantity <= 0 || quantity > Bazaar.MAX_QUANTITY || !(buy > 0 && buy <= 500_000_000)
                || !(tax >= 0 && tax < 1)) return null;
        try {
            JsonObject product = products.getAsJsonObject(id);
            Bazaar.Side exit = Bazaar.side(product, true);
            if (exit == null) return null;
            Bazaar.Side bid = Bazaar.side(product, false);
            if (bid == null && product.has("sell_summary") && !product.getAsJsonArray("sell_summary").isEmpty())
                return null;
            if (bid != null && bid.ticks() >= exit.ticks()) return null;
            // A one-tick spread leaves no room to undercut without crossing the bid.
            long floor = bid == null ? 1 : bid.ticks() + 1;
            long ticks = Math.max(floor, exit.ticks() - 1);
            if (ticks * quantity > Bazaar.MAX_OFFER_TICKS) return null;
            double sell = ticks / 10.0;
            int minutes = Double.isFinite(exit.minutesPerUnit())
                    ? (int) Math.ceil(exit.minutesPerUnit() * quantity) : 0;
            return new Quote(sell, quantity * (sell * (1 - tax) - buy), minutes);
        } catch (IllegalStateException | ClassCastException | NumberFormatException | UnsupportedOperationException badRow) {
            return null;
        }
    }
}
