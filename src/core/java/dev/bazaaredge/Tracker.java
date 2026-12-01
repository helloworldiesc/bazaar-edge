package dev.bazaaredge;

import dev.bazaaredge.engine.Finder;
import dev.bazaaredge.engine.Flip;
import dev.bazaaredge.engine.Text;
import dev.bazaaredge.game.Guide;
import dev.bazaaredge.game.Orders;

import java.util.HashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Reads Hypixel's [Bazaar] chat messages to keep score: what you paid, what you got, profit per item, and how long
 * your orders really took to fill compared with what the engine predicted. That last part feeds back into the engine,
 * so its fill-time guesses for the items you actually flip get closer to reality the more you use it.
 */
public final class Tracker {

    /** Saved per item. */
    public static final class ItemBook {
        public long held;             // units bought and not yet sold
        public double heldCost;       // what those units cost
        public double profit;         // realised profit, all time
        public long flips;            // sell claims counted
        public double buyFactor = 1;  // actual / predicted fill time, buy side
        public double sellFactor = 1; // same, sell side
        public String name;           // how the item is called in game (for the stats screen)
        public double spent;          // what the sold units cost (since stats tracking)
        public double revenue;        // what they sold for, after tax (since stats tracking)
        public long unitsSold;
        public double best, worst;    // best / worst single flip (set on the first one)
        public long lastAt;
    }

    /** One line of the money log: B = bought, S = sold (with its profit), U = sold with no known cost. */
    public static final class Entry {
        public long t;
        public String kind;
        public String name;
        public long qty;
        public double coins;   // paid (B) or received after tax (S, U)
        public double cost;    // S: what those units cost
        public double profit;  // S: coins - cost
        public double tax;     // S, U: tax Hypixel took
    }

    public static final class Book {
        public Map<String, ItemBook> items = new HashMap<>();
        public double allTimeProfit;
        public double bestFlip;           // biggest single sale profit
        public double bestPlaceSeconds;   // fastest order placed, from /flip to "Setup!" (0 = none yet)
        public long flips;
        public String bestFlipName;
        public double spent, revenue, taxPaid, lost, untracked; // since stats tracking
        public long losses;
        public long statsSince;
        public java.util.List<Entry> log = new java.util.ArrayList<>();
    }

    /** {@code factor}: the speed correction the prediction already included, so learning measures the real thing. */
    private record Pending(long placedAt, double predictedHours, double factor) {}

    private static Book book = new Book();
    private static double sessionProfit;
    private static long sessionStart = System.currentTimeMillis();
    private static final Map<String, Pending> pending = new HashMap<>(); // "BUY:name" -> when placed

    /**
     * How much slower than predicted your orders really fill, per item. Items you haven't traded yet get the typical
     * correction from the ones you have (your sell offers have been taking far longer than the raw market numbers
     * suggest), so new items aren't planned optimistically. Kept between 1x and 3x.
     */
    public static final Finder.Learned LEARNED = new Finder.Learned() {
        public double buyFactor(String id) { ItemBook b = byId(id); return b == null ? 1 : b.buyFactor; }
        public double sellFactor(String id) { ItemBook b = byId(id); return b == null ? 1 : b.sellFactor; }
    };

    private static double priorBuy = 1, priorSell = 1;
    private static long priorAt = 0;

    /** The median learned correction over the items you've traded (needs 5 of them), or 1. */
    private static synchronized double prior(boolean buy) {
        long now = System.currentTimeMillis();
        if (now - priorAt > 60_000) {
            priorAt = now;
            priorBuy = median(true);
            priorSell = median(false);
        }
        return buy ? priorBuy : priorSell;
    }

    private static double median(boolean buy) {
        java.util.List<Double> v = new java.util.ArrayList<>();
        for (ItemBook b : book.items.values()) {
            double f = buy ? b.buyFactor : b.sellFactor;
            if (f != 1) v.add(f);
        }
        if (v.size() < 5) return 1;
        java.util.Collections.sort(v);
        double m = v.size() % 2 == 1 ? v.get(v.size() / 2) : (v.get(v.size() / 2 - 1) + v.get(v.size() / 2)) / 2;
        return Math.max(1, Math.min(3, m));
    }

