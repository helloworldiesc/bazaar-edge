package dev.bazaaredge.game;

import dev.bazaaredge.Poller;
import dev.bazaaredge.Store;
import dev.bazaaredge.engine.Market;
import dev.bazaaredge.engine.Text;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Your inventory (not the hotbar) treated as stock: bazaar items sitting there are coins doing nothing. For each one,
 * the best way out: a sell offer when it's worth an order slot, selling instantly when it isn't, or throwing it away
 * when it's worth next to nothing (the spider eye that got in the way).
 */
public final class Stock {
    private Stock() {}

    public enum Action { OFFER, INSTANT, JUNK }

    /** One kind of item in your inventory and what to do with it. */
    public record Item(String id, String name, long units, double instantValue, double offerValue, Action action,
                       int firstSlot) {
        /** Coins gained by selling with an offer instead of instantly. */
        public double offerGain() { return offerValue - instantValue; }
    }

    /** Below this total value, an item isn't worth a click: throw it away if you need the space. */
    public static final double JUNK_COINS = 2_000;
    /** A sell offer must beat selling instantly by at least this much to be worth an order slot. */
    public static final double OFFER_GAIN = 40_000;

    /** Empty slots in your inventory (not counting the hotbar). */
    public static int freeSlots() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) return 27;
        Inventory inv = mc.player.getInventory();
        int free = 0;
        for (int i = 9; i < 36; i++) if (inv.getItem(i).isEmpty()) free++;
        return free;
    }

    /**
     * The bazaar name of an item: its own name, except an enchanted book, which is named "Enchanted Book" and is sold
     * as the one enchantment its description lists ("Flash I"). A book with several enchantments keeps its own name:
     * the bazaar doesn't take those.
     */
    public static String nameOf(ItemStack st) {
        String name = Text.strip(st.getHoverName().getString());
        if (!name.equals("Enchanted Book")) return name;
        net.minecraft.world.item.component.ItemLore l = st.get(net.minecraft.core.component.DataComponents.LORE);
        if (l == null) return name;
        String found = null;
        for (net.minecraft.network.chat.Component line : l.lines()) {
            for (String part : Text.strip(line.getString()).split(",")) {
                String id = Poller.idForName(part.trim());
                if (id == null || !id.startsWith("ENCHANTMENT_")) continue;
                if (found != null && !found.equalsIgnoreCase(part.trim())) return name; // more than one enchantment
                found = part.trim();
            }
        }
        return found != null ? found : name;
    }

    private static List<Item> scanned = List.of();
    private static Object scannedFor;
    private static int scannedTick = -1;

    /** Bazaar items in your inventory (hotbar excluded), most valuable first. Read once per game tick. */
    public static List<Item> scan() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) return List.of();
        if (scannedFor != mc.player || scannedTick != mc.player.tickCount) {
            scanned = read();
            scannedFor = mc.player;
            scannedTick = mc.player.tickCount;
        }
        return scanned;
    }

    private static List<Item> read() {
        Minecraft mc = Minecraft.getInstance();
        Poller.Snapshot snap = Poller.snapshot();
        List<Item> out = new ArrayList<>();
        if (mc.player == null || snap == null) return out;
        Inventory inv = mc.player.getInventory();
        Map<String, long[]> units = new LinkedHashMap<>();   // id -> {units, first slot}
        Map<String, String> names = new LinkedHashMap<>();
        for (int i = 9; i < 36; i++) {
            ItemStack st = inv.getItem(i);
            if (st.isEmpty()) continue;
            String name = nameOf(st);
            String id = Poller.idForName(name);
            if (id == null) continue; // not a bazaar product (gear, tools...): never touched
            if (Guide.cantTrade(name)) continue; // Hypixel refused it ("You haven't analyzed this mutation!")
            Icons.remember(id, st);
            final int slot = i;
            long[] u = units.computeIfAbsent(id, k -> new long[]{0, slot});
            u[0] += st.getCount();
            names.putIfAbsent(id, name);
        }
        double tax = Store.settings.tax();
        int freeOrderSlots = Store.settings.orderSlots - Orders.mine().size();
        for (Map.Entry<String, long[]> e : units.entrySet()) {
            Market.Product p = snap.market().products.get(e.getKey());
            if (p == null) continue;
            long n = e.getValue()[0];
            double instant = n * p.topBid();
            double offer = p.topAsk() > 0 ? n * (p.topAsk() - 0.1) * (1 - tax) : 0;
            Action a;
            if (instant < JUNK_COINS && offer < JUNK_COINS * 2) a = Action.JUNK;
            else if (offer - instant >= OFFER_GAIN && freeOrderSlots > 0) a = Action.OFFER;
            else a = Action.INSTANT;
            out.add(new Item(e.getKey(), names.get(e.getKey()), n, instant, offer, a, (int) e.getValue()[1]));
        }
        out.sort((x, y) -> Double.compare(Math.max(y.offerValue(), y.instantValue()), Math.max(x.offerValue(), x.instantValue())));
        return out;
    }
}
