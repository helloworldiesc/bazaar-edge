package dev.bazaaredge.game;

import dev.bazaaredge.Poller;
import dev.bazaaredge.Store;
import dev.bazaaredge.engine.Text;

/**
 * Selling everything and buying nothing: the guide has you cancel your buy orders, list what you hold and keep the sell
 * offers on top until they're gone. For when you're about to leave, so nothing fills while nobody's watching.
 */
public final class CashOut {
    private CashOut() {}

    private static boolean on, done;

    public static boolean on() { return on; }

    public static void start() {
        if (on) return;
        on = true;
        done = false;
        Session.start();
        Fx.info("Cashing out: no more buying");
        Poller.replan();
    }

    public static void stop() {
        if (!on) return;
        on = false;
        Fx.info("Buying again");
        Poller.replan();
    }

    public static void toggle() { if (on) stop(); else start(); }

    /** Nothing open and nothing left to list. */
    static void finished() {
        if (done) return;
        done = true;
        Fx.info("Cashed out: " + Text.coins(Store.settings.purse) + " in your purse");
    }

    /** Something came up again (an order filled, a cancel gave items back). */
    static void working() { done = false; }

    /** {open buy orders, coins in them}. */
    public static double[] openBuys() {
        double n = 0, coins = 0;
        for (Orders.Order o : Orders.mine()) if (o.side == Orders.Side.BUY && !o.full()) {
            n++;
            if (!Double.isNaN(o.price)) coins += Math.max(0, o.amount - Math.max(0, o.filled)) * o.price;
        }
        return new double[]{n, coins};
    }

    /** What your open sell offers bring when they sell, after tax. */
    static double offersWorth() {
        double v = 0;
        for (Orders.Order o : Orders.mine()) if (o.side == Orders.Side.SELL && !Double.isNaN(o.price))
            v += Math.max(0, o.amount - Math.max(0, o.filled)) * o.price * (1 - Store.settings.tax());
        return v;
    }

    /** After a live update: carries on. */
    public static void restore(boolean was) { on = was; }
}