    private static synchronized ItemBook byId(String id) {
        ItemBook legacy = book.items.get(id);
        if (legacy != null) return legacy;
        Poller.Snapshot s = Poller.snapshot();
        String name = s != null ? s.finder().name(id) : dev.bazaaredge.engine.Names.display(id);
        return book.items.get("N:" + Poller.nameKey(name));
    }

    public static void load() { book = Store.read("profit.json", Book.class, new Book()); }
    private static void save() { Store.write("profit.json", book); }

    private static final Map<String, java.util.ArrayDeque<Long>> setups = new HashMap<>();
    private static final Map<String, Long> undercutCancel = new HashMap<>(); // cancelled while undercut: the next setup is a relist

    /** An order is being cancelled: remember it if it was undercut, so placing it again counts as chasing the price. */
    private static void noteCancel(Orders.Side side, String name) {
        if (name == null) return;
        String key = Poller.nameKey(name);
        for (Orders.Order o : Orders.mine())
            if (o.side == side && Poller.nameKey(o.name).equals(key) && o.undercut()) {
                undercutCancel.put(side + ":" + key, System.currentTimeMillis());
                return;
            }
    }

    private static void relisted(Orders.Side side, String name) {
        java.util.ArrayDeque<Long> q = setups.computeIfAbsent(side + ":" + Poller.nameKey(name), k -> new java.util.ArrayDeque<>());
        q.addLast(System.currentTimeMillis());
        while (q.size() > 8) q.removeFirst();
    }

    /** How many times you've placed this order in the last {@code minutes} (placing it, then each relist). */
    public static synchronized int placedRecently(Orders.Side side, String name, double minutes) {
        java.util.ArrayDeque<Long> q = setups.get(side + ":" + Poller.nameKey(name));
        if (q == null) return 0;
        long since = System.currentTimeMillis() - (long) (minutes * 60_000);
        int n = 0;
        for (long t : q) if (t >= since) n++;
        return n;
    }

    public static double sessionProfit() { return sessionProfit; }
    public static long sessionStart() { return sessionStart; }
    public static synchronized Book book() { return book; }
    public static synchronized java.util.List<Entry> log() { return java.util.List.copyOf(book.log); }

    /**
     * This session's money, from the log: {sold for, cost of what was sold, tax, spent buying, flips that made money,
     * flips that lost, coins lost on them, sales with no known cost}.
     */
    public static synchronized double[] sessionFlow() {
        double[] r = new double[8];
        for (Entry e : book.log) {
            if (e.t < sessionStart || e.kind == null) continue;
            switch (e.kind) {
                case "S" -> { r[0] += e.coins; r[1] += e.cost; r[2] += e.tax; if (e.profit >= 0) r[4]++; else { r[5]++; r[6] -= e.profit; } }
                case "B" -> r[3] += e.coins;
                case "U" -> { r[7] += e.coins; r[2] += e.tax; }
                default -> {}
            }
        }
        return r;
    }

    private static void log(String kind, String name, long qty, double coins, double cost, double profit, double tax) {
        Entry e = new Entry();
        e.t = System.currentTimeMillis(); e.kind = kind; e.name = name; e.qty = qty;
        e.coins = coins; e.cost = cost; e.profit = profit; e.tax = tax;
        if (book.statsSince == 0) book.statsSince = e.t;
        book.log.add(e);
        while (book.log.size() > 2000) book.log.remove(0);
    }

    private static double taxOn(double afterTax) {
        double r = Store.settings.tax();
        return r >= 1 ? 0 : afterTax * r / (1 - r);
    }
    public static double sessionHours() { return (System.currentTimeMillis() - sessionStart) / 3600_000.0; }

    private static double recentRate = Double.NaN;
    private static long recentAt;
    private static int recentLogSize = -1;

