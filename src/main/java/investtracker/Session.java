package investtracker;

import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * In-memory ledger of observed personal trades. Feed plain system messages on the
 * Minecraft client only. Public order-book changes cannot identify a player's fills.
 * Inventory is costed FIFO per market and displayed name, not by item UUID.
 */
public final class Session {
    public record Snapshot(long seconds, double profit, double invested, int completed,
                           String item, String stage, int done, int total) {}

    private static final String BZ = "\\[Bazaar] ";
    private static final String AH = "(?:\\[Auction] )?";
    private static final String NUM = "(?:\\d{1,3}(?:,\\d{3})++|\\d++)";
    private static final String AMOUNT = NUM + "(?:\\.\\d++)?[kKmMbB]?";
    private static final String ITEMS = "(" + NUM + ") ?x (.{1,128}?)";
    private static final String COINS = "(" + AMOUNT + ") coins?";
    private static final Pattern INSTANT = Pattern.compile(BZ + "(Bought|Sold) " + ITEMS + " for " + COINS + "!");
    private static final Pattern BUY_ORDER = Pattern.compile(BZ + "Buy Order Setup! " + ITEMS + " for " + COINS + "[.!]");
    private static final Pattern SELL_OFFER = Pattern.compile(BZ + "Sell Offer Setup! " + ITEMS + " for " + COINS + "[.!]");
    private static final Pattern CLAIM_BUY = Pattern.compile(BZ + "Claimed " + ITEMS + " worth " + COINS
        + " bought for " + AMOUNT + "(?: coins?)? each!");
    private static final Pattern CLAIM_SELL = Pattern.compile(BZ + "Claimed " + COINS + " from selling " + ITEMS
        + " at " + AMOUNT + "(?: coins?)? each!");
    private static final Pattern FLIP = Pattern.compile(BZ + "Order Flipped! " + ITEMS
        + " for [+-]?" + AMOUNT + " coins? of total expected (?:profit|loss)[.!]");
    private static final Pattern BIN = Pattern.compile(AH + "You purchased (.{1,128}?) for " + COINS + "!");
    private static final Pattern COLLECT = Pattern.compile(AH + "You collected " + COINS
        + " from selling (.{1,128}?) to (?:\\[[^\\]]{1,20}] )?[\\w+]{1,24} in an auction!");
    private static final Pattern COLORS = Pattern.compile("(?i)§[0-9a-fk-orx]");
    private static final Pattern WHITESPACE = Pattern.compile("\\s+");

    private record Entry(boolean auction, String text) {}
    private record Lot(int quantity, double cost) {}

    private static final class Position {
        final ArrayDeque<Lot> lots = new ArrayDeque<>();
        int bought;
        int sold;
    }

    private static final class Ledger {
        final Map<String, Position> stock = new HashMap<>();
        double profit;
        double invested;
        int completed;
        String item = "";
        String stage = "";
        int done;
        int total;
    }

    // Retain just enough context to price a direct Buy Order -> Sell Offer flip.
    // A duplicated product, cancellation or partial claim invalidates that inference.
    private record Pending(int quantity, double cost, int claimed) {}
    private static final Pending AMBIGUOUS = new Pending(0, 0, 0);
    private final Map<String, Pending> orders = new HashMap<>();
    private final LinkedHashMap<String, Long> recentlySeen = new LinkedHashMap<>();
    private final ArrayDeque<Entry> events = new ArrayDeque<>();
    private Ledger bazaar = new Ledger();
    private Ledger auctions = new Ledger();
    private Ledger current = bazaar;
    private double tax = 0.0125;
    private long started = -1;
    record Trade(boolean auction,boolean purchase,String item,int quantity,double amount,long time){}
    java.util.function.Consumer<Trade> onTrade;
    Runnable onReset;
    synchronized void clearHistory(){
        var inventory=stock();
        var reset=onReset;onReset=null;
        try{reset();restoreStock(inventory);}finally{onReset=reset;}
    }
    synchronized void prepareFlip(String item,int quantity,double price){
        // The tracker has uniquely matched a previously saved purchase after reconnect.
        orders.putIfAbsent(item,new Pending(quantity,quantity*price,0));
    }
    synchronized void restoreStock(List<Trade> lots){
        var listener=onTrade;onTrade=null;
        try{
            for(var lot:lots)record(lot.auction,true,lot.item,lot.quantity,lot.amount,lot.time);
            events.clear();started=-1;
            for(var ledger:List.of(bazaar,auctions)){
                ledger.item="";ledger.stage="";ledger.done=ledger.total=0;
            }
        }finally{onTrade=listener;}
    }
    synchronized List<Trade> stock(){
        var result=new java.util.ArrayList<Trade>();
        for(boolean ah:new boolean[]{false,true}){
            (ah?auctions:bazaar).stock.forEach((name,p)->{
                for(var lot:p.lots)result.add(new Trade(ah,true,name,lot.quantity,lot.cost,0));
            });
        }
        return result;
    }
    double unitCost(String item,int volume){
        Position p=bazaar.stock.get(item);
        if(p==null || volume<=0 || p.bought-p.sold<volume)return -1;
        int left=volume;double cost=0;
        for(var lot:p.lots){
            int used=Math.min(left,lot.quantity);
            cost+=lot.cost*used/lot.quantity;left-=used;
            if(left==0)break;
        }
        return cost/volume;
    }

