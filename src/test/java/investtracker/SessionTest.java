package investtracker;

import java.util.List;

/** Plain Java checks. No account, network or game required. */
public final class SessionTest {
    public static void main(String[] args) {
        partialClaims();
        instantTransactions();
        directFlips();
        auctionAndBazaar();
        manualAndInvalid();
        System.out.println("SessionTest OK");
    }

    private static void partialClaims() {
        Session s = new Session();
        s.accept("[Bazaar] Buy Order Setup! 1,000x Coal for 4,000 coins.", 500);
        s.accept("[Bazaar] Your Buy Order for 1,000x Coal was filled!", 800);
        check(s.history().isEmpty() && s.snapshot(8_000).seconds() == 0, "unclaimed");
        String claim = "[Bazaar] Claimed 200x Coal worth 800.0 coins bought for 4.0 each!";
        s.accept("§6" + claim, 10_000);
        s.accept(claim, 10_001);
        Session.Snapshot part = s.snapshot(14_000);
        check(part.seconds() == 4 && part.done() == 200 && part.total() == 1000, "claim progress");
        check(s.history().size() == 1, "duplicate callback");
        eq(part.invested(), 800);
        s.accept("[Bazaar] Claimed 800x Coal worth 3,200 coins bought for 4 each!", 15_000);
        s.accept("[Bazaar] Sell Offer Setup! 1,000x Coal for 5,000 coins.", 15_500);
        check(s.snapshot(15_500).done() == 0 && s.snapshot(15_500).total() == 1000
            && s.snapshot(15_500).stage().equals("Продано"), "sale progress");
        s.accept("[Bazaar] Your Sell Offer for 1,000x Coal was filled!", 15_800);
        eq(s.snapshot(15_900).profit(), 0);
        s.accept("[Bazaar] Claimed 2,962.5 coins from selling 600x Coal at 5 each!", 16_000);
        Session.Snapshot sale = s.snapshot(17_000);
        check(sale.item().equals("Coal") && sale.stage().equals("Продано")
            && sale.done() == 600 && sale.total() == 1000 && sale.completed() == 0, "partial sale");
        eq(sale.invested(), 1600);
        eq(sale.profit(), 562.5);
        s.accept("[Bazaar] Claimed 1,975 coins from selling 400x Coal at 5 each!", 18_000);
        eq(s.snapshot(18_000).profit(), 937.5);
        eq(s.snapshot(18_000).invested(), 0);
        check(s.snapshot(19_000).completed() == 1, "one closed position");
        s.accept("[Bazaar] Claimed 24x Nessie Shard worth 4.8M coins bought for 202k each!", 19_000);
        eq(s.snapshot(20_000).invested(), 4_800_000);
        check(s.history().getFirst().contains("Nessie Shard"), "history order");
    }

    private static void instantTransactions() {
        Session s = new Session();
        s.setBazaarTax(0.01);
        s.accept("[Bazaar] Bought 1x Coal for 1 coin!", 0);
        s.accept("[Bazaar] Bought 2 x Coal for 6 coins!", 1000);
        s.accept("[Bazaar] Sold 2x Coal for 5.0 coins!", 2000);
        eq(s.snapshot(2000).profit(), 0.95);
        eq(s.snapshot(2000).invested(), 3);
        s.accept("[Bazaar] Sold 5x Coal for 10 coins!", 3000);
        eq(s.snapshot(4000).profit(), -0.07);
        check(s.history().getFirst().contains("без цены покупки ×4"), "cost unknown");
        check(s.snapshot(4000).seconds() == 4, "timer runs through inactivity");
        s.reset();
        check(s.history().isEmpty() && s.snapshot(8000).seconds() == 0, "reset");
        s.accept("[Bazaar] Bought 1x Coal for 1 coin!", 9000);
        s.accept("[Bazaar] Sold 1x Coal for 100 coins!", 9200);
        eq(s.snapshot(9300).profit(), 98);
    }

    private static void directFlips() {
        Session s = new Session();
        String setup = "[Bazaar] Buy Order Setup! 5x Coal for 20 coins.";
        String flip = "[Bazaar] Order Flipped! 5x Coal for 13.0 coins of total expected profit.";
        s.accept(setup, 40);
        s.accept(flip, 90);
        eq(s.snapshot(200).profit(), 0);
        eq(s.snapshot(200).invested(), 20);
        s.accept("[Bazaar] Claimed 32.5 coins from selling 5x Coal at 6.6 each!", 300);
        eq(s.snapshot(300).profit(), 12.5);
        s.reset();
        s.accept(setup, 400);
        s.accept("[Bazaar] Cancelled! Refunded 20 coins from cancelling Buy Order!", 700);
        s.accept(flip, 810);
        check(s.history().isEmpty(), "cancelled");
        s.accept(setup, 1000);
        s.accept(setup, 1600);
        s.accept(flip, 2000);
        check(s.history().isEmpty(), "ambiguous setup");
    }

    private static void auctionAndBazaar() {
        Session s = new Session();
        s.accept("You purchased ◆ Meow Music Rune III for 374,999,999 coins!", 2000);
        s.accept("You claimed ◆ Meow Music Rune III from [MVP+] Example's auction!", 2300);
        s.accept("[Bazaar] Bought 2x ◆ Meow Music Rune III for 200 coins!", 2500);
        s.accept("[Auction] Player bought your ◆ Meow Music Rune III for 400,000,000 coins!", 2600);
        eq(s.snapshot(true, 3000).profit(), 0);
        s.accept("You collected 396,000,000 coins from selling ◆ Meow Music Rune III to [MVP++] Example in an auction!", 4000);
        eq(s.snapshot(true, 4100).profit(), 21_000_001);
        eq(s.snapshot(false, 4100).profit(), 0);
        eq(s.snapshot(4100).invested(), 200);
        check(s.history(true).size() == 2 && s.history(false).size() == 1, "separate markets");
        check(s.snapshot(4100).seconds() == 2 && s.snapshot(false, 4100).seconds() == 2, "shared timer");
    }

    private static void manualAndInvalid() {
        Session s = new Session();
        for (String bad : List.of("Player: [Bazaar] Bought 5x Coal for 400 coins!",
                "[Bazaar] Sold 5x Coal for 400 coins! extra", "[Bazaar] Sold 999999999999x Coal for 42 coins!",
                "[Bazaar] Sold 1x Coal for 1,00 coins!", "[Bazaar] Bought 0x Coal for 0.01 coins!",
                "[Bazaar] Bought 1x Coal for 1.2.3 coins!", "[Bazaar] Sold " + "x".repeat(1100))) s.accept(bad, 500);
        check(!s.record(false, true, "Coal", 2, Double.NaN, 200), "NaN");
        check(s.history().isEmpty(), "invalid events");
        check(s.record(true, true, "Book", 1, 50, 200), "manual buy");
        check(s.record(true, false, "Book", 1, 60, 400), "manual sale");
        eq(s.snapshot(1400).profit(), 10);
        for (int i = 0; i < 210; i++) s.record(false, false, "Coal", 1, 10, 1500 + i);
        check(s.history().size() == 200, "bounded history");
        eq(s.snapshot(5000).profit(), 10);
    }

    private static void eq(double actual, double wanted) {
        check(Double.isFinite(actual) && Math.abs(actual - wanted) < 1e-6, actual + " != " + wanted);
    }

    private static void check(boolean valid, String issue) {
        if (!valid) throw new AssertionError(issue);
    }
}
