package dev.bazaaredge.game;

import dev.bazaaredge.Poller;
import dev.bazaaredge.engine.Market;
import dev.bazaaredge.engine.Text;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Your open bazaar orders, read from the Manage Orders menu each time you open it, and kept up to date from chat
 * messages in between.
 */
public final class Orders {

    public enum Side { BUY, SELL }

    public static final class Order {
        public final Side side;
        public final String name;
        public String id;  // filled in once bazaar data is in (see refreshIds)
        public final long amount;
        public long filled;
        public final double price;
        public boolean claimable;
        public int slotIndex = -1;  // where it sits in the orders menu, when that's open
        /** Yours (true) or a co-op member's. Only yours use your order slots. */
        public boolean mine = true;
        /** Who placed it (from the menu), or null. */
        public String by;
        /** Hypixel said right after placing that this order isn't at the best price. */
        public boolean behind = false;
        /** Behind because someone matched your price (rather than beat it). */
        public boolean matched = false;
        /**
         * What's waiting to claim, from the menu's "You have ... to claim" line: coins (after tax) for a sell offer,
         * items for a buy order. NaN when the menu doesn't say. "Filled" counts everything since the order went up,
         * including what you already claimed, so it overstates a partly claimed order.
         */
        public double waiting = Double.NaN;

        /** Units waiting to claim: from the menu's line when it has one, otherwise everything filled. */
        public long waitingUnits(double tax) {
            if (!Double.isNaN(waiting)) {
                if (side == Side.BUY) return Math.round(waiting);
                if (!Double.isNaN(price) && price > 0) return Math.max(1, Math.round(waiting / (price * (1 - tax))));
            }
            return Math.max(filled, 1);
        }

        Order(Side side, String name, long amount, long filled, double price, boolean claimable) {
            this.side = side;
            this.name = name;
            this.id = Poller.idForName(name);
            this.amount = amount;
            this.filled = filled;
            this.price = price;
            this.claimable = claimable;
        }

        public boolean full() { return amount > 0 && filled >= amount; }

        /** True when someone is now ahead of you in line, going by the latest bazaar data. */
        public boolean undercut() {
            Poller.Snapshot s = Poller.snapshot();
            if (behind && !full()) return true;
            if (s == null || id == null || full()) return false;
            Market.Product p = s.market().products.get(id);
            if (p == null) return false;
            return side == Side.BUY ? p.topBid() > price + 0.05 : (p.topAsk() > 0 && p.topAsk() < price - 0.05);
        }
    }

    private static final Pattern NAME = Pattern.compile("^(BUY|SELL) (.+)$");
    private static final Pattern AMOUNT = Pattern.compile("(?:Order|Offer) amount: ([\\d,]+)x");
    private static final Pattern FILLED = Pattern.compile("Filled: ([\\d,.k]+)/([\\d,.k]+)");
    private static final Pattern PRICE = Pattern.compile("Price per unit: ([\\d,.]+) coins");
    private static final Pattern BY = Pattern.compile("By: (?:\\[[^]]+] )?(\\S+)");
    private static final Pattern WAITING = Pattern.compile("You have ([\\d,.]+[kKmM]?) (coins?|items?) to claim");
    private static boolean loggedLore;

    /** Your orders only (co-op members' orders don't use your slots, and their profit isn't yours). */
    public static List<Order> mine() {
        List<Order> l = new ArrayList<>();
        for (Order o : known) if (o.mine) l.add(o);
        return l;
    }

    /** The orders the guide looks after: yours, plus your co-op's when that's on (Settings > Orders). */
    public static List<Order> managed() {
        return dev.bazaaredge.Store.prefs.manageCoop ? known : mine();
    }

    private static String me() {
        net.minecraft.client.Minecraft mc = net.minecraft.client.Minecraft.getInstance();
        return mc.player == null ? "" : mc.player.getScoreboardName();
    }

    private static volatile List<Order> known = List.of();
    private static volatile boolean seen = false;
    private static volatile long readAt = 0;
    private static volatile boolean limitHit = false;

    /** Hypixel said you're at your order limit, and no order has been claimed or cancelled since. */
    public static boolean limitHit() { return limitHit; }

    /** Minutes since you last opened Manage Orders (huge if never). */
    public static double minutesSinceRead() { return readAt == 0 ? 1e9 : (System.currentTimeMillis() - readAt) / 60000.0; }

    public static List<Order> known() { return known; }
    public static boolean seen() { return seen; }