    /** Fraction applied to gross instant sales only. Claimed proceeds are already net. */
    public synchronized void setBazaarTax(double fraction) {
        if (Double.isFinite(fraction) && fraction >= 0 && fraction < 1) tax = fraction;
    }

    public synchronized void reset() {
        if(onReset!=null)onReset.run();
        started = -1;
        orders.clear();
        recentlySeen.clear();
        events.clear();
        current = bazaar = new Ledger();
        auctions = new Ledger();
    }

    /** Unknown messages, sell notifications and unclaimed fills carry no cash flow. */
    public synchronized void accept(String message, long nowMillis) {
        if (message == null || message.length() > 1024 || nowMillis < 0) return;
        String text = WHITESPACE.matcher(COLORS.matcher(message).replaceAll("").replace('\u00a0', ' '))
            .replaceAll(" ").strip();
        if (!(text.startsWith("[Bazaar] ") || text.startsWith("You purchased ")
            || text.startsWith("You collected ") || text.startsWith("[Auction] "))) return;
        // A client may forward the same packet twice within a tick. A longer cooldown
        // would swallow legitimate repeated purchases at the same price.
        Long previous = recentlySeen.get(text);
        if (previous != null && nowMillis >= previous && nowMillis - previous < 100) return;
        recentlySeen.put(text, nowMillis);
        if (recentlySeen.size() > 64) recentlySeen.pollFirstEntry();

        Matcher match = INSTANT.matcher(text);
        if (match.matches()) {
            boolean buy = match.group(1).equals("Bought");
            record(false, buy, match.group(3), quantity(match.group(2)),
                coins(match.group(4)) * (buy ? 1 : 1 - tax), nowMillis);
            return;
        }
        match = CLAIM_SELL.matcher(text);
        if (match.matches()) {
            record(false, false, match.group(3), quantity(match.group(2)), coins(match.group(1)), nowMillis);
            return;
        }
        match = CLAIM_BUY.matcher(text);
        if (match.matches()) {
            String item = match.group(2);
            int count = quantity(match.group(1));
            if (record(false, true, item, count, coins(match.group(3)), nowMillis)) {
                Pending order = orders.get(item);
                if (order != null && order != AMBIGUOUS) {
                    long claimed = (long) count + order.claimed;
                    if (claimed >= order.quantity) orders.remove(item);
                    else orders.put(item, new Pending(order.quantity, order.cost, (int) claimed));
                    if (claimed <= order.quantity) {
                        bazaar.done = (int) claimed;
                        bazaar.total = order.quantity;
                    }
                }
            }
            return;
        }
        match = BUY_ORDER.matcher(text);
        if (match.matches()) {
            int count = quantity(match.group(1));
            double cost = coins(match.group(3));
            if (count > 0 && validAmount(cost) && (orders.size() < 64 || orders.containsKey(match.group(2)))) {
                orders.merge(match.group(2), new Pending(count, cost, 0), (a, b) -> AMBIGUOUS);
            }
            return;
        }
        match = SELL_OFFER.matcher(text);
        if (match.matches()) {
            String item = match.group(2);
            Position position = bazaar.stock.get(item);
            int count = quantity(match.group(1));
            if (position != null && count > 0 && count <= position.bought - position.sold) showSale(item);
            return;
        }
        if (text.startsWith("[Bazaar] Cancelled!") && text.contains("Buy Order")) {
            // The refund notice can omit the item name. Never guess which order it was.
            orders.clear();
            return;
        }
        match = FLIP.matcher(text);
        if (match.matches()) {
            String item = match.group(2);
            Pending order = orders.remove(item);
            int count = quantity(match.group(1));
            // The number in the notification is expected profit, not a sale.
            if (order != null && order.claimed == 0 && order.quantity == count
                    && record(false, true, item, count, order.cost, nowMillis)) {
                showSale(item);
            }
            return;
        }
        match = BIN.matcher(text);
        if (match.matches()) {
            record(true, true, match.group(1), 1, coins(match.group(2)), nowMillis);
            return;
        }
        match = COLLECT.matcher(text);
        if (match.matches()) {
            // A BIN lot may contain a stack. Treat the entire named lot as one item.
            record(true, false, match.group(2), 1, coins(match.group(1)), nowMillis);
        }
    }

    // Display the full tracked position even when it is split across several offers.
    private void showSale(String item) {
        Position position = bazaar.stock.get(item);
        current = bazaar;
        bazaar.item = item;
        bazaar.stage = "Продано";
        bazaar.done = position.sold;
        bazaar.total = position.bought;
    }

