package dev.bazaaredge;

import dev.bazaaredge.game.Fx;
import dev.bazaaredge.game.Guide;
import dev.bazaaredge.game.Orders;
import dev.bazaaredge.game.Profit;
import dev.bazaaredge.game.Session;

import java.util.Map;

/**
 * What one core hands to the next on a live update, as plain strings (the two cores have different classes, so only
 * plain data can cross). Settings, profit history and price history are on disk already; this is the in-memory rest.
 */
final class Carry {
    private Carry() {}

    static void save(Map<String, String> out) {
        out.put("session.active", String.valueOf(Session.active()));
        out.put("cashout", String.valueOf(dev.bazaaredge.game.CashOut.on()));
        dev.bazaaredge.game.LossGuard.export(out);
        Tracker.exportSession(out);
        Guide.export(out);
        Orders.export(out);
        Profit.export(out);
        dev.bazaaredge.game.Flippers.export(out);
        out.put("fx.streak", String.valueOf(Fx.streak()));
    }

    static void restore(Map<String, String> in) {
        if (in == null || in.isEmpty()) return;
        try {
            Tracker.importSession(in);
            Guide.restore(in);
            Orders.restore(in);
            Profit.restore(in);
            dev.bazaaredge.game.Flippers.restore(in);
            Fx.setStreak(Integer.parseInt(in.getOrDefault("fx.streak", "0")));
            dev.bazaaredge.game.LossGuard.restore(in);
            dev.bazaaredge.game.CashOut.restore(Boolean.parseBoolean(in.getOrDefault("cashout", "false")));
            Session.restore(Boolean.parseBoolean(in.getOrDefault("session.active", "false")));
        } catch (Exception e) {
            BazaarEdge.LOG.warn("Couldn't take over the previous state fully", e);
        }
    }
}
