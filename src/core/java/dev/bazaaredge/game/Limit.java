package dev.bazaaredge.game;

import dev.bazaaredge.Store;
import dev.bazaaredge.engine.Text;

/**
 * Hypixel's daily bazaar limit: the value of every order you create in a day, about 15b, relists included, reset at
 * 00:00 GMT. Counts what you place, and remembers when Hypixel refuses more.
 */
public final class Limit {
    private Limit() {}

    /** What the wiki gives for buy orders and sell offers together. Only used to show how much is left. */
    private static final double DAILY = 15e9;
    private static final long DAY_MS = 86_400_000L;

    private static final class Saved { long day; double used; boolean sell, buy; }

    private static Saved saved;

    private static synchronized Saved today() {
        if (saved == null) saved = Store.read("limit.json", Saved.class, new Saved());
        long day = System.currentTimeMillis() / DAY_MS;
        if (saved.day != day) {
            saved = new Saved();
            saved.day = day;
        }
        return saved;
    }

    /** You placed an order or offer worth this much. */
    public static synchronized void placed(double coins) {
        Saved s = today();
        if (coins > 0 && coins < 1e12) s.used += coins;
        Store.write("limit.json", s);
    }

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

    public static double used() { return today().used; }

    /** "1h 52m" until 00:00 GMT. */
    public static String resetIn() {
        long left = (DAY_MS - System.currentTimeMillis() % DAY_MS) / 60_000 + 1;
        return left < 60 ? left + "m" : left / 60 + "h " + left % 60 + "m";
    }

    /** For the panel: shown once it matters, else null. */
    public static String note() {
        Saved s = today();
        if (s.sell && s.buy) return "Daily limit reached, resets in " + resetIn();
        if (s.sell) return "Daily sell limit reached, resets in " + resetIn();
        if (s.buy) return "Daily buy limit reached, resets in " + resetIn();
        return s.used >= DAILY * 0.6 ? "Daily limit " + Text.coins(s.used) + " of 15b, resets in " + resetIn() : null;
    }
}