    /**
     * Flip profit per hour from the last hour of sales: profit sold in the last 60 minutes. While the session is
     * under an hour old, its sales over its length. NaN for the first 3 minutes (too short to say).
     * Cached: redone when a sale is logged, or once a second as old sales leave the hour.
     */
    public static synchronized double recentPerHour() {
        long now = System.currentTimeMillis();
        if (book.log.size() == recentLogSize && now - recentAt < 1000) return recentRate;
        long from = Math.max(sessionStart, now - 3600_000L);
        double hrs = (now - from) / 3600_000.0, p = 0;
        if (hrs < 0.05) p = Double.NaN;
        else for (Entry e : book.log) if (e.t >= from && "S".equals(e.kind)) p += e.profit;
        recentRate = hrs < 0.05 ? Double.NaN : p / hrs;
        recentAt = now;
        recentLogSize = book.log.size();
        return recentRate;
    }
    public static double allTimeProfit() { return book.allTimeProfit; }
    public static void resetSession() { sessionProfit = 0; sessionStart = System.currentTimeMillis(); sessionFlips = 0; placeTimes.clear(); }

    // ---- speed: how fast you place orders, how many flips you finish
    private static long placeStart = 0;
    private static int sessionFlips = 0;
    private static final java.util.ArrayDeque<Double> placeTimes = new java.util.ArrayDeque<>();

    /** Starts the placing clock (on /flip, or when you open the planned item's page). */
    public static void startPlacing() { if (placeStart == 0) placeStart = System.currentTimeMillis(); }
    public static int sessionFlips() { return sessionFlips; }
    public static double flipsPerHour() { double h = sessionHours(); return h < 0.05 ? 0 : sessionFlips / h; }
    public static double bestPlaceSeconds() { return book.bestPlaceSeconds; }
    public static double bestFlip() { return book.bestFlip; }
    public static double avgPlaceSeconds() {
        if (placeTimes.isEmpty()) return Double.NaN;
        double sum = 0;
        for (double d : placeTimes) sum += d;
        return sum / placeTimes.size();
    }

    private static void placed() {
        if (placeStart == 0) return;
        double secs = (System.currentTimeMillis() - placeStart) / 1000.0;
        placeStart = 0;
        if (secs > 180) return; // you wandered off; not a real timing
        placeTimes.addLast(secs);
        while (placeTimes.size() > 10) placeTimes.removeFirst();
        boolean best = book.bestPlaceSeconds == 0 || secs < book.bestPlaceSeconds;
        if (best) {
            if (book.bestPlaceSeconds > 0) dev.bazaaredge.game.Fx.info(String.format("Fastest order %.1fs", secs));
            book.bestPlaceSeconds = secs;
            save();
        }
    }

