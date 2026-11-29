package dev.bazaaredge.game;

import dev.bazaaredge.Poller;
import dev.bazaaredge.Store;
import dev.bazaaredge.engine.Text;

import java.util.HashMap;
import java.util.Map;

/**
 * Hypixel's daily bazaar limit: the value of every order you create in a day, about 15b, relists included, reset at
 * 00:00 GMT. Counts what you place, and remembers when Hypixel refuses more.
 */
public final class Limit {
    private Limit() {}

    /** What the wiki gives for buy orders and sell offers together. Only used to show how much is left. */
    private static final double DAILY = 15e9;
    private static final long DAY_MS = 86_400_000L;

    /**
     * Limit saver (settings, off by default): a buy order for an item placed at least twice today is made no bigger than
     * twice the most any of those filled (never under 10m). Big orders that barely fill are what eats the limit: each
     * relist counts their whole value again. Replayed on 29 Nov 2026 that used 11.5b instead of 14.2b, with 96% of the
     * value that filled. Making you wait before relisting instead lost 15-40% of the fills, so it doesn't.
     */
    private static final int JUDGE_AFTER = 2;
    private static final double TIMES_BEST = 2, SMALLEST = 10e6;
    /** Limit saver: the last of the limit is kept for selling what you hold, so no new buy orders past this. */
    private static final double KEEP_FROM = 0.92;

    /** A buy order's record today: how often it was placed, the most one of them filled, what this one filled so far. */
    private static final class Record { int placed; double best, now; }

    /** Hypixel's cap on what NPCs pay you in a day. */
    private static final double NPC_DAILY = 500e6;

    /** You sold something to an NPC. */
    public static synchronized void npcSold(double coins) {
        today().npc += coins;
        Store.write("limit.json", saved);
    }

    public static double npcLeft() { return Math.max(0, NPC_DAILY - today().npc); }

    private static final class Saved { long day; double used, npc; boolean sell, buy; Map<String, Record> buys = new HashMap<>(); }

    private static Saved saved;

    private static synchronized Saved today() {
        if (saved == null) saved = Store.read("limit.json", Saved.class, new Saved());
        if (saved.buys == null) saved.buys = new HashMap<>();
        long day = System.currentTimeMillis() / DAY_MS;
        if (saved.day != day) {
            saved = new Saved();
            saved.day = day;
        }
        return saved;
    }

    /** You placed an order or offer worth this much. */
    public static synchronized void placed(boolean buy, String name, double coins) {
        Saved s = today();
        if (coins > 0 && coins < 1e12) s.used += coins;
        if (buy) {
            Record r = s.buys.computeIfAbsent(Poller.nameKey(name), k -> new Record());
            r.placed++;
            r.now = 0;
        }
        Store.write("limit.json", s);
    }

    /** You claimed items worth this much from a buy order. */
    public static synchronized void bought(String name, double coins) {
        Record r = today().buys.get(Poller.nameKey(name));
        if (r == null) return;
        r.now += coins;
        r.best = Math.max(r.best, r.now);
        Store.write("limit.json", today());
    }

    /** Limit saver: the most coins to put in a buy order for this item, at least one unit of it. */
    public static synchronized double buyCap(String name, double unitPrice) {
        Record r = today().buys.get(Poller.nameKey(name));
        if (!Store.prefs.limitSaver || r == null || r.placed < JUDGE_AFTER) return Double.MAX_VALUE;
        return Math.max(unitPrice * 1.01, Math.max(SMALLEST, TIMES_BEST * r.best));
    }

    /** Limit saver: keeping what's left of the limit for selling. */
    public static boolean savingForSells() { return Store.prefs.limitSaver && !today().sell && today().used >= DAILY * KEEP_FROM; }

    /** Hypixel refused an order because of the limit. */
    public static synchronized void reached(boolean sell) {
        Saved s = today();
        boolean news = sell ? !s.sell : !s.buy;
        if (sell) s.sell = true; else s.buy = true;
        if (!news) return;
        Store.write("limit.json", s);
        Fx.info("Daily " + (sell ? "sell" : "buy") + " limit reached: it resets in " + resetIn());
    }

    /** No more sell offers today. */
    public static boolean noSell() { return today().sell; }

    /** No more buy orders today. */
    public static boolean noBuy() { return today().buy; }

    /** "1h 52m" until 00:00 GMT. */
    public static String resetIn() {
        long left = (DAY_MS - System.currentTimeMillis() % DAY_MS) / 60_000 + 1;
        return left < 60 ? left + "m" : left / 60 + "h " + left % 60 + "m";
    }

    /** For the panel's last line, short enough for its narrowest width; null until it matters. */
    public static String shortNote() {
        Saved s = today();
        String left = resetIn();
        if (s.sell || s.buy) return (s.sell && s.buy ? "Limit" : s.sell ? "Sell limit" : "Buy limit") + " hit, " + left + " left";
        if (savingForSells()) return "Near limit: sells only, " + left;
        return s.used >= DAILY * 0.6 ? String.format("Limit %.1fb/15b, ", s.used / 1e9) + left : null;
    }

    /** The same in full. */
    public static String note() {
        Saved s = today();
        if (s.sell && s.buy) return "Daily limit reached, resets in " + resetIn();
        if (s.sell) return "Daily sell limit reached, resets in " + resetIn();
        if (s.buy) return "Daily buy limit reached, resets in " + resetIn();
        if (savingForSells()) return "Limit nearly used: no new buys, keeping the rest for selling. Resets in " + resetIn();
        return s.used >= DAILY * 0.6 ? "Daily limit " + Text.coins(s.used) + " of 15b, resets in " + resetIn() : null;
    }
}
