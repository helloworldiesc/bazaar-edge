package dev.bazaaredge.game;

import dev.bazaaredge.Poller;
import dev.bazaaredge.Store;
import dev.bazaaredge.Tracker;
import dev.bazaaredge.engine.Market;
import dev.bazaaredge.engine.Text;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Asks before anything is sold at a real loss, instead of quietly listing it (or relisting it lower and lower): sell
 * anyway, or hold it until it's back near what it cost. Until you choose, the guide works on other things.
 */
public final class LossGuard {
    private LossGuard() {}

    /** Selling this now would lose {@code loss} coins: each cost {@code cost} and brings {@code net} after tax. */
    public record Loss(String name, long qty, double loss, double cost, double net) {
        public String amount() { return "-" + Text.coins(loss); }
    }

    /** Losses smaller than both of these aren't worth a question. */
    private static final double MIN_COINS = 250_000, MIN_SHARE = 0.03;
    /** After you said to sell, a price this much lower again is a new question. */
    private static final double WORSE = 0.97;

    private static final Map<String, Double> accepted = new HashMap<>();  // item -> what each brought when you said sell
    private static final Map<String, double[]> live = new HashMap<>();    // item -> {what each brings in the open menu, when}
    private static Map<String, Loss> asking = new LinkedHashMap<>();      // found while working out this step
    private static List<Loss> shownAsking = List.of(), shownHolding = List.of();
    private static final java.util.Set<String> announced = new java.util.HashSet<>();

    /** A new step is being worked out: questions are collected afresh. */
    static void begin() { asking = new LinkedHashMap<>(); }

    /** The step is worked out: what the panel shows until the next one. */
    static void end() {
        shownAsking = List.copyOf(asking.values());
        for (Loss l : shownAsking) if (announced.add(Poller.nameKey(l.name()))) Fx.info("Sell at a loss? " + l.name() + " " + l.amount());
        List<Loss> h = new ArrayList<>();
        for (Map.Entry<String, String> e : new ArrayList<>(Store.prefs.holding.entrySet())) {
            Tracker.ItemBook b = Tracker.peek(e.getValue());
            long n = b == null ? 0 : b.held;
            Loss l = loss(e.getValue(), n);
            if (l != null) h.add(l);
            else if (n <= 0 || Poller.snapshot() != null && knownPrice(e.getValue())) {
                Store.prefs.holding.remove(e.getKey());
                Store.saveSettings();
                if (n > 0) Fx.info(e.getValue() + " is back near its cost");
            }
        }
        shownHolding = List.copyOf(h);
    }

    /** Waiting for your answer. */
    public static List<Loss> asking() { return shownAsking; }

    /** What you chose to hold, and what selling it now would lose. */
    public static List<Loss> holding() { return shownHolding; }

    /** The price in the open sell menu, which the price data can be behind on. */
    static void livePrice(String name, double netEach) {
        live.put(Poller.nameKey(name), new double[]{netEach, System.currentTimeMillis()});
    }

    /** This can't be listed right now: you're holding it, or haven't answered yet. */
    static boolean blocks(String name, long qty) {
        if (!Store.prefs.lossGuard || name == null) return false;
        Loss l = loss(name, qty);
        if (l == null) return false;
        String key = Poller.nameKey(name);
        if (Store.prefs.holding.containsKey(key)) return true;
        Double ok = accepted.get(key);
        if (ok != null && l.net() >= ok * WORSE) return false;
        asking.putIfAbsent(key, l);
        return true;
    }

    /** The loss in selling this many now, or null when there's none worth asking about. */
    static Loss loss(String name, long qty) {
        Tracker.ItemBook b = Tracker.peek(name);
        if (b == null || b.held <= 0) return null;
        double net = netNow(name), cost = b.heldCost / b.held;
        if (Double.isNaN(net)) return null;
        long n = Math.min(Math.max(1, qty), b.held);
        double lost = (cost - net) * n;
        return lost < MIN_COINS || lost < cost * n * MIN_SHARE ? null : new Loss(name, n, lost, cost, net);
    }

    private static boolean knownPrice(String name) { return !Double.isNaN(netNow(name)); }

    private static double netNow(String name) {
        Poller.Snapshot s = Poller.snapshot();
        String id = Poller.idForName(name);
        Market.Product p = s == null || id == null ? null : s.market().products.get(id);
        if (p == null) return Double.NaN;
        double net = Poller.sellNow(p);
        double[] menu = live.get(Poller.nameKey(name));
        // the menu's price counts until bazaar data from after it has come in
        if (menu != null && s.market().lastUpdated <= menu[1]) net = net <= 0 ? menu[0] : Math.min(net, menu[0]);
        return net <= 0 ? Double.NaN : net;
    }

    /** Your answer for one item. */
    public static void choose(Loss l, boolean sell) {
        String key = Poller.nameKey(l.name());
        announced.remove(key);
        if (sell) {
            accepted.put(key, l.net());
            Store.prefs.holding.remove(key);
        } else {
            accepted.remove(key);
            Store.prefs.holding.put(key, l.name());
            Fx.info("Holding " + l.name() + " until it's back near its cost");
        }
        Store.saveSettings();
        Poller.replan();
    }

    /** What to say in a menu that would sell at a loss. */
    static List<String> lines(Loss l) {
        return List.of(l.qty() + "x " + l.name() + " " + l.amount(), "Bought at " + Text.price(l.cost()) + ", brings " + Text.price(l.net()) + " after tax",
                "Choose Sell or Hold on the panel (or /bzedge sell, /bzedge hold)");
    }

    // ---- a live update doesn't ask again
    public static void export(Map<String, String> out) {
        StringBuilder b = new StringBuilder();
        for (Map.Entry<String, Double> e : accepted.entrySet()) b.append(e.getKey()).append('\u0001').append(e.getValue()).append('\u0002');
        out.put("loss.accepted", b.toString());
    }

    public static void restore(Map<String, String> in) {
        for (String rec : in.getOrDefault("loss.accepted", "").split("\u0002")) {
            String[] f = rec.split("\u0001");
            if (f.length == 2) accepted.put(f[0], Double.parseDouble(f[1]));
        }
    }
}