    /** Orders restored before the first bazaar data arrived have no product ID yet: fill them in. */
    public static void refreshIds() {
        boolean changed = false;
        for (Order o : known) if (o.id == null) { o.id = Poller.idForName(o.name); changed |= o.id != null; }
        if (!changed) return;
        Set<String> ids = new HashSet<>();
        for (Order o : known) if (o.id != null) ids.add(o.id);
        Poller.orderedIds = Set.copyOf(ids);
    }

    /** Reads the orders menu. Call whenever it's open; cheap. */
    public static void read(Menu m) {
        List<Order> out = new ArrayList<>();
        for (Menu.SlotText s : m.slots) {
            Matcher n = NAME.matcher(s.name());
            if (!n.matches()) continue;
            Side side = n.group(1).equals("BUY") ? Side.BUY : Side.SELL;
            long amount = 0, filled = 0;
            double price = Double.NaN;
            boolean claim = false;
            String by = null;
            double waiting = Double.NaN;
            for (String line : s.lore()) {
                Matcher w = WAITING.matcher(line);
                if (w.find()) waiting = Text.parseNumber(w.group(1));
                Matcher who = BY.matcher(line);
                if (who.find()) by = who.group(1);
                Matcher a = AMOUNT.matcher(line);
                if (a.find()) amount = (long) Text.parseNumber(a.group(1));
                Matcher f = FILLED.matcher(line);
                if (f.find()) filled = (long) Text.parseNumber(f.group(1));
                Matcher p = PRICE.matcher(line);
                if (p.find()) price = Text.parseNumber(p.group(1));
                String l = line.toLowerCase(Locale.ROOT);
                if (l.contains("to claim") || l.contains("click to claim")) claim = true;
            }
            Order o = new Order(side, n.group(2).trim(), amount, filled, price, claim);
            o.slotIndex = s.index();
            o.waiting = waiting;
            if (claim && Double.isNaN(waiting) && !loggedLore) {
                // the menu didn't say how much is waiting: log its lines once so the wording can be matched
                loggedLore = true;
                dev.bazaaredge.BazaarEdge.LOG.info("[orders] no waiting amount in: " + String.join(" | ", s.lore()));
            }
            o.mine = by == null || by.equalsIgnoreCase(me());
            o.by = by;
            out.add(o);
        }
        for (Order o : out) {
            for (Order prev : known) {
                if (prev.behind && prev.side == o.side && prev.name.equals(o.name) && prev.amount == o.amount
                        && (Double.isNaN(prev.price) || Math.abs(prev.price - o.price) < 0.05)) {
                    o.behind = true;
                    o.matched = prev.matched;
                }
            }
        }
        boolean changed = !sameShape(out, known);
        known = List.copyOf(out);
        seen = true;
        readAt = System.currentTimeMillis();
        limitHit = mine().size() >= dev.bazaaredge.Store.settings.orderSlots;
        // you can't have more orders open than your limit, so if you do, the limit setting is too low
        int own = mine().size();
        if (own > dev.bazaaredge.Store.settings.orderSlots) {
            dev.bazaaredge.Store.settings.orderSlots = own;
            dev.bazaaredge.Store.saveSettings();
            changed = true;
        }
        if (changed) publish();
    }

    private static Order lastPlaced;

    /**
     * Another mod (BtrBz) says this order was undercut, or matched (someone else at your exact price, sharing your
     * fills). Either way relisting just ahead wins the fills back.
     */
    public static void markBehind(Side side, String name, long units, boolean matched) {
        String k = Poller.nameKey(name);
        List<Order> same = new ArrayList<>();
        for (Order o : known) if (o.side == side && o.mine && Poller.nameKey(o.name).equals(k) && !o.full()) same.add(o);
        // the message names the order's size ("2x Joydive Shard"): with two orders for one item (say a fresh one that
        // just went ahead of your older one), only that one is behind, never the one now on top
        List<Order> hit = new ArrayList<>();
        for (Order o : same) if (o.amount == units || o.amount - Math.max(0, o.filled) == units) hit.add(o);
        if (hit.isEmpty() && same.size() == 1) hit = same; // sizes don't line up, but it's the only one
        for (Order o : hit) {
            o.behind = true;
            o.matched = matched;
        }
    }

    /** "Your price isn't competitive enough": the order just placed is already behind someone. */
    public static void lastPlacedBehind() {
        if (lastPlaced == null) return;
        lastPlaced.behind = true;
        Fx.info("Not the top price: relist " + lastPlaced.name);
    }