    // Hypixel's wording (colour codes removed). Kept loose on purpose so small wording changes don't break it.
    private static final String N = "([\\d,]+(?:\\.\\d+)?)";
    private static final Pattern SETUP = Pattern.compile("\\[Bazaar\\] (Buy Order Setup!|Sell Offer Setup!) ([\\d,]+)x (.+?) for " + N + " coins");
    private static final Pattern FILLED = Pattern.compile("\\[Bazaar\\] .*?(Buy Order|Sell Offer) for ([\\d,]+)x (.+?) (?:was|has been|got) (?:fully )?filled",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern CLAIM_ITEMS = Pattern.compile("\\[Bazaar\\] Claimed ([\\d,]+)x (.+?) worth " + N + " coins bought for " + N + " each");
    private static final Pattern CLAIM_COINS = Pattern.compile("\\[Bazaar\\] Claimed " + N + " coins from selling ([\\d,]+)x (.+?) at " + N + " each");
    private static final Pattern FLIPPED = Pattern.compile("\\[Bazaar\\] Order Flipped! ([\\d,]+)x (.+?) for " + N + " coins");
    private static final Pattern INSTANT = Pattern.compile("\\[Bazaar\\] (Bought|Sold) ([\\d,]+)x (.+?) for " + N + " coins");
    /** "You sold Raw Cod x64 for 384 Coins!" (to an NPC). */
    private static final Pattern NPC_SOLD = Pattern.compile("^You sold (.+?) x([\\d,]+) for " + N + " Coins?!");
    private static final Pattern STASHED = Pattern.compile("(?:didn't fit in your inventory and were added to your|You have [\\d,]+) (item|material)s? (?:stash|stashed)", Pattern.CASE_INSENSITIVE);
    /** "[BtrBz] Your Sell Offer for 1x Orb of Energy was UNDERCUT by 0.1 coins!" (or MATCHED). */
    private static final Pattern BTRBZ = Pattern.compile("\\[BtrBz\\] Your (Buy Order|Sell Offer) for ([0-9,]+)x (.+?) was (UNDERCUT|MATCHED)",
            Pattern.CASE_INSENSITIVE);
    /** "You must have Catacombs Skill 20!" and similar: an item you can't buy yet. */
    private static final Pattern REQUIRES = Pattern.compile("^You must have (.+?) ?!?(?: \\(\\d+\\))?$");
    /** "You haven't analyzed this mutation!" (Garden mutations): also an item you can't trade yet. */
    private static final Pattern NOT_YET = Pattern.compile("^You haven't ((?:analy[sz]ed|unlocked|discovered|researched) .+?) ?!?(?: \\(\\d+\\))?$");
    private static final Pattern MAX_ORDERS =Pattern.compile("maximum of ([0-9,]+) Bazaar orders", Pattern.CASE_INSENSITIVE);
    private static final Pattern SELL_REFUND = Pattern.compile("Refunded ([0-9,]+)x (.+?) from cancelling Sell Offer");
    private static final Pattern CANCELLED = Pattern.compile("\\[Bazaar\\] Cancelled! Refunded " + N + " coins from cancelling (Buy Order|Sell Offer)");

    /** Called for every game chat line. Returns quietly for anything that isn't a bazaar message. */
    public static synchronized void onChat(String raw) {
        String line = Text.strip(raw);
        Matcher st = STASHED.matcher(line);
        if (st.find()) {
            // "didn't fit ... added to your stash" is about what you just got; "You have N materials stashed away!" is a
            // reminder Hypixel repeats every minute, which only matters right after a claim
            Guide.stashed(st.group(1).toLowerCase(java.util.Locale.ROOT), !line.toLowerCase(java.util.Locale.ROOT).contains("fit"));
            return;
        }
        dev.bazaaredge.game.Cookie.chat(line);
        Matcher npc = NPC_SOLD.matcher(line);
        if (npc.find()) {
            double coins = Text.parseNumber(npc.group(3));
            dev.bazaaredge.game.Limit.npcSold(coins);
            if (Store.settings.npcFlips && Poller.idForName(npc.group(1)) != null && item(npc.group(1)).held > 0)
                sold(npc.group(1), (long) Text.parseNumber(npc.group(2)), coins, false);
            return;
        }
        // BtrBz (another bazaar mod) announces undercuts the moment they happen; use them straight away
        Matcher bz = BTRBZ.matcher(line);
        if (bz.find()) {
            Orders.markBehind(bz.group(1).startsWith("Buy") ? Orders.Side.BUY : Orders.Side.SELL, bz.group(3),
                    (long) Text.parseNumber(bz.group(2)), bz.group(4).equalsIgnoreCase("MATCHED"));
            return;
        }
        Matcher req = REQUIRES.matcher(line);
        if (req.find()) { Guide.requirementBlocked(req.group(1).trim()); return; }
        Matcher not = NOT_YET.matcher(line);
        if (not.find()) {
            // "You haven't analyzed this mutation!" -> needs "the mutation analyzed"
            String what = not.group(1).trim();
            Matcher vo = Pattern.compile("^(\\w+) (?:this|the|that) (.+)$").matcher(what);
            Guide.notYetTradable(vo.find() ?"the " + vo.group(2) + " " + vo.group(1) : what);
            return;
        }
        if (line.startsWith("Order blocked:") && line.contains("sell-offer price")) { Guide.sellGuarded(); return; }
        if (line.startsWith("Order blocked:") && line.toLowerCase(java.util.Locale.ROOT).contains("insta")) { Guide.priceBlocked(); return; }
        if (!line.startsWith("[Bazaar]")) return;
        String low = line.toLowerCase(java.util.Locale.ROOT);
        Matcher max = MAX_ORDERS.matcher(line);
        if (max.find()) { Orders.limitIs(Integer.parseInt(max.group(1))); return; }
        if (low.contains("reached the daily limit")) {
            // "You reached the daily limit in items value that you may sell on the bazaar!"
            Guide.dailyLimit(low.contains("sell"));
            return;
        }
        if (low.contains("on cooldown")) { Guide.cooldown(low.contains("minute") ? 60 : 30); return; }
        if (low.contains("nothing to claim")) { Guide.nothingToClaim(); return; }
        if (low.contains("goods to claim")) { Guide.goodsToClaim(); return; }
        Matcher back = SELL_REFUND.matcher(line);
        if (back.find()) {
            String name = back.group(2);
            noteCancel(Orders.Side.SELL, name);
            Guide.onCancelled(Orders.Side.SELL); // so the guide knows a cancel just happened (relist before the next)
            Orders.removed(Orders.Side.SELL, name);
            Guide.onItemsClaimed(name, (long) Text.parseNumber(back.group(1))); // back in your inventory: sell again
            return;
        }
        if (low.contains("space required") || low.contains("inventory is full") || low.contains("don't have enough space")) { Guide.inventoryFull(); return; }
        if (low.contains("cannot afford") || low.contains("can't afford")) { Guide.cannotAfford(); return; }
        if (low.contains("price doesn't work") || low.contains("price does not work")) { Guide.priceRejected(); return; }
        if (low.contains("way over the best order")) {
            // a refusal: the typed price was far over the live one (the price data lagged a drop)
            dev.bazaaredge.game.Fx.info("Hypixel refused that price: pick one of the menu's price buttons");
            return;
        }
        if (low.contains("isn't competitive") || low.contains("not competitive")) {
            Guide.notCompetitive(); // a refusal: the order wasn't placed
            return;
        }
        if ((low.contains("maximum") || low.contains("order limit") || low.contains("can't have more") || low.contains("cannot have more")
                || low.contains("too many")) && (low.contains("orders") || low.contains("offers"))
                && !low.contains("daily") && !low.contains("coins") && !low.contains("setup!")) {
            Orders.limitReached();
            return;
        }
        Matcher m;
        if ((m = SETUP.matcher(line)).find()) {
            boolean buy = m.group(1).startsWith("Buy");
            long amount = (long) Text.parseNumber(m.group(2));
            String name = m.group(3);
            double total = Text.parseNumber(m.group(4));
            Orders.Side side = buy ? Orders.Side.BUY : Orders.Side.SELL;
            Orders.added(side, name, amount, total / Math.max(1, amount));
            dev.bazaaredge.game.Limit.placed(buy, name, total);
            String id = Poller.idForName(name);
            Flip f = Poller.liveFlip(id);
            double predicted = f == null ? Double.NaN : (buy ? f.buyHours() * amount / Math.max(1, f.qty())
                    : f.sellHours() * amount / Math.max(1, f.qty()));
            pending.put(side + ":" + Poller.nameKey(name), new Pending(System.currentTimeMillis(), predicted,
                    id == null ? 1 : (buy ? LEARNED.buyFactor(id) : LEARNED.sellFactor(id))));
            Long cut = undercutCancel.remove(side + ":" + Poller.nameKey(name));
            if (cut != null && System.currentTimeMillis() - cut < 180_000) relisted(side, name);
            Guide.onOrderPlaced(side, name);
            placed();
        } else if ((m = FILLED.matcher(line)).find()) {
            boolean buy = m.group(1).startsWith("Buy");
            String name = m.group(3);
            Orders.Side side = buy ? Orders.Side.BUY : Orders.Side.SELL;
            Orders.markFilled(side, name);
            learn(side, name);
            dev.bazaaredge.game.Fx.info("Filled: " + name);
        } else if ((m = CLAIM_ITEMS.matcher(line)).find()) {
            long n = (long) Text.parseNumber(m.group(1));
            String name = m.group(2);
            double each = Text.parseNumber(m.group(4));
            ItemBook b = item(name);
            b.held += n;
            b.heldCost += n * each;
            log("B", name, n, n * each, 0, 0, 0);
            dev.bazaaredge.game.Limit.bought(name, n * each);
            Orders.removed(Orders.Side.BUY, name);
            if (!dev.bazaaredge.game.Flair.pop(name, false)) dev.bazaaredge.game.Fx.burst(0xFF8FB8FF);
            Guide.onItemsClaimed(name, n);
            save();
        } else if ((m = CLAIM_COINS.matcher(line)).find()) {
            double coins = Text.parseNumber(m.group(1));
            long n = (long) Text.parseNumber(m.group(2));
            if (Guide.claimingCoop(m.group(3))) {
                // a co-op member's sale: what they paid isn't in your books, so no profit is counted against your stock
                book.untracked += coins;
                book.taxPaid += taxOn(coins);
                log("U", m.group(3), n, coins, 0, 0, taxOn(coins));
                save();
            } else sold(m.group(3), n, coins);
            Orders.removed(Orders.Side.SELL, m.group(3));
        } else if ((m = FLIPPED.matcher(line)).find()) {
            long n = (long) Text.parseNumber(m.group(1));
            String name = m.group(2);
            // a flipped buy order: the items go straight into a sell offer; their cost is what the buy order paid
            Orders.removed(Orders.Side.BUY, name);
            double total = Text.parseNumber(m.group(3));
            Orders.added(Orders.Side.SELL, name, n, total / Math.max(1, n));
            dev.bazaaredge.game.Limit.placed(false, name, total);
            pending.put(Orders.Side.SELL + ":" + Poller.nameKey(name), new Pending(System.currentTimeMillis(), Double.NaN, 1));
            Guide.onOrderPlaced(Orders.Side.SELL, name);
            placed();
        } else if ((m = INSTANT.matcher(line)).find()) {
            long n = (long) Text.parseNumber(m.group(2));
            String name = m.group(3);
            double coins = Text.parseNumber(m.group(4));
            if (m.group(1).equals("Bought")) { ItemBook b = item(name); b.held += n; b.heldCost += coins; log("B", name, n, coins, 0, 0, 0); save(); }
            else sold(name, n, coins);
        } else if ((m = CANCELLED.matcher(line)).find()) {
            // the message doesn't name the item: it's the order you opened to cancel
            noteCancel(m.group(2).startsWith("Buy") ? Orders.Side.BUY : Orders.Side.SELL, Guide.openedName());
            Guide.onCancelled(m.group(2).startsWith("Buy") ? Orders.Side.BUY : Orders.Side.SELL);
            Poller.replan();
        }
    }

    private static void sold(String name, long n, double coins) { sold(name, n, coins, true); }

    /** {@code taxed}: sold on the bazaar (an NPC takes no tax). */
    private static void sold(String name, long n, double coins, boolean taxed) {
        ItemBook b = item(name);
        long matched = Math.min(n, b.held);
        if (matched > 0) {
            double unitCost = b.heldCost / b.held;
            double revenue = coins * matched / n;
            double p = revenue - unitCost * matched;
            b.profit += p;
            book.allTimeProfit += p;
            sessionProfit += p;
            b.held -= matched;
            b.heldCost -= unitCost * matched;
            b.flips++;
            book.flips++;
            sessionFlips++;
            double cost = unitCost * matched, tax = taxed ? taxOn(revenue) : 0;
            b.spent += cost; b.revenue += revenue; b.unitsSold += matched; b.lastAt = System.currentTimeMillis();
            if (b.flips <= 1 || p > b.best) b.best = p;
            if (b.flips <= 1 || p < b.worst) b.worst = p;
            book.spent += cost; book.revenue += revenue; book.taxPaid += tax;
            if (p < 0) { book.lost -= p; book.losses++; }
            log("S", name, matched, revenue, cost, p, tax);
            boolean best = p > book.bestFlip && book.flips > 1;
            if (p > book.bestFlip) { book.bestFlip = p; book.bestFlipName = name; }
            if (!dev.bazaaredge.game.Flair.pop(name, p >= 0)) dev.bazaaredge.game.Fx.burst(p >= 0 ? 0xFF62F28E : 0xFFFF6B6B);
            dev.bazaaredge.game.Fx.profit(name, matched, p, best);
        }
        if (n > matched) {
            // sold more than we saw you buy (bought before tracking, or elsewhere): coins in, but no profit to count
            double coinsU = coins * (n - matched) / n;
            book.untracked += coinsU;
            double taxU = taxed ? taxOn(coinsU) : 0;
            book.taxPaid += taxU;
            log("U", name, n - matched, coinsU, 0, 0, taxU);
        }
        save();
    }

    private static void learn(Orders.Side side, String name) {
        Pending p = pending.remove(side + ":" + Poller.nameKey(name));
        if (p == null || Double.isNaN(p.predictedHours()) || p.predictedHours() <= 0) return;
        double actual = (System.currentTimeMillis() - p.placedAt()) / 3600_000.0;
        // the prediction already had a correction in it: measure against the raw market speed (allowed up to 8x slower)
        double used = p.factor() > 0 ? p.factor() : 1;
        double ratio = Math.max(0.2, Math.min(8, actual / p.predictedHours() * used));
        ItemBook b = item(name);
        if (side == Orders.Side.BUY) b.buyFactor = 0.7 * (b.buyFactor != 1 ? b.buyFactor : used) + 0.3 * ratio;
        else b.sellFactor = 0.7 * (b.sellFactor != 1 ? b.sellFactor : used) + 0.3 * ratio;
        if (side == Orders.Side.BUY ? b.buyFactor == 1 : b.sellFactor == 1) { if (side == Orders.Side.BUY) b.buyFactor = 1.0001; else b.sellFactor = 1.0001; }
        save();
    }

    /**
     * Items are filed by name (order-free key), which works the same whether or not bazaar data has loaded. Older
     * versions filed them by product ID, or by name when prices weren't in yet, so a purchase and its sale could land
     * in different places and the sale showed no profit (and no popup); those entries are merged in on first use.
     */
    private static ItemBook item(String name) {
        String key = "N:" + Poller.nameKey(name);
        ItemBook b = book.items.get(key);
        if (b == null) {
            b = new ItemBook();
            book.items.put(key, b);
        }
        if (!name.equals(Poller.nameKey(name))) b.name = name; // a real in-game name, not a lookup key
        mergeLegacy(b, "NAME:" + Poller.nameKey(name));
        String id = Poller.idForName(name);
        if (id != null) mergeLegacy(b, id);
        return b;
    }

    private static void mergeLegacy(ItemBook into, String oldKey) {
        ItemBook old = book.items.remove(oldKey);
        if (old == null || old == into) return;
        into.held += old.held;
        into.heldCost += old.heldCost;
        into.profit += old.profit;
        into.flips += old.flips;
        if (old.buyFactor != 1) into.buyFactor = old.buyFactor;
        if (old.sellFactor != 1) into.sellFactor = old.sellFactor;
    }

    /** The item's book if it has one, or null (unlike {@link #held}, never starts one). */
    public static synchronized ItemBook peek(String name) { return book.items.get("N:" + Poller.nameKey(name)); }

    public static synchronized ItemBook held(String name) {
        return item(name);
    }

    // ---- handing over to the next core on a live update
    public static void exportSession(java.util.Map<String, String> out) {
        out.put("tracker.sessionProfit", String.valueOf(sessionProfit));
        out.put("tracker.sessionStart", String.valueOf(sessionStart));
        out.put("tracker.sessionFlips", String.valueOf(sessionFlips));
        StringBuilder b = new StringBuilder();
        for (double d : placeTimes) b.append(d).append(',');
        out.put("tracker.placeTimes", b.toString());
    }

    public static void importSession(java.util.Map<String, String> in) {
        sessionProfit = Double.parseDouble(in.getOrDefault("tracker.sessionProfit", "0"));
        sessionStart = Long.parseLong(in.getOrDefault("tracker.sessionStart", String.valueOf(System.currentTimeMillis())));
        sessionFlips = Integer.parseInt(in.getOrDefault("tracker.sessionFlips", "0"));
        placeTimes.clear();
        for (String s : in.getOrDefault("tracker.placeTimes", "").split(",")) if (!s.isEmpty()) placeTimes.add(Double.parseDouble(s));
    }
}
