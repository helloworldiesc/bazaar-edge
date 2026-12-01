package dev.bazaaredge;

import dev.bazaaredge.engine.Finder;
import dev.bazaaredge.engine.Flip;
import dev.bazaaredge.engine.Market;
import dev.bazaaredge.engine.Planner;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Fetches bazaar data on a background thread, keeps the history, and works out the plan. The game thread only ever
 * reads the finished {@link Snapshot}, so nothing here can stutter the game.
 */
public final class Poller {

    public record Snapshot(Market market, Finder finder, Planner.Plan plan, long madeAt) {}

    private static final ScheduledExecutorService EXEC = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "BazaarEdge poller");
        t.setDaemon(true);
        return t;
    });

    private static volatile Snapshot snapshot;
    private static volatile Map<String, Market.ItemInfo> items = Map.of();
    private static volatile Map<String, String> idByName = Map.of();
    private static volatile String lastError;
    private static long itemsFetchedAt;
    private static long lastHistorySave = System.currentTimeMillis();

    // what the game thread knows about you, read by the planner
    public static volatile int slotsUsed = 0;
    public static volatile Set<String> orderedIds = Set.of();

    public static Snapshot snapshot() { return snapshot; }
    public static String lastError() { return lastError; }

    public static void start() {
        EXEC.scheduleWithFixedDelay(Poller::poll, 0, Math.max(10, Store.prefs.refreshSeconds), TimeUnit.SECONDS);
    }

    /** Re-plan right away with the newest data (after your purse or orders change). */
    public static void replan() {
        EXEC.execute(() -> {
            Snapshot s = snapshot;
            if (s != null) plan(s.market());
        });
    }

    public static void shutdown() {
        EXEC.shutdownNow();
        Store.saveHistory();
    }

    private static void poll() {
        try {
            long now = System.currentTimeMillis();
            if (now - itemsFetchedAt > 6 * 3600_000L) {
                Map<String, Market.ItemInfo> it = Market.fetchItems();
                Map<String, String> byName = new HashMap<>();
                for (Market.ItemInfo i : it.values()) byName.putIfAbsent(nameKey(i.name()), i.id());
                items = it;
                idByName = byName;
                itemsFetchedAt = now;
            }
            Market m = Market.fetch();
            Store.history.add(m);
            plan(m);
            lastError = null;
            if (now - lastHistorySave > 10 * 60_000L) {
                Store.saveHistory();
                lastHistorySave = now;
            }
        } catch (Throwable t) {
            lastError = t.getClass().getSimpleName() + ": " + t.getMessage();
            BazaarEdge.LOG.warn("Bazaar refresh failed: {}", lastError);
        }
    }

    private static void plan(Market m) {
        Store.settings.npcCoinsLeftToday = dev.bazaaredge.game.Limit.npcLeft();
        double cap = Store.settings.itemCapPercent;
        Store.settings.itemCapCoins = cap <= 0 ? Double.MAX_VALUE
                : cap / 100 * (Math.max(0, Store.settings.purse) + dev.bazaaredge.game.Profit.inOrders());
        Finder f = new Finder(Store.settings, m, Store.history, items, Tracker.LEARNED);
        int free = Math.max(0, Store.settings.orderSlots - slotsUsed);
        // slots, not coins, are the limit: don't spend one of the last few on a small order. A quarter of an even share
        // of your coins per slot, never more than you have free (so a flip is still possible)
        Store.settings.slotMinOrder = 0; // scaling the minimum with your coins pushed plans into huge orders that didn't fill
        Planner.Plan p = Planner.plan(f, Store.settings, free, Store.settings.purse, orderedIds);
        snapshot = new Snapshot(m, f, p, System.currentTimeMillis());
        dev.bazaaredge.game.Orders.refreshIds();
    }

    // ------------------------------------------------------------------ names

    /** Order-free name key, so "Shard Komodo Dragon" and "Komodo Dragon Shard" compare equal (see Names). */
    public static String nameKey(String s) {
        return dev.bazaaredge.engine.Names.signature(s);
    }

    private static volatile Map<String, java.util.List<String>> productsByKey = Map.of();
    private static int productsIndexed = -1;

    /** Index of bazaar products by name key; rebuilt when the product list changes. */
    private static Map<String, java.util.List<String>> productIndex() {
        Snapshot s = snapshot;
        if (s == null) return Map.of();
        if (s.market().products.size() != productsIndexed) {
            Map<String, java.util.List<String>> m = new HashMap<>();
            for (String pid : s.market().products.keySet())
                m.computeIfAbsent(nameKey(s.finder().name(pid)), k -> new java.util.ArrayList<>()).add(pid);
            productsByKey = m;
            productsIndexed = s.market().products.size();
        }
        return productsByKey;
    }

    /**
     * You just ordered something under a name nothing matches, on the page this flip led you to: that's what the game
     * calls it. Without this the order isn't recognised, and the same flip is suggested over and over.
     */
    public static String learnName(String shown, Flip flip, double price) {
        Snapshot s = snapshot;
        Market.Product p = s == null || flip == null ? null : s.market().products.get(flip.id());
        if (p == null || idForName(shown) != null) return null;
        // the same words plus some (that's how it was found in the menu), at about this product's price
        java.util.Set<String> need = new java.util.HashSet<>(java.util.Arrays.asList(nameKey(flip.name()).split(" ")));
        java.util.Set<String> have = new java.util.HashSet<>(java.util.Arrays.asList(nameKey(shown).split(" ")));
        if (!have.containsAll(need) || Math.abs(price - p.topBid()) > p.topBid() * 0.02) return null;
        dev.bazaaredge.engine.Names.seen(flip.id(), shown);
        Store.prefs.namesSeen.put(flip.id(), shown);
        Store.saveSettings();
        productsIndexed = -1;
        BazaarEdge.LOG.info("[names] {} is called {} in game", flip.id(), shown);
        return flip.id();
    }

    /** Bazaar product ID for a name as shown in game ("Komodo Dragon Shard" -> SHARD_KOMODO_DRAGON), or null. */
    public static String idForName(String shown) {
        Snapshot s = snapshot;
        if (s == null) return null;
        java.util.List<String> hits = productIndex().get(nameKey(shown));
        if (hits != null && !hits.isEmpty()) {
            if (hits.size() == 1) return hits.get(0);
            // two products share a name (an old one Hypixel retired and its replacement): prefer the exact wording,
            // then the one that's actually traded
            String exact = dev.bazaaredge.engine.Text.key(shown);
            String best = null;
            double bestVol = -1;
            boolean bestExact = false;
            for (String pid : hits) {
                boolean ex = dev.bazaaredge.engine.Text.key(s.finder().name(pid)).equals(exact);
                Market.Product p = s.market().products.get(pid);
                double vol = p == null ? 0 : p.instaBuysWeek() + p.instaSellsWeek();
                if (best == null || (ex && !bestExact) || (ex == bestExact && vol > bestVol)) { best = pid; bestVol = vol; bestExact = ex; }
            }
            return best;
        }
        String id = idByName.get(nameKey(shown));
        if (id != null && s.market().products.containsKey(id)) return id;
        String guess = dev.bazaaredge.engine.Text.key(shown).toUpperCase(Locale.ROOT).replaceAll("[^A-Z0-9]+", "_");
        return s.market().products.containsKey(guess) ? guess : null;
    }

    /** What an NPC pays for one of these, or 0 (NPC flips off, no NPC price, or today's NPC limit used up). */
    public static double npcPrice(String id) {
        Snapshot s = snapshot;
        double npc = s == null || !Store.settings.npcFlips ? 0 : s.finder().npcPrice(id);
        return npc > 0 && dev.bazaaredge.game.Limit.npcLeft() >= npc ? npc : 0;
    }

    /** The most one of these sells for after tax: a sell offer just under the best one, or an NPC. */
    public static double sellNow(Market.Product p) {
        double offer = p.topAsk() > 0 ? (p.topAsk() - 0.1) * (1 - Store.settings.tax()) : 0;
        return Math.max(offer, npcPrice(p.id()));
    }

    /** An NPC pays more for it than the bazaar does. */
    public static boolean npcBetter(String id) {
        Snapshot s = snapshot;
        Market.Product p = s == null || id == null ? null : s.market().products.get(id);
        double npc = npcPrice(id);
        return p != null && npc > 0 && npc >= sellNow(p) && npc > p.topBid();
    }

    /** The live flip for one item, if the engine still likes it. */
    public static Flip liveFlip(String id) { return liveFlip(id, 0); }

    /** The same for an order that's already up: {@code inOrder} coins are in it, so they count as yours to spend on it. */
    public static Flip liveFlip(String id, double inOrder) {
        Snapshot s = snapshot;
        if (s == null || id == null) return null;
        Market.Product p = s.market().products.get(id);
        if (p == null) return null;
        return s.finder().bestFlip(p, Math.max(Store.settings.purse + inOrder, 1));
    }
}