    /** A new order you just placed (from chat), so the plan moves on without reopening the orders menu. */
    private static volatile long addedAt;

    /** When you last placed an order (from chat), or 0. */
    public static long addedAt() { return addedAt; }

    public static void added(Side side, String name, long amount, double price) {
        addedAt = System.currentTimeMillis();
        List<Order> l = new ArrayList<>(known);
        Order o = new Order(side, name, amount, 0, price, false);
        if (o.id == null && side == Side.BUY) o.id = Poller.learnName(name, Guide.buying(), price);
        lastPlaced = o;
        l.add(o);
        known = List.copyOf(l);
        publish();
    }

    /** An order fully claimed or cancelled (from chat). */
    public static void removed(Side side, String name) {
        limitHit = false;
        List<Order> l = new ArrayList<>(known);
        String k = Poller.nameKey(name);
        for (int i = 0; i < l.size(); i++) {
            Order o = l.get(i);
            if (o.side == side && Poller.nameKey(o.name).equals(k)) { l.remove(i); break; }
        }
        known = List.copyOf(l);
        publish();
    }

    /**
     * Hypixel said you're at your order limit. The limit setting is never lowered from this (a misread message once
     * cost free slots); new suggestions just pause until an order is claimed or cancelled.
     */
    public static void limitReached() {
        limitHit = true;
        Fx.info("Hypixel says you're at your order limit");
        Poller.slotsUsed = Math.max(Poller.slotsUsed, dev.bazaaredge.Store.settings.orderSlots);
        Poller.replan();
    }

    /** "You reached your maximum of 14 Bazaar orders!": the real limit, straight from Hypixel. */
    public static void limitIs(int n) {
        if (n < 1 || n > 100) return;
        if (dev.bazaaredge.Store.settings.orderSlots != n) {
            dev.bazaaredge.Store.settings.orderSlots = n;
            dev.bazaaredge.Store.saveSettings();
        }
        limitHit = true;
        Fx.info("Order limit: " + n + " (all in use)");
        Poller.slotsUsed = Math.max(mine().size(), n);
        Poller.replan();
    }

    public static void markFilled(Side side, String name) {
        String k = Poller.nameKey(name);
        for (Order o : known) if (o.side == side && Poller.nameKey(o.name).equals(k)) { o.filled = o.amount; o.claimable = true; }
    }

    private static void publish() {
        Set<String> ids = new HashSet<>();
        for (Order o : known) if (o.id != null) ids.add(o.id);
        Poller.slotsUsed = mine().size();
        Poller.orderedIds = Set.copyOf(ids);
        Poller.replan();
    }

    private static boolean sameShape(List<Order> a, List<Order> b) {
        if (a.size() != b.size()) return false;
        for (int i = 0; i < a.size(); i++) {
            Order x = a.get(i), y = b.get(i);
            if (x.side != y.side || !x.name.equals(y.name) || x.amount != y.amount) return false;
        }
        return true;
    }

    // ---- handing over to the next core on a live update
    public static void export(java.util.Map<String, String> out) {
        StringBuilder b = new StringBuilder();
        for (Order o : known)
            b.append(o.side).append("\u0001").append(o.name).append("\u0001").append(o.amount).append("\u0001").append(o.filled).append("\u0001")
                    .append(o.price).append("\u0001").append(o.claimable).append("\u0001").append(o.mine).append("\u0001").append(o.slotIndex).append("\u0002");
        out.put("orders.known", b.toString());
        out.put("orders.seen", String.valueOf(seen));
    }

    public static void restore(java.util.Map<String, String> in) {
        List<Order> l = new ArrayList<>();
        for (String rec : in.getOrDefault("orders.known", "").split("\u0002")) {
            String[] f = rec.split("\u0001");
            if (f.length < 8) continue;
            Order o = new Order(Side.valueOf(f[0]), f[1], Long.parseLong(f[2]), Long.parseLong(f[3]), Double.parseDouble(f[4]),
                    Boolean.parseBoolean(f[5]));
            o.mine = Boolean.parseBoolean(f[6]);
            o.slotIndex = Integer.parseInt(f[7]);
            l.add(o);
        }
        known = List.copyOf(l);
        seen = Boolean.parseBoolean(in.getOrDefault("orders.seen", "false"));
        publish();
    }
}
