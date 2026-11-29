package dev.bazaaredge.game;

import dev.bazaaredge.Poller;
import dev.bazaaredge.Store;
import dev.bazaaredge.Tracker;
import dev.bazaaredge.engine.Market;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Pending profit (what your open orders and unsold items would make if they finished at today's prices) and the
 * session graph's history.
 */
public final class Profit {

    /** One point of the graph: minutes into the session, banked profit, banked + pending. */
    public record Point(double minutes, double banked, double withPending) {}

    private static final int MAX_POINTS = 240;
    private static final List<Point> points = new ArrayList<>();
    private static long intervalMs = 30_000;
    private static long lastSample = 0;
    private static long lastRecompute = 0;
    private static double pending = 0;
    private static double inOrders = 0;
    private static volatile List<String[]> breakdown = List.of();

    /** Pending profit per open order, biggest first: {name, signed amount}. */
    public static List<String[]> breakdown() { return breakdown; }

    /** Coins tied up in your open orders (buy orders' cost plus sell offers' value). */
    public static double inOrders() { return inOrders; }
    private static boolean pendingPartial = false;

    public static double pending() { return pending; }
    /** True when some open orders couldn't be valued (no known cost), so pending is a floor. */
    public static boolean pendingPartial() { return pendingPartial; }
    public static synchronized List<Point> points() { return List.copyOf(points); }

    /** Call every tick; does real work about once a second and samples the graph on its interval. */
    public static void tick() {
        long now = System.currentTimeMillis();
        if (now - lastRecompute >= 1000) { lastRecompute = now; recompute(); }
        if (now - lastSample < intervalMs) return;
        lastSample = now;
        recompute();
        synchronized (Profit.class) {
            double banked = Tracker.sessionProfit();
            points.add(new Point(Tracker.sessionHours() * 60, banked, banked + pending));
            if (points.size() > MAX_POINTS) {
                // keep the whole session on the graph: halve the resolution, double the interval
                List<Point> half = new ArrayList<>();
                for (int i = 0; i < points.size(); i += 2) half.add(points.get(i));
                points.clear();
                points.addAll(half);
                intervalMs *= 2;
            }
        }
    }

    public static synchronized void resetSession() {
        points.clear();
        intervalMs = 30_000;
        lastSample = 0;
    }

    private static void recompute() {
        Poller.Snapshot s = Poller.snapshot();
        if (s == null) return;
        double tax = Store.settings.tax();
        double total = 0;
        boolean partial = false;
        Map<String, Long> inSellOffers = new HashMap<>();
        double locked = 0;
        for (Orders.Order o : Orders.mine()) if (!Double.isNaN(o.price)) locked += o.amount * o.price;
        inOrders = locked;

        List<double[]> parts = new ArrayList<>();
        List<String> partNames = new ArrayList<>();
        for (Orders.Order o : Orders.mine()) {
            Market.Product p = o.id == null ? null : s.market().products.get(o.id);
            if (o.side == Orders.Side.BUY) {
                if (p == null || p.topAsk() <= 0 || Double.isNaN(o.price)) { partial = true; continue; }
                double sellNow = (p.topAsk() - 0.1) * (1 - tax);
                total += o.amount * (sellNow - o.price);
                parts.add(new double[]{o.amount * (sellNow - o.price)});
                partNames.add(o.name);
            } else {
                Tracker.ItemBook b = Tracker.held(o.name);
                if (b == null || b.held <= 0 || Double.isNaN(o.price)) { partial = true; continue; }
                double unitCost = b.heldCost / b.held;
                total += o.amount * (o.price * (1 - tax) - unitCost);
                parts.add(new double[]{o.amount * (o.price * (1 - tax) - unitCost)});
                partNames.add(o.name);
                inSellOffers.merge(Poller.nameKey(o.name), o.amount, Long::sum);
            }
        }
        // items you hold (claimed, not yet listed) valued at today's sell price
        for (Map.Entry<String, Long> e : Guide.waitingToSell().entrySet()) {
            String id = Poller.idForName(e.getKey());
            Market.Product p = id == null ? null : s.market().products.get(id);
            Tracker.ItemBook b = Tracker.held(e.getKey());
            long units = e.getValue() - inSellOffers.getOrDefault(e.getKey(), 0L);
            if (units <= 0) continue;
            if (p == null || p.topAsk() <= 0 || b == null || b.held <= 0) { partial = true; continue; }
            total += units * ((p.topAsk() - 0.1) * (1 - tax) - b.heldCost / b.held);
        }
        pending = total;
        pendingPartial = partial;
        List<Integer> order = new ArrayList<>();
        for (int i = 0; i < parts.size(); i++) order.add(i);
        order.sort((a, b) -> Double.compare(Math.abs(parts.get(b)[0]), Math.abs(parts.get(a)[0])));
        List<String[]> bd = new ArrayList<>();
        for (int i : order) bd.add(new String[]{partNames.get(i), (parts.get(i)[0] >= 0 ? "+" : "") + dev.bazaaredge.engine.Text.coins(parts.get(i)[0])});
        breakdown = List.copyOf(bd);
    }

    // ---- handing over to the next core on a live update
    public static synchronized void export(Map<String, String> out) {
        StringBuilder b = new StringBuilder();
        for (Point p : points) b.append(p.minutes()).append(',').append(p.banked()).append(',').append(p.withPending()).append(';');
        out.put("profit.points", b.toString());
        out.put("profit.interval", String.valueOf(intervalMs));
    }

    public static synchronized void restore(Map<String, String> in) {
        points.clear();
        for (String rec : in.getOrDefault("profit.points", "").split(";")) {
            String[] f = rec.split(",");
            if (f.length == 3) points.add(new Point(Double.parseDouble(f[0]), Double.parseDouble(f[1]), Double.parseDouble(f[2])));
        }
        intervalMs = Long.parseLong(in.getOrDefault("profit.interval", "30000"));
        lastSample = System.currentTimeMillis();
    }
}