    /**
     * Record a missing fill manually using its total purchase cost or net proceeds.
     * AH listing costs are not present in the collection message. Include them in
     * manually recorded trade costs when available.
     */
    public synchronized boolean record(boolean auction, boolean purchase, String item, int quantity,
                                       double amount, long nowMillis) {
        if (item == null || item.isBlank() || item.length() > 128 || item.chars().anyMatch(Character::isISOControl)
            || quantity <= 0 || !validAmount(amount) || nowMillis < 0) return false;
        item = item.strip();
        Ledger ledger = auction ? auctions : bazaar;
        Position position = ledger.stock.get(item);
        if (purchase && position != null && quantity > Integer.MAX_VALUE - position.bought) return false;
        if (started < 0) started = nowMillis;
        String detail = "";
        if (purchase) {
            if (position == null) {
                position = new Position();
                ledger.stock.put(item, position);
            }
            position.lots.addLast(new Lot(quantity, amount));
            position.bought += quantity;
            ledger.invested += amount;
            ledger.done = position.bought;
            ledger.total = position.bought;
        } else {
            int remaining = quantity;
            double cost = 0;
            while (position != null && remaining > 0 && !position.lots.isEmpty()) {
                Lot oldest = position.lots.removeFirst();
                int used = Math.min(remaining, oldest.quantity);
                double consumed = oldest.cost * ((double) used / oldest.quantity);
                if (used < oldest.quantity) {
                    position.lots.addFirst(new Lot(oldest.quantity - used, oldest.cost - consumed));
                }
                remaining -= used;
                cost += consumed;
                position.sold += used;
            }
            // Do not treat sales of goods acquired outside the session as pure profit.
            double realized = amount * ((double) (quantity - remaining) / quantity) - cost;
            ledger.profit += realized;
            ledger.invested = Math.max(0, ledger.invested - cost);
            if (position != null && position.lots.isEmpty()) {
                ledger.completed++;
                ledger.stock.remove(item);
                if (ledger.stock.isEmpty()) ledger.invested = 0;
            }
            ledger.done = position == null ? quantity : position.sold;
            ledger.total = position == null ? quantity : position.bought;
            if (remaining > 0) detail = " · без цены покупки ×" + remaining;
            if (remaining < quantity) detail += String.format(Locale.ROOT, " · %+.2f", realized);
        }
        current = ledger;
        ledger.item = item;
        ledger.stage = purchase ? "Куплено" : "Продано";
        String line = String.format(Locale.ROOT, "%s · %s ×%d %s · %.2f%s",
            auction ? "AH" : "BZ", ledger.stage, quantity, item, amount, detail);
        events.addFirst(new Entry(auction, line));
        if (events.size() > 200) events.removeLast();
        if(onTrade!=null)onTrade.accept(new Trade(auction,purchase,item,quantity,amount,nowMillis));
        return true;
    }

    public record Holding(String name, int bought, int sold, double cost) {}

    /** Only purchased inventory still held. This is not a server-side open-order count. */
    public synchronized List<Holding> holdings(boolean auction) {
        Ledger ledger = auction ? auctions : bazaar;
        return ledger.stock.entrySet().stream().map(e -> {
            Position p = e.getValue();
            return new Holding(e.getKey(), p.bought, p.sold,
                p.lots.stream().mapToDouble(Lot::cost).sum());
        }).sorted(java.util.Comparator.comparingDouble(Holding::cost).reversed()
            .thenComparing(Holding::name)).toList();
    }

    public synchronized List<String> history() {
        return events.stream().map(Entry::text).toList();
    }

    public synchronized List<String> history(boolean auction) {
        return events.stream().filter(e -> e.auction == auction).map(Entry::text).toList();
    }

    public synchronized Snapshot snapshot(long nowMillis) {
        return new Snapshot(seconds(nowMillis), bazaar.profit + auctions.profit,
            bazaar.invested + auctions.invested, bazaar.completed + auctions.completed,
            current.item, current.stage, current.done, current.total);
    }

    public synchronized Snapshot snapshot(boolean auction, long nowMillis) {
        Ledger ledger = auction ? auctions : bazaar;
        return new Snapshot(seconds(nowMillis), ledger.profit, ledger.invested, ledger.completed,
            ledger.item, ledger.stage, ledger.done, ledger.total);
    }

    private long seconds(long nowMillis) {
        return started < 0 || nowMillis <= started ? 0 : (nowMillis - started) / 1000;
    }

    private static boolean validAmount(double amount) {
        return Double.isFinite(amount) && amount > 0 && amount < 1e15;
    }

    private static int quantity(String text) {
        try {
            return Integer.parseInt(text.replace(",", ""));
        } catch (NumberFormatException ignored) {
            return 0;
        }
    }

    private static double coins(String value) {
        double factor = switch (value.charAt(value.length() - 1)) {
            case 'k', 'K' -> 1e3;
            case 'm', 'M' -> 1e6;
            case 'b', 'B' -> 1e9;
            default -> 1;
        };
        String number = factor == 1 ? value : value.substring(0, value.length() - 1);
        return Double.parseDouble(number.replace(",", "")) * factor;
    }
}
