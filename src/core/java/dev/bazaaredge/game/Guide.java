package dev.bazaaredge.game;

import dev.bazaaredge.Poller;
import dev.bazaaredge.Store;
import dev.bazaaredge.Tracker;
import dev.bazaaredge.engine.Flip;
import dev.bazaaredge.engine.Market;
import dev.bazaaredge.engine.Text;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Decides the one next thing to do and where to click for it. Never clicks or types itself: it only says which slot
 * and what number.
 *
 * Priority, highest first: claim filled orders, sell what you've claimed, fix undercut orders, place the plan's next
 * order.
 */
public final class Guide {

    public enum Tone { NORMAL, GOOD, WARN }

    /** A coloured outline on a slot, with a short reason, for the orders menu. */
    public record Mark(int slotIndex, int color, String label) {}

    /**
     * What to show right now.
     * @param slotIndex  slot to click, or -1
     * @param signValue  what to type if the highlighted button opens a sign, or null
     * @param chatPrefill what the "open /bz" key puts in the chat box
     */
    public record Step(int slotIndex, String headline, List<String> details, Tone tone, String signValue,
                       String signLabel, String chatPrefill, List<Mark> marks) {
        static Step of(String headline, String... details) {
            return new Step(-1, headline, List.of(details), Tone.NORMAL, null, null, "/bz", List.of());
        }
    }

    private static final int RED = 0xFFFF5555, GREEN = 0xFF55FF55, AMBER = 0xFFFFAA00;

    private static String focusId;                                   // the plan pick you're working on
    private static final Set<String> skipped = new HashSet<>();      // picks skipped this session
    private static final Map<String, Long> toSell = new LinkedHashMap<>(); // claimed items waiting to be sold
    private static final Map<String, Long> toSellAt = new java.util.HashMap<>(); // when each was last added

    /**
     * Drops items from the to-sell list that aren't with you any more (listed, sold or moved some other way), so the
     * guide never sends you to sell something you don't have. Items in your stash stay (the stash steps handle them).
     */
    private static void pruneToSell() {
        // stash news goes stale: after 5 minutes (or carried over a live update without a time) it's dropped
        if (stashType != null && System.currentTimeMillis() - stashAt > 300_000) stashType = null;
        if (toSell.isEmpty() || stashType != null) return;
        long now = System.currentTimeMillis();
        java.util.Iterator<Map.Entry<String, Long>> it = toSell.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<String, Long> e = it.next();
            if (now - toSellAt.getOrDefault(e.getKey(), 0L) < 3000) continue; // just claimed: may still be arriving
            String name = displayNames.getOrDefault(e.getKey(), e.getKey());
            long have = inventoryCount(name);
            if (have <= 0) { it.remove(); toSellAt.remove(e.getKey()); }
            else if (have < e.getValue()) e.setValue(have);
        }
    }
    private static Orders.Order openedOrder;                          // the order you last clicked in the orders menu
    private static Step last = Step.of("Waiting for bazaar data...");

    public static Step last() { return last; }
    private static Object clickedScreen;
    private static long clickedAt;

    /** You clicked a slot in a bazaar menu: if it's the one the step pointed at, hold that step until the menu changes. */
    public static void slotClicked(Object screen, int slotIndex) {
        if (last != null && lastFor == screen && slotIndex == last.slotIndex()) { clickedScreen = screen; clickedAt = System.currentTimeMillis(); }
        else clickedScreen = null;
    }

    private static Object seenScreen;
    private static long seenAt;

    /**
     * A menu that's open but not filled in yet: Hypixel sends a menu's items a moment after it opens, and an item page
     * can arrive before its buttons. A step worked out now would be a guess (only your inventory is there), so wait.
     */
    private static boolean stillLoading(Menu m) {
        if (m.slots.isEmpty()) return true;
        for (Menu.SlotText s : m.slots) if (s.name().toLowerCase(java.util.Locale.ROOT).startsWith("loading")) return true;
        return m.kind == Menu.Kind.ITEM && m.find("create sell offer") == null && m.find("create buy order") == null
                && m.find("sell instantly") == null && m.find("buy instantly") == null;
    }
    private static Object lastFor;
    /** The screen the latest step was worked out for (a step from the previous menu points at the wrong slots). */
    public static Object lastFor() { return lastFor; }

    public static void focus(String id) { focusId = id; forgetPick(); }
    public static String focusId() { return focusId; }

    public static void skip(String id) {
        forgetPick();
        if (id != null) skipped.add(id);
        if (id != null && id.equals(focusId)) focusId = null;
    }

    public static void onOrderPlaced(Orders.Side side, String name) {
        forgetPick();
        endFlow();
        String id = Poller.idForName(name);
        if (side == Orders.Side.BUY && id != null && id.equals(focusId)) focusId = null;
        if (side == Orders.Side.SELL) { toSell.remove(Poller.nameKey(name)); guarded.remove(Poller.nameKey(name)); }
    }

    /**
     * In a price menu: the option that's just ahead of the current best ("Top Order +0.1" for buying, "-0.1" for
     * selling), read from the menu itself, so it's always the live price.
     */
    private static double liveMenuPrice = Double.NaN;
    private static long liveMenuPriceAt;

    private static Menu.SlotText liveOption(Menu m) {
        Menu.SlotText found = findLiveOption(m);
        if (found != null) { liveMenuPrice = Menu.offeredPrice(found); liveMenuPriceAt = System.currentTimeMillis(); }
        return found;
    }

    private static Menu.SlotText findLiveOption(Menu m) {
        boolean buying = m.kind == Menu.Kind.BUY_PRICE;
        // every price button and its price
        List<Menu.SlotText> opts = new ArrayList<>();
        for (Menu.SlotText s : m.slots) if (!s.nameKey().contains("custom") && !Double.isNaN(Menu.offeredPrice(s))) opts.add(s);
        if (opts.isEmpty()) return null;
        // buying: the lowest price is "same as best", the one 0.1 above it is the live best; selling: the mirror image
        opts.sort((a, b) -> Double.compare(Menu.offeredPrice(a), Menu.offeredPrice(b)));
        if (!buying) java.util.Collections.reverse(opts);
        double edge = Menu.offeredPrice(opts.get(0));
        Menu.SlotText pick = opts.get(0);
        for (Menu.SlotText s : opts) {
            if (Math.abs(Menu.offeredPrice(s) - (buying ? edge + 0.1 : edge - 0.1)) < 0.05) { pick = s; break; }
        }
        // sanity when buying: a misread number would be far from the market; don't trust it. Never when selling: the
        // price data lags, and when the market drops Hypixel refuses an offer far over the live one ("Your price is
        // way over the best order/offer's price"), so the menu's own price is the only one it takes
        if (!buying) return pick;
        Poller.Snapshot snap = Poller.snapshot();
        String id = flowId != null ? flowId : Poller.idForName(flowName == null ? "" : flowName);
        Market.Product p = snap == null || id == null ? null : snap.market().products.get(id);
        double ref = p == null ? Double.NaN : (buying ? p.topBid() : p.topAsk());
        if (!Double.isNaN(ref) && ref > 0 && Math.abs(Menu.offeredPrice(pick) - ref) / ref > 0.5) return null;
        return pick;
    }

    private static long lastAutoDump = 0;

    /** Saves a price menu the mod couldn't read, so its wording can be matched (at most once every 10 minutes). */
    private static void autoDump(Menu m) {
        long now = System.currentTimeMillis();
        if (now - lastAutoDump < 600_000) return;
        lastAutoDump = now;
        try {
            java.nio.file.Path dir = Store.DIR.resolve("dumps");
            java.nio.file.Files.createDirectories(dir);
            java.nio.file.Files.writeString(dir.resolve("auto-price-menu-" + now + ".txt"),
                    "Flow item: " + flowName + " (" + flowId + ")\n\n" + m.dump(), java.nio.charset.StandardCharsets.UTF_8);
        } catch (Exception ignored) {}
    }

    /** "Your price isn't competitive enough": Hypixel refused the order because a better one exists. Re-plan. */
    public static void notCompetitive() {
        forgetPick();
        Poller.replan();
        Fx.info("Beaten while you clicked: go back, pick the live price");
    }

    /** Another mod (MarketGuard) blocked the order as overpriced: the current pick's price is stale. Skip it. */
    public static void priceBlocked() {
        Flip p = currentPick();
        if (p == null) return;
        skip(p.id());
        Poller.replan();
        Fx.info("Price moved: skipped " + p.name());
    }

    /** You cancelled an order (the one you opened in the orders menu): drop it so the guide moves on. */
    /** The order you opened in your orders menu (the one a cancel is for), or null. */
    public static String openedName() { return openedOrder == null ? null : openedOrder.name; }

    public static void onCancelled(Orders.Side side) {
        cancelClickAt = 0;
        lastCancelAt = System.currentTimeMillis();
        // (a cancelled sell offer's items are queued to relist from Hypixel's refund message, with the exact count)
        if (openedOrder != null && openedOrder.side == side) Orders.removed(side, openedOrder.name);
        openedOrder = null;
    }

    public static void onItemsClaimed(String name, long n) {
        toSell.merge(Poller.nameKey(name), n, Long::sum);
        toSellAt.put(Poller.nameKey(name), System.currentTimeMillis());
        displayNames.put(Poller.nameKey(name), name);
    }

    private static final Map<String, String> displayNames = new LinkedHashMap<>();

    // the flow you're in the middle of (buying or selling one item): kept until done, so chat news can't hijack it
    private static String flowId, flowName;
    private static boolean flowSell;
    private static long flowUntil, lastInBazaar;
    // the order the guide pointed at in your orders menu, and the one you actually clicked (misclicks happen)
    private static Orders.Order intendedOrder;
    private static long cancelClickAt;
    /**
     * When an order was last cancelled. Hypixel makes a cancel straight after another wait (they land 3 s apart), so
     * the guide puts a relist in between rather than chaining cancels: the wait runs out while you relist.
     */
    private static long lastCancelAt;

    /** A cancel since the last order you placed, and a slot free: the next cancel waits until you've placed one. */
    private static boolean cancelCooling() {
        return lastCancelAt > Orders.addedAt() && Store.settings.orderSlots - Orders.mine().size() > 0;
    }
    private static final Set<String> fallingSaid = new HashSet<>(); // told you once it's dropping
    private static String lastGapLog = "";
    private static boolean invFull;

    private static String stepItem;
    private static final List<Orders.Order> ignoredSmall = new ArrayList<>();
    private static final List<Orders.Order> inWar = new ArrayList<>();
    /** A small undercut being relisted only because there's nothing else to do, or null. */
    private static Orders.Order idleFix;
    /** Co-op members' undercut orders waiting for one of your slots (relisting places it as yours). */
    private static final List<Orders.Order> coopBlocked = new ArrayList<>();
    private static String lastLeftAlone = "";

    /** "2 co-op undercuts (Rabbit Godmother Shard...): relisting one needs a free slot of yours", or null. */
    private static String coopNote() {
        if (coopBlocked.isEmpty()) return null;
        String n = coopBlocked.get(0).name + (coopBlocked.size() > 1 ? "..." : "");
        return coopBlocked.size() + " co-op undercut" + (coopBlocked.size() > 1 ? "s" : "") + " (" + n
                + "): relisting one needs a free slot of yours";
    }

    /** Logs, when it changes, which undercut orders are being left alone and why. */
    private static void logLeftAlone(Orders.Order fix, Orders.Order drop) {
        StringBuilder b = new StringBuilder();
        for (Orders.Order o : coopBlocked) b.append(o.name).append(" (co-op, your slots full); ");
        for (Orders.Order o : inWar) b.append(o.name).append(" (war); ");
        for (Orders.Order o : ignoredSmall) b.append(o.name).append(" (small); ");
        String s = b + (fix != null ? "fixing " + fix.name + (isIdleFix(fix) ? " (idle)" : "") : drop != null ? "cancelling " + drop.name : "");
        if (s.equals(lastLeftAlone)) return;
        lastLeftAlone = s;
        if (!s.isEmpty()) dev.bazaaredge.BazaarEdge.LOG.info("[undercuts] " + s);
    }

    private static boolean isIdleFix(Orders.Order o) {
        return idleFix != null && o != null && o.side == idleFix.side && o.name.equals(idleFix.name);
    }

    /** A line about orders left alone because they're in an undercut war, or null. */
    private static String warNote() {
        if (inWar.isEmpty()) return null;
        String n = inWar.get(0).name + (inWar.size() > 1 ? " +" + (inWar.size() - 1) + " more" : "");
        return "Undercut war on " + n + ": relisted 3x already, leaving it for a few minutes";
    }

    /** A line about undercut orders being left alone because too little is at stake, or null. */
    private static String ignoredNote() {
        if (ignoredSmall.isEmpty()) return null;
        Orders.Order o = ignoredSmall.get(0);
        String what = o.name + ", " + Text.coins(Math.max(0, stake(o)));
        return ignoredSmall.size() == 1 ? "Leaving 1 small undercut alone (" + what + "): not worth the clicks"
                : "Leaving " + ignoredSmall.size() + " small undercuts alone (" + what + "...): not worth the clicks";
    }
    private static final Set<String> riskyAccepted = new HashSet<>(), riskyDeclined = new HashSet<>(), riskyAnnounced = new HashSet<>();

    /** The risky flip to ask you about right now, or null. */
    public static Flip riskyOffer() {
        Poller.Snapshot s = Poller.snapshot();
        Flip r = s == null || CashOut.on() ? null : s.plan().riskyOffer();
        if (r == null || riskyDeclined.contains(r.id()) || riskyAccepted.contains(r.id()) || skipped.contains(r.id())) return null;
        if (riskyAnnounced.add(r.id())) Fx.info("Risky flip found: " + r.name());
        return r;
    }

    public static void acceptRisky(String id) { riskyAccepted.add(id); focus(id); }
    public static void declineRisky(String id) { riskyDeclined.add(id); }

    /** The live flip for an item, planned the risky way if you said yes to it. */
    private static Flip liveFor(String id) {
        Poller.Snapshot s = Poller.snapshot();
        if (s == null || id == null) return null;
        if (riskyAccepted.contains(id)) {
            dev.bazaaredge.engine.Market.Product p = s.market().products.get(id);
            return p == null ? null : s.finder().riskyFlip(p, Math.max(Store.settings.purse * 0.99, 1));
        }
        return Poller.liveFlip(id);
    }

    /** The same flip with at most this many coins in it, or null. */
    private static Flip sized(Flip f, double coins) {
        Poller.Snapshot s = Poller.snapshot();
        Market.Product p = s == null ? null : s.market().products.get(f.id());
        if (p == null) return null;
        return f.kind() == Flip.Kind.NPC_ORDER ? s.finder().npcOrder(p, coins) : s.finder().orderFlip(p, coins);
    }

    /** Limit saver: the same flip with a smaller order when bigger ones barely filled today. */
    private static Flip saver(Flip f) {
        if (f == null || !Store.prefs.limitSaver || f.kind() == Flip.Kind.NPC_INSTANT || riskyAccepted.contains(f.id())) return f;
        double cap = Limit.buyCap(f.name(), f.buyPrice());
        Poller.Snapshot s = Poller.snapshot();
        Market.Product p = s == null ? null : s.market().products.get(f.id());
        if (f.cost() <= cap * 1.05 || p == null) return f;
        Flip small = sized(f, cap);
        return small == null || small.qty() < 1 ? f : small;
    }

    /** The product the current step is about (for its picture), or null. */
    public static String stepItem() { return stepItem; }

    /** You clicked this order in the orders menu. */
    public static void orderClicked(Orders.Order o) { openedOrder = o; openedAt = System.currentTimeMillis(); }
    private static long openedAt;

    /** The coins being claimed for this item are from a co-op member's sell offer you just opened (not your stock). */
    public static boolean claimingCoop(String name) {
        Orders.Order o = openedOrder;
        return o != null && !o.mine && o.side == Orders.Side.SELL && System.currentTimeMillis() - openedAt < 15_000
                && Poller.nameKey(o.name).equals(Poller.nameKey(name));
    }

    /** You clicked Cancel Order (if the menu is still open a moment later, Hypixel ignored it). */
    public static void cancelClicked() { cancelClickAt = System.currentTimeMillis(); }

    /** "You don't have the space required to claim that!" */
    public static void inventoryFull() {
        invFull = true;
        Fx.info("Inventory full: make room to claim");
    }

    /** "You reached the daily limit in items value that you may sell on the bazaar!" */
    public static void dailyLimit(boolean sell) {
        Limit.reached(sell);
        if (flowSell == sell) endFlow();
        forgetPick();
    }

    /** Sells Market Guard (another mod) blocked because its price data was behind the live price: item -> when. */
    private static final Map<String, Long> guarded = new java.util.HashMap<>();

    /** "Order blocked: Reduces the best sell-offer price by 45.6% (limit 15.0%)" from Market Guard. */
    public static void sellGuarded() {
        if (flowName == null || !flowSell) return;
        String key = Poller.nameKey(flowName);
        boolean news = !guarded.containsKey(key);
        guarded.put(key, System.currentTimeMillis());
        if (news) Fx.info("Market Guard blocked " + flowName + ": its price is out of date");
    }

    /** Blocked by Market Guard, and no bazaar data from after that has come in yet. */
    private static boolean isGuarded(String name) {
        if (guarded.isEmpty() || name == null) return false;
        Long at = guarded.get(Poller.nameKey(name));
        if (at == null) return false;
        Poller.Snapshot s = Poller.snapshot();
        if (s == null || s.market().lastUpdated <= at) return true;
        guarded.remove(Poller.nameKey(name));
        return false;
    }

    /** Another of your own orders for the same item is already ahead of this one: nobody else undercut it. */
    private static boolean behindYourOwn(Orders.Order o) {
        if (!o.mine || Double.isNaN(o.price)) return false;
        String key = Poller.nameKey(o.name);
        for (Orders.Order x : Orders.mine()) {
            if (x == o || x.side != o.side || x.full() || Double.isNaN(x.price) || !Poller.nameKey(x.name).equals(key)) continue;
            if (o.side == Orders.Side.SELL ? x.price < o.price - 0.05 : x.price > o.price + 0.05) return true;
        }
        return false;
    }

    /** The flip you're in the middle of buying, or null. */
    static Flip buying() { return flowId == null || flowSell ? null : liveFor(flowId); }

    /** The flip for an order that's up, counting the coins in it: your free coins alone may not buy one, but it's paid for. */
    private static Flip liveFor(Orders.Order o) {
        double inOrder = Double.isNaN(o.price) ? 0 : Math.max(0, o.amount - Math.max(0, o.filled)) * o.price;
        Poller.Snapshot s = Poller.snapshot();
        if (s != null && o.id != null && riskyAccepted.contains(o.id)) { // you said yes to it: judged the same way once it's up
            dev.bazaaredge.engine.Market.Product p = s.market().products.get(o.id);
            return p == null ? null : s.finder().riskyFlip(p, Math.max((Store.settings.purse + inOrder) * 0.99, 1));
        }
        return Poller.liveFlip(o.id, inOrder);
    }

    private static Poller.Snapshot fallingFor;
    private static final Map<String, double[]> fallingBy = new java.util.HashMap<>();
    private static final double[] STEADY = {};

    /** {buy, sell} change when this item's prices are both dropping, else null. Worked out once per price update. */
    private static double[] falling(String id) {
        Poller.Snapshot s = Poller.snapshot();
        if (s == null || id == null) return null;
        if (s != fallingFor) { fallingFor = s; fallingBy.clear(); }
        double[] f = fallingBy.computeIfAbsent(id, k -> {
            double[] t = s.finder().falling(s.market().products.get(k));
            return t == null ? STEADY : t;
        });
        return f == STEADY ? null : f;
    }

    /** A buy order of yours to cancel whether or not it was outbid: you're cashing out, or the price is dropping. */
    private static boolean pull(Orders.Order o) {
        return o != null && o.mine && o.side == Orders.Side.BUY && !o.full() && !o.claimable && (CashOut.on() || falling(o.id) != null);
    }

    private static String pullWhy(Orders.Order o) {
        if (CashOut.on()) return "Cashing out: frees " + Text.coins(Math.max(0, o.amount - Math.max(0, o.filled)) * o.price);
        double[] f = falling(o.id);
        return f == null ? "" : String.format("Price falling: buy %.0f%%, sell %.0f%% in 1-2 hours. Cancel before it fills", f[0] * 100, f[1] * 100);
    }

    /** What's claimed and can be listed now: nothing once the daily sell limit is reached (it stays remembered). */
    private static Map<String, Long> listable() {
        if (Limit.noSell()) return Map.of();
        if (!Store.settings.npcFlips && guarded.isEmpty() && !Store.prefs.lossGuard) return toSell;
        Map<String, Long> out = new LinkedHashMap<>();
        for (Map.Entry<String, Long> e : toSell.entrySet()) {
            String nm = displayNames.getOrDefault(e.getKey(), e.getKey());
            if (!Poller.npcBetter(Poller.idForName(nm)) && !isGuarded(nm) && !LossGuard.blocks(nm, e.getValue())) out.put(e.getKey(), e.getValue());
        }
        return out;
    }

    /** Items in your inventory an NPC pays more for than the bazaar (NPC flips on), the most coins first. */
    private static List<Stock.Item> npcItems() {
        if (!Store.settings.npcFlips) return List.of();
        List<Stock.Item> out = new ArrayList<>();
        for (Stock.Item it : Stock.scan()) if (Poller.npcBetter(it.id()) && it.units() * Poller.npcPrice(it.id()) >= 20_000) out.add(it);
        out.sort((a, b) -> Double.compare(b.units() * Poller.npcPrice(b.id()), a.units() * Poller.npcPrice(a.id())));
        return out;
    }

    /** There's something to sell in a shop right now. */
    public static boolean npcWaiting() { return !npcItems().isEmpty(); }

    /** Selling to a shop what it pays more for, or null when there's nothing. */
    private static Step npcStep(Menu m) {
        List<Stock.Item> items = npcItems();
        if (items.isEmpty()) return null;
        Stock.Item it = items.get(0);
        stepItem = it.id();
        double npc = Poller.npcPrice(it.id());
        List<String> d = new ArrayList<>(List.of("A shop pays " + Text.price(npc) + " each, " + Text.coins(npc * it.units()) + " in all",
                "Selling instantly on the bazaar: " + Text.coins(it.instantValue())));
        if (m != null && m.kind == Menu.Kind.SHOP) {
            int slot = invSlotFor(m, it.name());
            d.add("One click sells a stack");
            if (slot >= 0) return new Step(slot, "Click " + it.name() + " to sell it", d, Tone.NORMAL, null, null, "/trades", List.of());
        }
        d.add("Open any shop, or /trades (/flip types it for you)");
        return new Step(m != null && m.isBazaar() ? closeSlot(m) : -1, "Sell " + it.units() + "x " + it.name() + " to a shop", d, Tone.NORMAL,
                null, null, "/trades", List.of());
    }

    private static void endFlow() { flowId = null; flowName = null; flowUntil = 0; }

    private static String stashType;   // "material" or "item" when Hypixel put claimed things in your stash
    private static long stashAt;

    /** Hypixel said things went to your stash ("material" or "item"). */
    public static void stashed(String type, boolean reminder) {
        long now = System.currentTimeMillis();
        if (reminder) {
            boolean justClaimed = false;
            for (long t : toSellAt.values()) if (now - t < 10_000) justClaimed = true;
            if (!justClaimed) return; // the regular stash reminder: nothing to do with your flips right now
        }
        stashType = type;
        stashAt = now;
    }

    /** How many of this item are in your inventory right now. */
    public static long inventoryCount(String name) {
        net.minecraft.client.Minecraft mc = net.minecraft.client.Minecraft.getInstance();
        if (mc.player == null) return 0;
        String want = Poller.nameKey(name);
        long n = 0;
        net.minecraft.world.entity.player.Inventory inv = mc.player.getInventory();
        for (int i = 0; i < inv.getContainerSize(); i++) {
            net.minecraft.world.item.ItemStack st = inv.getItem(i);
            if (!st.isEmpty() && Poller.nameKey(Stock.nameOf(st)).equals(want)) n += st.getCount();
        }
        return n;
    }

    /** Claimed items not yet put up for sale (name key -> units). */
    public static Map<String, Long> waitingToSell() { return Map.copyOf(toSell); }

    /** The pick the guide is working towards (first unskipped plan pick unless you chose one). */
    private static Flip cachedPick;
    private static long cachedPickAt;
    private static Poller.Snapshot cachedPickSnap;

    /** Cached for a quarter second: drawing asks for it many times per frame, and working it out isn't free. */
    /** The flip to place next, or null when there's none, or no free order slot to place it in. */
    public static Flip currentPick() {
        return slotsFull() ? null : waitingPick();
    }

    /** The best flip regardless of free slots: what a freed slot would be used for. */
    public static Flip waitingPick() {
        long now = System.currentTimeMillis();
        Poller.Snapshot snap = Poller.snapshot();
        if (snap == cachedPickSnap && now - cachedPickAt < 250) return cachedPick;
        cachedPick = computePick();
        cachedPickAt = now;
        cachedPickSnap = snap;
        return cachedPick;
    }

    private static void forgetPick() { cachedPickAt = 0; }
    private static Poller.Snapshot slotPlanFor;
    private static List<Flip> slotPlan = List.of();

    private static Flip computePick() {
        Poller.Snapshot s = Poller.snapshot();
        if (s == null || CashOut.on() || Limit.noBuy() || Limit.savingForSells()) return null;
        double coins = Store.settings.purse * 0.99; // a little headroom: the purse moves between reads
        if (focusId != null && !skipped.contains(focusId) && !Poller.orderedIds.contains(focusId)) {
            Flip live = liveFor(focusId);
            if (live != null) {
                if (live.cost() > coins) live = sized(live, coins);
                if (live != null) return saver(live);
            }
        }
        List<Flip> picks = s.plan().picks();
        if (picks.isEmpty() && s.plan().limitedBy().startsWith("order slots")) {
            // the plan is empty only because every slot is taken: work out what one freed slot would hold
            if (slotPlanFor != s) {
                slotPlanFor = s;
                slotPlan = dev.bazaaredge.engine.Planner.plan(s.finder(), Store.settings, 1, Store.settings.purse, Poller.orderedIds).picks();
            }
            picks = slotPlan;
        }
        for (Flip f : picks) {
            if (skipped.contains(f.id()) || Poller.orderedIds.contains(f.id())) continue;
            // the plan may predate your last spend: never suggest more than you can pay for right now
            if (f.cost() > coins) f = sized(f, coins);
            if (f != null) return saver(f);
        }
        return null;
    }

    private static final Map<String, Integer> priceRejects = new java.util.HashMap<>();
    private static long cooldownUntil = 0;

    /** "Placing orders is on cooldown": no new orders for a while. */
    public static void cooldown(int seconds) {
        cooldownUntil = System.currentTimeMillis() + seconds * 1000L;
        Fx.info("Order cooldown: " + seconds + "s");
    }

    /** "There is nothing to claim!": the order we pointed at isn't filled after all. */
    public static void nothingToClaim() {
        if (openedOrder != null) { openedOrder.claimable = false; openedOrder.filled = 0; openedOrder.waiting = Double.NaN; }
    }

    /** "You have goods to claim on this order!" (when cancelling): claim it first. */
    public static void goodsToClaim() {
        if (openedOrder != null) openedOrder.claimable = true;
        Fx.info("Claim it first, then cancel");
    }

    /**
     * "You must have Catacombs Skill 20!": the item has a requirement you don't meet. Lock it out for good (saved with
     * the reason; /bzedge unskip undoes it) and move on.
     */
    private static long lastBazaarAt = 0;

    public static void requirementBlocked(String requirement) {
        if (System.currentTimeMillis() - lastBazaarAt > 5000) return; // only right after a bazaar menu, so it's about this item
        Flip p = currentPick();
        if (p == null) return;
        Store.settings.skip.add(p.id());
        Store.settings.lockedReasons.put(p.id(), requirement);
        Store.saveSettings();
        skip(p.id());
        Poller.replan();
        Fx.info("Locked: needs " + requirement + ". Skipped " + p.name());
    }

    // items Hypixel won't let you trade yet (an unanalyzed Garden mutation), by name; cleared on restart, so once you
    // analyze one it's sold again next session (or after /bzedge unskip)
    private static final java.util.Set<String> cantTrade = java.util.concurrent.ConcurrentHashMap.newKeySet();
    private static String invClickName;
    private static long invClickAt;

    public static boolean cantTrade(String name) {
        return !cantTrade.isEmpty() && name != null && cantTrade.contains(Poller.nameKey(name));
    }

    public static void clearCantTrade() { cantTrade.clear(); }

    /**
     * "You haven't analyzed this mutation!": if you were just told to click an item in your inventory, that item can't
     * go on the bazaar yet, so stop asking you to sell it. Otherwise it's about the item you were buying: lock that.
     */
    public static void notYetTradable(String requirement) {
        if (invClickName != null && System.currentTimeMillis() - invClickAt < 5000) {
            String name = invClickName;
            if (cantTrade.add(Poller.nameKey(name))) {
                toSell.remove(Poller.nameKey(name));
                Fx.info("Can't sell " + name + " yet: needs " + requirement + ". Skipped it");
            }
            return;
        }
        requirementBlocked(requirement);
    }

    /** "You cannot afford this quantity at this price": re-read the purse now and size the order down. */
    public static void cannotAfford() {
        double purse = PurseReader.read();
        Store.settings.purse = Double.isNaN(purse) ? Store.settings.purse * 0.9 : purse;
        Poller.replan();
        Flip p = currentPick();
        Fx.info(p == null ? "Not enough coins for that order" : "Not enough coins: now " + p.qty() + "x");
    }

    /** "This price doesn't work": refresh and try once more; a second refusal for the same item skips it. */
    public static void priceRejected() {
        Flip p = currentPick();
        Poller.replan();
        if (p == null) return;
        int n = priceRejects.merge(p.id(), 1, Integer::sum);
        if (n >= 2) { skip(p.id()); Fx.info("Hypixel won't take that price: skipped " + p.name()); }
        else Fx.info("Hypixel rejected the price. Retry with " + Text.price(p.buyPrice()));
    }

    // ------------------------------------------------------------------ the step for a menu

    /** Works out the step for the open menu (null = not in a menu). Called once per screen tick. */
    public static Step update(Menu m) {
        // a menu that's open but still empty (Hypixel sends its items a moment later): any step now would be a guess
        // (only your inventory is there yet), so keep pointing nowhere until it fills in
        if (m != null && stillLoading(m)) { lastFor = null; return last; }
        // you just clicked what the step pointed at: the game empties that slot for a moment before the next menu
        // opens, which would look like a different step (the item now only in your inventory). Hold the step until
        // the next menu arrives
        if (m != null && m.screen == clickedScreen && System.currentTimeMillis() - clickedAt < 1500) return last;
        LossGuard.begin();
        Step s = Cookie.adapt(compute(m), m);
        LossGuard.end();
        // a step that changes right after a menu opens is what makes the box take a detour: note it in the game log
        long now = System.currentTimeMillis();
        if (m != null) {
            if (m.screen != seenScreen) { seenScreen = m.screen; seenAt = now; }
            else if (now - seenAt < 1500 && last != null && lastFor == m.screen
                    && (s.slotIndex() != last.slotIndex() || !s.headline().equals(last.headline())))
                dev.bazaaredge.BazaarEdge.LOG.info("[step-change] {} ({}) after {} ms: '{}' @{} -> '{}' @{}", m.title, m.kind, now - seenAt,
                        last.headline(), last.slotIndex(), s.headline(), s.slotIndex());
        }
        last = s;
        lastFor = m == null ? null : m.screen;
        if (m != null && m.isBazaar()) { lastKind = m.kind; lastBazaarAt = System.currentTimeMillis(); }
        if (m != null && (m.kind == Menu.Kind.ITEM || m.kind == Menu.Kind.ORDERS)) Tracker.startPlacing();
        return s;
    }

    private static Menu.Kind lastKind = Menu.Kind.OTHER;

    /**
     * What a sign opened right now most likely wants, by kind: "amount", "price" or "name". Worked out from the last
     * bazaar menu, so it's right even when you clicked a different button than the highlighted one.
     */
    /** The live best price read from the last price menu, if it's fresh, else null. */
    public static String liveMenuPrice() {
        if (Double.isNaN(liveMenuPrice) || System.currentTimeMillis() - liveMenuPriceAt > 20_000) return null;
        return Text.price(liveMenuPrice);
    }

    public static String guess(String kind) {
        // the item you're in the middle of buying, not just the plan's top pick
        Flip pick = flowId != null && !flowSell ? liveFor(flowId) : null;
        if (pick == null) pick = currentPick();
        return switch (kind) {
            case "amount" -> pick == null ? null : String.valueOf(pick.qty());
            case "name" -> pick == null ? null : pick.name();
            default -> {
                if ((lastKind == Menu.Kind.BUY_PRICE || lastKind == Menu.Kind.SELL_PRICE) && !Double.isNaN(liveMenuPrice)
                        && System.currentTimeMillis() - liveMenuPriceAt < 20_000) yield Text.price(liveMenuPrice);
                if (lastKind == Menu.Kind.SELL_PRICE || lastKind == Menu.Kind.ORDER_OPTIONS || lastKind == Menu.Kind.CONFIRM_SELL) {
                    if (lastKind == Menu.Kind.ORDER_OPTIONS && openedOrder != null) yield betterPrice(openedOrder);
                    if (!toSell.isEmpty()) {
                        String key = toSell.keySet().iterator().next();
                        String id = Poller.idForName(key);
                        Poller.Snapshot snap = Poller.snapshot();
                        Market.Product p = snap == null || id == null ? null : snap.market().products.get(id);
                        if (p != null && p.topAsk() > 0) yield Text.price(p.topAsk() - 0.1);
                    }
                    yield null;
                }
                yield pick == null ? null : Text.price(pick.buyPrice());
            }
        };
    }

    /** The kind of value the last bazaar menu leads to: what its sign will ask for. */
    public static String expectedSignKind() {
        return switch (lastKind) {
            case AMOUNT -> "amount";
            case BUY_PRICE, SELL_PRICE, ORDER_OPTIONS, CONFIRM_SELL, CONFIRM_BUY -> "price";
            case BAZAAR, ITEM -> "name";
            default -> null;
        };
    }

    private static Step compute(Menu m) {
        stepItem = null;
        if (m != null && m.kind == Menu.Kind.ORDERS) Orders.read(m); // even before prices arrive
        if (m != null && (m.kind == Menu.Kind.BUY_PRICE || m.kind == Menu.Kind.SELL_PRICE)) {
            liveMenuPrice = Double.NaN; // only ever this menu's price, never one remembered from another item
            if (liveOption(m) == null) autoDump(m);
        }
        Poller.Snapshot snap = Poller.snapshot();
        if (snap == null) {
            String err = Poller.lastError();
            return Step.of("Loading bazaar prices...", err == null ? "Takes a few seconds after starting or updating" : "Last try failed: " + err);
        }

        if (m != null && m.kind == Menu.Kind.SHOP) {
            Step n = npcStep(m);
            if (n != null) return n;
        }

        // 1. filled orders to claim
        // coins first: they need no inventory space and free an order slot, which the claimed items need to be listed
        Orders.Order claim = null;
        for (Orders.Order o : Orders.managed()) if ((o.claimable || o.full()) && o.side == Orders.Side.SELL) { claim = o; break; }
        boolean noRoom = Limit.noSell() && (invFull || Stock.freeSlots() == 0) && npcItems().isEmpty(); // items can't be claimed, nor sold to make room
        if (claim == null) for (Orders.Order o : Orders.managed())
            if ((o.claimable || o.full()) && !(noRoom && o.side == Orders.Side.BUY)) { claim = o; break; }
        // 2. claimed items to sell
        pruneToSell();
        for (Stock.Item it : Stock.scan()) if (it.action() != Stock.Action.JUNK) LossGuard.blocks(it.name(), it.units()); // ask about these too
        Map<String, Long> canList = listable();
        String sellKey = canList.isEmpty() ? null : canList.keySet().iterator().next();
        // 3. undercut orders: relist the ones worth the coins; cancel the ones that block a slot for nothing
        Orders.Order fix = null, drop = null, pull = null;
        ignoredSmall.clear();
        inWar.clear();
        coopBlocked.clear();
        boolean needSlot = slotsFull() && (waitingPick() != null || !waitingForSlot().isEmpty());
        for (Orders.Order o : Orders.managed()) {
            if (pull(o)) {
                if (!CashOut.on() && fallingSaid.add(o.id)) Fx.info("Price falling: cancel " + o.name);
                if (pull == null || o.amount * o.price > pull.amount * pull.price) pull = o; // the most coins first
                continue;
            }
            if (!o.undercut()) continue;
            if (o.mine && o.side == Orders.Side.SELL && LossGuard.blocks(o.name, o.amount - Math.max(0, o.filled))) continue;
            // it couldn't be relisted today: leave it up, it can still fill
            if (o.side == Orders.Side.SELL ? Limit.noSell() : Limit.noBuy() || Limit.savingForSells()) continue;
            if (behindYourOwn(o)) continue; // the one ahead of it is the one that matters
            if (!o.mine) {
                // a co-op member's: relisting it uses one of your slots, and cancelling it doesn't free one of yours
                if (!slotsFull() && worthFixing(o) && Tracker.placedRecently(o.side, o.name, 12) < 3 && fix == null) fix = o;
                else if (slotsFull()) coopBlocked.add(o);
                continue;
            }
            // relisted after being undercut 3 times in 12 minutes, and undercut again: an undercut war. Chasing it costs
            // clicks and barely sells; you stay queued right behind the top, so leave it a while
            if (Tracker.placedRecently(o.side, o.name, 12) >= 3) { inWar.add(o); continue; }
            if (worthFixing(o)) { if (fix == null) fix = o; continue; }
            boolean stale = o.side == Orders.Side.BUY && liveFor(o) == null;
            if (stale || needSlot) {
                // the smallest one goes first: it frees a slot for the least loss
                if (drop == null || stake(o) < stake(drop)) drop = o;
            } else ignoredSmall.add(o); // a small stake, not worth your clicks: left alone, and said so
        }
        if (pull != null) { drop = pull; fix = null; } // before any relist: it could fill any moment
        // nothing else to do: your clicks are free while you wait, so relist the undercuts normally left alone too,
        // the most at stake first (Settings > Orders). That includes undercut wars: a relist only moves your price by
        // 0.1, so while idle, staying on top is worth the clicks
        idleFix = null;
        if (fix == null && drop == null && claim == null && sellKey == null && Store.prefs.idleFixes
                && (!ignoredSmall.isEmpty() || !inWar.isEmpty()) && currentPick() == null) {
            List<Orders.Order> cands = new ArrayList<>(ignoredSmall);
            cands.addAll(inWar);
            for (Orders.Order o : cands) {
                double st = stake(o);
                if (st > 0 && (o.side == Orders.Side.SELL || liveFor(o) != null) && (fix == null || st > stake(fix))) fix = o;
            }
            if (fix != null) { ignoredSmall.remove(fix); inWar.remove(fix); idleFix = fix; }
        }
        logLeftAlone(fix, drop);
        long now = System.currentTimeMillis();
        if (m != null && m.isBazaar()) lastInBazaar = now;
        if (invFull && Stock.freeSlots() >= 2) invFull = false;

        // no free slot: a new order can't be placed, so never walk you through one (not even one you'd started)
        boolean placingNow = m != null && (m.kind == Menu.Kind.AMOUNT || m.kind == Menu.Kind.BUY_PRICE || m.kind == Menu.Kind.SELL_PRICE
                || m.kind == Menu.Kind.CONFIRM_BUY || m.kind == Menu.Kind.CONFIRM_SELL);
        if (slotsFull() && placingNow) {
            Menu.SlotText back = m.find("go back");
            return new Step(closeSlot(m) >= 0 ? closeSlot(m) : (back == null ? -1 : back.index()),
                    "Order slots full: don't confirm", List.of(claim != null ? "Claim " + claim.name + " first to free a slot"
                    : "All " + Orders.mine().size() + " slots are in use. Claim or cancel one first", "Exit this menu"),
                    Tone.WARN, null, null, ordersCommand(), List.of());
        }

        // the daily limit: an order started now would only be refused
        boolean sellPage = m != null && (m.kind == Menu.Kind.SELL_PRICE || m.kind == Menu.Kind.CONFIRM_SELL);
        if (placingNow && (sellPage ? Limit.noSell() : Limit.noBuy()))
            return new Step(closeSlot(m), "Daily " + (sellPage ? "sell" : "buy") + " limit reached: exit",
                    List.of("Hypixel refuses new ones until 00:00 GMT, in " + Limit.resetIn()), Tone.WARN, null, null, ordersCommand(), List.of());

        // in the middle of buying or selling something: carry on with that, news can wait
        Step held = continueFlow(m, now);
        if (held != null) return held;

        if (m != null && m.kind == Menu.Kind.ORDERS) return ordersMenu(m, claim, fix, drop);
        if (m != null && m.kind == Menu.Kind.ORDER_OPTIONS) return orderOptions(m);

        // claimed items that landed in the stash have to come back to your inventory before they can be sold
        if (sellKey != null && stashType != null) {
            String name = displayNames.getOrDefault(sellKey, sellKey);
            if (inventoryCount(name) > 0) stashType = null;
            else {
                String cmd = "/viewstash " + stashType;
                if (m != null && m.kind == Menu.Kind.STASH) {
                    Menu.SlotText s = m.findItem(name);
                    if (s != null) return new Step(s.index(), "Pick up " + name, List.of("Then /flip to sell it"), Tone.NORMAL, null, null, cmd, List.of());
                    return new Step(-1, name + " isn't in this stash", List.of("Try /viewstash " + ("material".equals(stashType) ? "item" : "material")),
                            Tone.WARN, null, null, "/viewstash " + ("material".equals(stashType) ? "item" : "material"), List.of());
                }
                return new Step(-1, name + " went to your stash", List.of("Inventory was full. /flip opens " + cmd), Tone.WARN, null, null, cmd, List.of());
            }
        }

        // no free slot: placing a new buy order or sell offer will fail, so don't walk you through it
        boolean placing = m != null && (m.kind == Menu.Kind.AMOUNT || m.kind == Menu.Kind.BUY_PRICE || m.kind == Menu.Kind.SELL_PRICE
                || m.kind == Menu.Kind.CONFIRM_BUY || m.kind == Menu.Kind.CONFIRM_SELL);
        if (slotsFull() && (placing || (m != null && m.kind == Menu.Kind.ITEM))) {
            // selling instantly needs no slot: on the page of something the guide sells instantly, say that instead
            if (!placing) {
                Stock.Item here = instantHere(m);
                if (here != null) return instantSell(m, here, invFull || Stock.freeSlots() == 0);
            }
            boolean anyFilled = claim != null;
            return new Step(closeSlot(m), "Order slots full", List.of(anyFilled ? "Claim " + claim.name + " first to free a slot"
                    : "Claim a filled order or cancel one first", "This order can't be placed yet"), Tone.WARN, null, null, ordersCommand(), List.of());
        }

        // halfway through placing an order: finish it before anything else interrupts
        if (m != null && (m.kind == Menu.Kind.SELL_PRICE || m.kind == Menu.Kind.CONFIRM_SELL) && sellKey != null)
            return sell(m, displayNames.getOrDefault(sellKey, sellKey), toSell.get(sellKey));
        if (m != null && (m.kind == Menu.Kind.AMOUNT || m.kind == Menu.Kind.BUY_PRICE || m.kind == Menu.Kind.CONFIRM_BUY)) {
            Flip p = currentPick();
            if (p != null) return buy(m, p);
        }

        // claiming needs inventory space: make room first (sell stock, throw junk)
        if (claim != null && claim.side == Orders.Side.BUY && (invFull || Stock.freeSlots() == 0)) {
            Step room = stockStep(m, true);
            if (room != null) return room;
        }
        if (claim != null && (m == null || m.kind != Menu.Kind.ITEM)) { stepItem = claim.id; return goToOrders(m, "Claim " + claim.name); }
        if (sellKey != null && slotsFull()) return goToOrders(m, "Order slots full",
                "Claim or cancel an order to make room to sell " + displayNames.getOrDefault(sellKey, sellKey));
        if (sellKey != null) return sell(m, displayNames.getOrDefault(sellKey, sellKey), toSell.get(sellKey));
        // just cancelled one: the orders menu sends you to buy the next flip before the next cancel, so do the same
        // here (otherwise this sends you back to the orders, and that sends you out again)
        boolean cancelNext = !(cancelCooling() && currentPick() != null);
        if (fix != null && cancelNext) { stepItem = fix.id; return goToOrders(m, (fix.matched ? "Matched: " : "Undercut: ") + fix.name); }
        if (drop != null && cancelNext && pull(drop)) return goToOrders(m, "Cancel " + drop.name, pullWhy(drop));
        if (drop != null && cancelNext) return goToOrders(m, "Undercut: " + drop.name, drop.side == Orders.Side.SELL
                ? "Small order blocking a slot a better flip needs. Cancel it; the items come back to sell"
                : "Not worth outbidding now. Cancel it to free " + Text.coins(drop.amount * drop.price) + " and a slot");

        // orders fill while nobody's watching: look at them regularly, and always when there's nothing else to do
        Flip pick = currentPick();
        double since = Orders.minutesSinceRead();
        boolean haveOrders = !Orders.mine().isEmpty();
        if (!Orders.seen()) return goToOrders(m, "Check your orders", "So I know what you have open");
        if (haveOrders && since >= Store.settings.checkEveryMinutes)
            return goToOrders(m, "Check your orders", "Last looked " + Text.minutes(since / 60) + " ago. Claim what filled");
        // items sitting in your inventory are coins doing nothing: sell them when idle, or first if they're worth a lot
        // a shop trip when it's worth one, or when there's nothing better to do
        double npcCoins = 0;
        for (Stock.Item it : npcItems()) npcCoins += it.units() * Poller.npcPrice(it.id());
        if (npcCoins > 0 && (pick == null || npcCoins > 5_000_000 || Stock.freeSlots() < 5)) {
            Step n = npcStep(m);
            if (n != null) return n;
        }
        if (pick == null || stockValue() > 250_000) {
            Step st = stockStep(m, false);
            if (st != null) return st;
        }
        if (pick == null) return waiting(m);
        long cd = cooldownUntil - System.currentTimeMillis();
        if (cd > 0) {
            int secs = (int) (cd / 1000);
            return new Step(m != null && m.isBazaar() ? closeSlot(m) : -1, "Order cooldown",
                    List.of("Hypixel allows new orders in 0:" + String.format("%02d", Math.min(59, secs)), "Next: buy " + pick.name()),
                    Tone.WARN, null, null, bz(pick.name()), List.of());
        }
        return buy(m, pick);
    }

    /** Nothing to do right now: say so, say why, and if you're in a menu, tell you to leave it. */
    private static Step waiting(Menu m) {
        boolean inMenu = m != null && m.isBazaar();
        List<String> d = new ArrayList<>();
        String head = "Waiting for fills";
        if (CashOut.on()) {
            boolean offers = !Orders.mine().isEmpty();
            if (!offers && LossGuard.asking().isEmpty()) CashOut.finished(); else CashOut.working();
            head = offers ? "Waiting for your sell offers" : LossGuard.asking().isEmpty() ? "Cashed out" : "Waiting for your answer";
            d.add(offers ? Orders.mine().size() + " up, " + Text.coins(CashOut.offersWorth()) + " when they sell" : Text.coins(Store.settings.purse) + " in your purse");
            if (!offers && !LossGuard.holding().isEmpty()) d.add("Holding " + LossGuard.holding().size() + " (below cost)");
            if (!offers) d.add("To buy again: Stop on the panel, or /bzedge cashout");
        } else d.add(waitReason());
        for (LossGuard.Loss l : LossGuard.asking()) { d.add("Sell " + l.name() + " at a loss (" + l.amount() + ")? Choose on the panel"); break; }
        if (Limit.noSell()) d.add("Leave your sell offers up: they still fill, but can't be relisted today");
        if (coopNote() != null) d.add(coopNote());
        String keep = stockNote();
        if (keep != null) d.add(keep);
        if (warNote() != null) d.add(warNote());
        if (ignoredNote() != null) d.add(ignoredNote());
        if (!Orders.mine().isEmpty()) {
            double left = Math.max(0, Store.settings.checkEveryMinutes * 60 - Orders.minutesSinceRead() * 60);
            d.add("Check again in " + (int) (left / 60) + ":" + String.format("%02d", (int) (left % 60)));
        } else if (!CashOut.on()) d.add("Check back in a few minutes");
        return new Step(inMenu ? closeSlot(m) : -1, inMenu ? "Exit this menu" : head, d, Tone.GOOD, null, null, ordersCommand(), List.of());
    }

    /** No room for another order right now. */
    public static boolean slotsFull() {
        return Orders.limitHit() || Orders.mine().size() >= Store.settings.orderSlots;
    }

    /** Hypixel's Close button in this menu (the barrier), or -1. */
    private static int closeSlot(Menu m) {
        if (m == null) return -1;
        for (Menu.SlotText s : m.slots) if (s.nameKey().equals("close")) return s.index();
        Menu.SlotText s = m.find("close");
        return s == null ? -1 : s.index();
    }

    /** Why there's nothing new to place, in plain words. */
    public static String waitReason() {
        Poller.Snapshot s = Poller.snapshot();
        int free = Store.settings.orderSlots - Orders.mine().size();
        if (Limit.noSell() || Limit.noBuy() || Limit.savingForSells()) return Limit.note();
        if (free <= 0) return "All order slots in use";
        if (Store.settings.purse < 50_000) return "All your coins are in orders";
        if (s != null && s.plan().limitedBy().startsWith("coins")) return "Not enough free coins for a good flip";
        return "Nothing worth placing right now";
    }

    /** Relisting costs a few clicks; it's worth it when enough coins depend on it. */
    private static boolean worthFixing(Orders.Order o) {
        if (o.id == null) return true;
        double stake = stake(o);
        if (o.side == Orders.Side.SELL) return stake >= 10_000;          // a sell offer that isn't first won't sell
        return liveFor(o) != null && stake >= 25_000;
    }

    /** Why an undercut normally left alone is worth fixing now. */
    private static String inWarOrSmall(Orders.Order o) {
        double st = stake(o);
        String worth = st > 1e15 ? "" : " (" + Text.coins(st) + ")"; // no price: no number
        return (Tracker.placedRecently(o.side, o.name, 12) >= 3 ? "Undercut a lot" : "Small") + worth + ", but nothing else needs you right now";
    }

    /** Coins riding on an order: a buy order's expected profit, a sell offer's value. */
    private static double stake(Orders.Order o) {
        Poller.Snapshot s = Poller.snapshot();
        Market.Product p = s == null || o.id == null ? null : s.market().products.get(o.id);
        if (Double.isNaN(o.price)) return Double.MAX_VALUE;
        double tax = Store.settings.tax();
        long left = Math.max(1, o.amount - Math.max(0, o.filled));
        if (o.side == Orders.Side.SELL) return left * o.price * (1 - tax); // what it's worth doesn't need the market
        if (p == null) return Double.MAX_VALUE;
        return left * (Poller.sellNow(p) - o.price);
    }

    /** You clicked the other Create button: point at Go Back (or Close), and say which button was meant. */
    private static Step wrongButton(Menu m, String name, String why, String meant) {
        Menu.SlotText back = m.find("go back");
        int slot = back != null ? back.index() : closeSlot(m);
        return new Step(slot, "Wrong button: go back", List.of(why, "Go back, then click " + meant), Tone.WARN, null, null,
                bz(name), List.of());
    }

    /** Keeps leading the buy or sell you're in the middle of. */
    private static Step continueFlow(Menu m, long now) {
        if (flowId == null && flowName == null) return null;
        if (now > flowUntil || (m == null && now - lastInBazaar > 10_000)) { endFlow(); return null; }
        // the other Create button: a buy menu while selling, or a sell menu while buying. Back out, don't carry on
        boolean buyMenu = m != null && (m.kind == Menu.Kind.AMOUNT || m.kind == Menu.Kind.BUY_PRICE || m.kind == Menu.Kind.CONFIRM_BUY);
        boolean sellMenu = m != null && (m.kind == Menu.Kind.SELL_PRICE || m.kind == Menu.Kind.CONFIRM_SELL);
        if (flowSell && buyMenu) return wrongButton(m, flowName, "This is a buy order, but you're selling " + flowName, "Create Sell Offer");
        if (!flowSell && sellMenu) {
            String nm = flowName != null ? flowName : (flowId == null ? "it" : Poller.snapshot() == null ? flowId : Poller.snapshot().finder().name(flowId));
            if (!toSell.containsKey(Poller.nameKey(nm)))
                return wrongButton(m, nm, "This is a sell offer, but you're buying " + nm, "Create Buy Order");
        }
        if (flowSell && isGuarded(flowName) && !sellMenu) { endFlow(); return null; } // something else first
        if (flowSell && !sellMenu && LossGuard.blocks(flowName, toSell.getOrDefault(Poller.nameKey(flowName), 1L))) { endFlow(); return null; }
        if (!flowSell && CashOut.on()) { endFlow(); return null; }
        if (flowSell ? Limit.noSell() : Limit.noBuy()) { endFlow(); return null; }
        if (flowSell) {
            // a sell offer needs a slot too: if the last one went (say, to a buy order) mid-way, stop steering you to
            // list it; the full-slots steps take over, and this picks up again once one frees
            if (slotsFull()) return null;
            if (m == null || m.kind == Menu.Kind.BAZAAR || m.kind == Menu.Kind.ITEM || m.kind == Menu.Kind.SELL_PRICE
                    || m.kind == Menu.Kind.CONFIRM_SELL) {
                Long q = toSell.get(Poller.nameKey(flowName));
                if (q == null) { endFlow(); return null; }
                return sell(m, flowName, q);
            }
            return null;
        }
        if (m == null || m.kind == Menu.Kind.BAZAAR || m.kind == Menu.Kind.ITEM || m.kind == Menu.Kind.AMOUNT
                || m.kind == Menu.Kind.BUY_PRICE || m.kind == Menu.Kind.CONFIRM_BUY) {
            if (skipped.contains(flowId)) { endFlow(); return null; }
            if (slotsFull()) return null; // no slot for it: the full-slots steps take over, and this picks up again once one frees
            Flip f = liveFor(flowId);
            Poller.Snapshot s = Poller.snapshot();
            if (f != null && s != null && f.cost() > Store.settings.purse * 0.99)
                f = sized(f, Store.settings.purse * 0.99);
            f = saver(f);
            if (f == null) { endFlow(); return null; }
            return buy(m, f);
        }
        return null;
    }

    private static double stockValue() {
        double v = 0;
        for (Stock.Item it : Stock.scan()) if (it.action() != Stock.Action.JUNK && !Poller.npcBetter(it.id())) v += Math.max(it.instantValue(), it.offerValue());
        return v;
    }

    /**
     * Selling what's in your inventory. {@code needRoom}: claiming is blocked by a full inventory, so junk counts too
     * (throw it away). Returns null when there's nothing worth doing.
     */
    /** Inventory items worth listing as a sell offer (far more than selling instantly) while every slot is taken. */
    private static List<Stock.Item> waitingForSlot() {
        List<Stock.Item> out = new ArrayList<>();
        if (!slotsFull() || Limit.noSell()) return out;
        for (Stock.Item it : Stock.scan()) if (it.action() != Stock.Action.JUNK && it.offerGain() >= Stock.OFFER_GAIN && !Poller.npcBetter(it.id())
                && !LossGuard.blocks(it.name(), it.units())) out.add(it);
        return out;
    }

    /** "10x Wild Hog Shard: sell offer when a slot frees (4.3m, instantly only 1.1m)", or null. */
    private static String stockNote() {
        List<Stock.Item> w = waitingForSlot();
        if (w.isEmpty()) return null;
        Stock.Item it = w.get(0);
        String more = w.size() > 1 ? " (+" + (w.size() - 1) + " more)" : "";
        return "Keep " + it.units() + "x " + it.name() + more + ": sell offer when a slot frees (" + Text.coins(it.offerValue())
                + ", instantly only " + Text.coins(it.instantValue()) + ")";
    }

    private static Step stockStep(Menu m, boolean needRoom) {
        if (needRoom) { Step n = npcStep(m); if (n != null) return n; }
        if (Limit.noSell()) return needRoom ? new Step(-1, "Inventory full", List.of("Daily sell limit reached: nothing can be sold for " + Limit.resetIn()),
                Tone.WARN, null, null, ordersCommand(), List.of()) : null;
        List<Stock.Item> items = Stock.scan();
        for (Stock.Item it : items) {
            if (it.action() == Stock.Action.JUNK || Poller.npcBetter(it.id()) || isGuarded(it.name()) || LossGuard.blocks(it.name(), it.units())) continue;
            // worth far more as an offer and no slot to list it: never dump it instantly, wait for a slot
            if (slotsFull() && it.offerGain() >= Stock.OFFER_GAIN) continue;
            if (!needRoom && Math.max(it.instantValue(), it.offerValue()) < 20_000) continue;
            if (it.action() == Stock.Action.OFFER && !slotsFull()) {
                toSell.put(Poller.nameKey(it.name()), it.units());
                displayNames.put(Poller.nameKey(it.name()), it.name());
                return sell(m, it.name(), it.units());
            }
            return instantSell(m, it, needRoom);
        }
        if (needRoom) for (Stock.Item it : items) {
            if (it.action() != Stock.Action.JUNK) continue;
            int slot = m == null ? -1 : m.invSlotIndex(it.firstSlot());
            return new Step(slot, "Throw away " + it.units() + "x " + it.name(), List.of("Worth only " + Text.coins(it.instantValue())
                    + ": not worth selling", "Hover it in your inventory and press Q (Ctrl+Q for the stack)"), Tone.WARN, null, null,
                    ordersCommand(), List.of());
        }
        if (needRoom) return new Step(-1, "Inventory full", List.of("Make room to claim: move or drop something you don't need"),
                Tone.WARN, null, null, ordersCommand(), List.of());
        return null;
    }

    /**
     * The inventory item this item page is for, when slots are full and the guide would sell it instantly (the same
     * rule as stockStep: not junk, worth 20k+, and an offer wouldn't earn enough more to be worth waiting). Else null.
     */
    private static Stock.Item instantHere(Menu m) {
        if (Limit.noSell() || m == null || m.kind != Menu.Kind.ITEM || m.title == null) return null;
        for (Stock.Item it : Stock.scan()) {
            if (it.action() == Stock.Action.JUNK || it.offerGain() >= Stock.OFFER_GAIN || Poller.npcBetter(it.id()) || LossGuard.blocks(it.name(), it.units())) continue;
            if (Math.max(it.instantValue(), it.offerValue()) < 20_000) continue;
            if (onItemPage(m, it.name())) return it;
        }
        return null;
    }

    /** Selling a stock item straight away (no order slot), when an offer wouldn't earn enough more to be worth one. */
    private static Step instantSell(Menu m, Stock.Item it, boolean needRoom) {
        stepItem = it.id();
        String head = "Sell " + it.units() + "x " + it.name() + " instantly";
        List<String> d = new ArrayList<>(List.of("About " + Text.coins(it.instantValue()) + (needRoom ? ", and frees inventory space"
                : ". An offer would only add " + Text.coins(Math.max(0, it.offerGain())))));
        if (slotsFull()) d.add("Selling instantly needs no order slot");
        String prefill = bz(it.name());
        if (m != null && m.isBazaar()) {
            if (m.kind == Menu.Kind.BAZAAR) {
                Menu.SlotText s = m.findItem(it.name());
                if (s != null) return new Step(s.index(), "Click " + it.name(), List.of(head), Tone.NORMAL, null, null, prefill, List.of());
            }
            if (m.kind == Menu.Kind.ITEM) {
                Menu.SlotText s = m.find("sell instantly");
                if (s != null) return new Step(s.index(), "Click Sell Instantly", d, Tone.NORMAL, null, null, prefill, List.of());
            }
        }
        return new Step(-1, head, d, Tone.NORMAL, null, null, prefill, List.of());
    }

    /** The command that opens your bazaar orders directly (settings: /managebazaarorders or /bz). */
    public static String ordersCommand() {
        String c = Store.prefs.ordersCommand;
        return "/" + (c == null || c.isBlank() ? "managebazaarorders" : c);
    }

    private static Step goToOrders(Menu m, String why) { return goToOrders(m, why, null); }

    private static Step goToOrders(Menu m, String why, String reason) {
        List<String> d = new ArrayList<>();
        if (reason != null) d.add(reason);
        if (m != null && m.isBazaar()) {
            Menu.SlotText s = m.find("manage orders");
            if (s == null) s = m.find("bazaar orders");
            if (s != null) { d.add("Click Manage Orders"); return new Step(s.index(), why, d, Tone.NORMAL, null, null, ordersCommand(), List.of()); }
        }
        d.add("Middle click or /flip opens them");
        return new Step(-1, why, d, Tone.NORMAL, null, null, ordersCommand(), List.of());
    }

    // ------------------------------------------------------------------ buying

    private static Step buy(Menu m, Flip f) {
        stepItem = f.id();
        if (m != null && m.isBazaar() && m.kind != Menu.Kind.ORDERS && m.kind != Menu.Kind.ORDER_OPTIONS) {
            flowId = f.id(); flowName = f.name(); flowSell = false;
            flowUntil = System.currentTimeMillis() + 45_000;
        }
        String head = "Buy " + f.qty() + "x " + f.name();
        String nums = Text.price(f.buyPrice()) + " each, " + Text.coins(f.cost()) + " total, +" + Text.coins(f.profit())
                + (f.kind() == Flip.Kind.NPC_ORDER ? " at a shop (" + Text.price(f.sellPrice()) + " each)" : "");
        String prefill = bz(f.name());
        if (m == null || !m.isBazaar())
            return new Step(-1, head, List.of(nums, "Type /flip"),
                    Tone.NORMAL, null, null, prefill, List.of());
        switch (m.kind) {
            case BAZAAR -> {
                Menu.SlotText s = m.findItem(f.name());
                if (s != null) return step(s, "Click " + f.name(), List.of(nums), null, null, prefill);
                Menu.SlotText search = m.find("search");
                if (search != null) {
                    // search the name without its level; already on the results of a search for it and it isn't
                    // there: the game spells it differently, so try something shorter (and pick it from the results)
                    String typed = searchedFor(m, f.name()) ? searchedText(m) : null;
                    String shorter = null;
                    if (typed != null) for (String c : new String[]{dev.bazaaredge.engine.Names.searchName(f.name()),
                            dev.bazaaredge.engine.Names.searchWord(f.name())})
                        if (c != null && c.length() < typed.length()) { shorter = c; break; }
                    if (shorter != null) return step(search, "Search for " + shorter, List.of("Nothing found for \"" + typed + "\"", nums),
                            shorter, "item name", "/bz " + shorter);
                    String look = dev.bazaaredge.engine.Names.searchName(f.name());
                    return step(search, "Search for " + look, List.of(nums), look, "item name", prefill);
                }
                return new Step(-1, head, List.of(nums, "Type /flip"), Tone.NORMAL, null, null, prefill, List.of());
            }
            case ITEM -> {
                String pageItem = pageItem(m);
                if (pageItem != null && !Poller.nameKey(pageItem).equals(Poller.nameKey(f.name())) && m.findItem(f.name()) == null)
                    return new Step(-1, "Wrong item: " + pageItem,
                            List.of("Type /flip for " + f.name()), Tone.WARN, null, null, prefill, List.of());
                // live check: if the page's cheapest offer is now at or below the plan's buy price, the plan is stale
                Menu.SlotText instant = m.find("buy instantly");
                double insta = instant == null ? Double.NaN : Menu.offeredPrice(instant);
                if (!Double.isNaN(insta) && f.buyPrice() >= insta) {
                    skip(f.id());
                    Poller.replan();
                    return new Step(-1, "Prices moved on " + f.name(), List.of("It now sells for " + Text.price(insta)
                            + ", under the plan's buy price. Skipped it", "Middle click or /flip for the next one"),
                            Tone.WARN, null, null, "/bz", List.of());
                }
                Menu.SlotText s = m.find("create buy order");
                if (s != null) return step(s, "Click Create Buy Order", List.of(head, nums), null, null, prefill);
            }
            case AMOUNT -> {
                for (Menu.SlotText s : m.slots) {
                    if (s.nameHas("custom amount")) return step(s, "Custom Amount: " + f.qty(),
                            List.of(head), String.valueOf(f.qty()), "amount", prefill);
                }
            }
            case BUY_PRICE -> {
                // the menu's own "+0.1" option is the live best price (the price feed can be 20+ s old)
                Menu.SlotText best = liveOption(m);
                double bp = best == null ? Double.NaN : Menu.offeredPrice(best);
                if (!Double.isNaN(bp)) {
                    double unit = f.sellPrice() * (1 - Store.settings.tax()) - bp;
                    if (unit <= 0) {
                        skip(f.id());
                        Poller.replan();
                        return new Step(closeSlot(m), "Margin gone on " + f.name(), List.of("The live price " + Text.price(bp)
                                + " leaves no profit. Skipped it", "Middle click or /flip for the next one"), Tone.WARN, null, null, "/bz", List.of());
                    }
                    String note = Math.abs(bp - f.buyPrice()) > 0.05 ? " (plan said " + Text.price(f.buyPrice()) + ")" : "";
                    return step(best, "Click " + best.name(), List.of(head, "Live price " + Text.price(bp) + note + ", +"
                            + Text.coins(unit * f.qty()) + " if it all sells"), null, null, prefill);
                }
                for (Menu.SlotText s : m.slots) {
                    double offered = Menu.offeredPrice(s);
                    if (!Double.isNaN(offered) && Math.abs(offered - f.buyPrice()) < 0.05)
                        return step(s, "Click " + s.name(), List.of(head), null, null, prefill);
                }
                Menu.SlotText s = m.find("custom price");
                if (s != null) return step(s, "Custom Price: " + Text.price(f.buyPrice()),
                        List.of(head), Text.price(f.buyPrice()), "price per unit", prefill);
            }
            case CONFIRM_BUY -> {
                Menu.SlotText s = confirmSlot(m, "buy order");
                if (s != null) {
                    List<String> d = new ArrayList<>(List.of(head));
                    Tone tone = Tone.GOOD;
                    double offered = Menu.offeredPrice(s);
                    if (!Double.isNaN(offered) && Math.abs(offered - f.buyPrice()) / Math.max(1, f.buyPrice()) > 0.2) {
                        Menu.SlotText back = m.find("go back");
                        return new Step(back == null ? closeSlot(m) : back.index(), "Wrong price: go back",
                                List.of("This order is at " + Text.price(offered) + " but the item goes for about " + Text.price(f.buyPrice()),
                                        "Go back and pick the live best-price button"), Tone.WARN, null, null, prefill, List.of());
                    }
                    if (!Double.isNaN(offered) && Math.abs(offered - f.buyPrice()) > 0.05) {
                        d.add("Live price " + Text.price(offered) + " (plan said " + Text.price(f.buyPrice()) + ")");
                    }
                    return new Step(s.index(), "Confirm", d, tone, null, null, prefill, List.of());
                }
            }
            default -> {}
        }
        return new Step(-1, head, List.of(nums, "Type /flip"), Tone.NORMAL, null, null, prefill, List.of());
    }

    // ------------------------------------------------------------------ selling

    private static Step sell(Menu m, String name, long qty) {
        stepItem = Poller.idForName(name);
        if (m != null && m.isBazaar() && m.kind != Menu.Kind.ORDERS && m.kind != Menu.Kind.ORDER_OPTIONS) {
            flowId = null; flowName = name; flowSell = true;
            flowUntil = System.currentTimeMillis() + 45_000;
        }
        String id = Poller.idForName(name);
        Poller.Snapshot snap = Poller.snapshot();
        Market.Product p = snap == null || id == null ? null : snap.market().products.get(id);
        double price = p == null || p.topAsk() <= 0 ? Double.NaN : Math.round((p.topAsk() - 0.1) * 10) / 10.0;
        String head = "Sell " + qty + "x " + name;
        List<String> d = new ArrayList<>();
        Tone tone = Tone.NORMAL;
        if (!Double.isNaN(price)) {
            d.add("Offer at " + Text.price(price) + " each");
            Tracker.ItemBook b = Tracker.held(name);
            if (b != null && b.held > 0) {
                double unitCost = b.heldCost / b.held;
                double net = price * (1 - Store.settings.tax());
                if (net < unitCost) {
                    d.add("Below your cost (" + Text.price(unitCost) + ")");
                    tone = Tone.WARN;
                } else d.add("About +" + Text.coins((net - unitCost) * qty) + " after tax");
            }
        }
        String prefill = bz(name);
        String priceText = Double.isNaN(price) ? null : Text.price(price);
        if (m == null || !m.isBazaar())
            return new Step(-1, head, plus(d, "Type /flip"), tone, null, null, prefill, List.of());
        switch (m.kind) {
            case BAZAAR -> {
                Menu.SlotText s = m.findItem(name);
                if (s != null) return new Step(s.index(), "Click " + name, plus(d, head), tone, null, null, prefill, List.of());
            }
            case ITEM -> {
                Menu.SlotText s = m.find("create sell offer");
                if (s != null && onItemPage(m, name)) return new Step(s.index(), "Click Create Sell Offer", plus(d, head), tone, null, null, prefill, List.of());
            }
            case SELL_PRICE -> {
                Menu.SlotText best = liveOption(m);
                if (isGuarded(name)) return guardedStep(m, best, price);
                if (best != null && !Double.isNaN(Menu.offeredPrice(best))) {
                    // the notes go by the live price, not the price data's (which can be well behind it)
                    double live = Menu.offeredPrice(best);
                    LossGuard.livePrice(name, live * (1 - Store.settings.tax()));
                    if (LossGuard.blocks(name, qty)) return lossStep(m, name, qty, prefill);
                    List<String> ld = new ArrayList<>();
                    Tone lt = Tone.NORMAL;
                    ld.add("Live price " + Text.price(live));
                    if (!Double.isNaN(price) && live < price * 0.8) {
                        ld.add("Down from " + Text.price(price) + " a moment ago");
                        lt = Tone.WARN;
                    }
                    Tracker.ItemBook b = Tracker.held(name);
                    if (b != null && b.held > 0) {
                        double unitCost = b.heldCost / b.held;
                        double net = live * (1 - Store.settings.tax());
                        if (net < unitCost) { ld.add("Below your cost (" + Text.price(unitCost) + ")"); lt = Tone.WARN; }
                        else ld.add("About +" + Text.coins((net - unitCost) * qty) + " after tax");
                    }
                    return new Step(best.index(), "Click " + best.name(), ld, lt, null, null, prefill, List.of());
                }
                if (priceText != null) for (Menu.SlotText s : m.slots) {
                    double offered = Menu.offeredPrice(s);
                    if (!Double.isNaN(offered) && Math.abs(offered - price) < 0.05)
                        return new Step(s.index(), "Click " + s.name(), plus(d, head), tone, null, null, prefill, List.of());
                }
                Menu.SlotText s = m.find("custom price");
                if (s != null && priceText != null)
                    return new Step(s.index(), "Custom Price: " + priceText, plus(d, head), tone, priceText,
                            "price per unit", prefill, List.of());
            }
            case CONFIRM_SELL -> {
                if (isGuarded(name)) return guardedStep(m, null, price);
                if (LossGuard.blocks(name, qty)) return lossStep(m, name, qty, prefill);
                Menu.SlotText s = confirmSlot(m, "sell offer");
                if (s != null) return new Step(s.index(), "Confirm", plus(d, head), Tone.GOOD, null, null, prefill, List.of());
            }
            default -> {}
        }
        if (m.kind != Menu.Kind.SELL_PRICE && m.kind != Menu.Kind.CONFIRM_SELL) {
            Step inv = clickInInventory(m, name, plus(d, head), tone, prefill, List.of());
            if (inv != null) return inv;
        }
        return new Step(-1, head, plus(d, "Type /flip"), tone, null, null, prefill, List.of());
    }

    /** Selling here would lose real money and you haven't said to: point out of the menu and say what the choices are. */
    private static Step lossStep(Menu m, String name, long qty, String prefill) {
        LossGuard.Loss l = LossGuard.loss(name, qty);
        return new Step(closeSlot(m), "Sells at a loss: exit or choose", l == null ? List.of() : LossGuard.lines(l), Tone.WARN, null, null, prefill, List.of());
    }

    /** Market Guard refused this price: say why and what the choices are, instead of pointing at a button that won't work. */
    private static Step guardedStep(Menu m, Menu.SlotText best, double dataPrice) {
        List<String> d = new ArrayList<>();
        double live = best == null ? (Double.isNaN(liveMenuPrice) ? Double.NaN : liveMenuPrice) : Menu.offeredPrice(best);
        if (!Double.isNaN(live) && !Double.isNaN(dataPrice) && live < dataPrice * 0.9)
            d.add("This menu's live price is " + Text.price(live) + ", but price data still says " + Text.price(dataPrice));
        else d.add("Its price data is behind this menu's live price");
        d.add("Exit: the guide lists other things and comes back when new prices arrive");
        d.add("Only if you trust the live price: hold Ctrl and click");
        return new Step(closeSlot(m), "Market Guard blocked it: exit", d, Tone.WARN, null, null, ordersCommand(), List.of());
    }

    /**
     * The menu slot showing your own copy of this item (inventory or hotbar), or -1. Clicking your item in any bazaar
     * menu opens that item's bazaar page, which is quicker than leaving the menu and typing /bz.
     */
    private static int invSlotFor(Menu m, String name) {
        net.minecraft.client.Minecraft mc = net.minecraft.client.Minecraft.getInstance();
        if (mc.player == null || m == null || name == null) return -1;
        String want = Poller.nameKey(name);
        net.minecraft.world.entity.player.Inventory inv = mc.player.getInventory();
        for (int i = 0; i < 36; i++) {
            net.minecraft.world.item.ItemStack st = inv.getItem(i);
            if (st.isEmpty()) continue;
            if (!Poller.nameKey(Stock.nameOf(st)).equals(want)) continue;
            int idx = m.invSlotIndex(i);
            if (idx >= 0) return idx;
        }
        return -1;
    }

    /**
     * Whether this item page is for {@code name}: the item shows in the menu, or the title names it. Titles get cut
     * short ("Torrhus Canyon -> Jumbo Pot o"), so a cut title that starts the name counts too.
     */
    private static boolean onItemPage(Menu m, String name) {
        if (m.title == null) return true;
        if (m.findItem(name) != null) return true;
        String tail = m.title.replaceAll(".*[>➜]", "").replaceAll("(\\.\\.\\.|…)$", "").trim().toLowerCase(java.util.Locale.ROOT);
        String want = name.trim().toLowerCase(java.util.Locale.ROOT);
        return !tail.isEmpty() && (want.equals(tail) || want.startsWith(tail) || Poller.nameKey(tail).equals(Poller.nameKey(want)));
    }

    /**
     * Whether this menu is the results of a search for {@code name}: the title quotes what was searched
     * ('Bazaar ➜ "Bobbin Time III"', cut short when long), and that's the start of the name.
     */
    private static boolean searchedFor(Menu m, String name) {
        String typed = searchedText(m);
        return typed != null && name.trim().toLowerCase(java.util.Locale.ROOT).startsWith(typed);
    }

    /** What the search in this menu's title was for, lower case, or null when it isn't search results. */
    private static String searchedText(Menu m) {
        if (m.title == null) return null;
        int q = m.title.indexOf('"');
        if (q < 0) return null;
        String typed = m.title.substring(q + 1).replaceAll("[\"…]|\\.\\.\\.$", "").trim().toLowerCase(java.util.Locale.ROOT);
        return typed.isEmpty() ? null : typed;
    }

    /** The /bz command for an item: its name without the level, which the bazaar search can't find. */
    private static String bz(String name) { return "/bz " + dev.bazaaredge.engine.Names.searchName(name); }

    /** "Click Alligator Skin in your inventory", or null when it isn't there. */
    private static Step clickInInventory(Menu m, String name, List<String> d, Tone tone, String prefill, List<Mark> marks) {
        if (cantTrade(name)) return null;
        int idx = invSlotFor(m, name);
        if (idx < 0) return null;
        stepItem = Poller.idForName(name);
        invClickName = name;
        invClickAt = System.currentTimeMillis();
        return new Step(idx, "Click " + name + " in your inventory", plus(d, "Opens its bazaar page"), tone, null, null, prefill, marks);
    }

    // ------------------------------------------------------------------ your orders

    private static Step ordersMenu(Menu m, Orders.Order claim, Orders.Order fix, Orders.Order drop) {
        List<Mark> marks = new ArrayList<>();
        for (Orders.Order o : Orders.managed()) {
            if (o.slotIndex < 0) continue;
            if (o.claimable || o.full()) marks.add(new Mark(o.slotIndex, GREEN, "filled"));
            else if (o.undercut()) marks.add(new Mark(o.slotIndex, RED, "undercut"));
        }
        // Hypixel refused to claim items for lack of space (a big order fills your inventory on the first claim): make
        // room first, starting with what's already claimed and waiting to be listed, then claim the rest
        if (claim != null && claim.slotIndex >= 0 && claim.side == Orders.Side.BUY && (invFull || Stock.freeSlots() == 0)) {
            if (!slotsFull()) for (Map.Entry<String, Long> e : listable().entrySet()) {
                String nm = displayNames.getOrDefault(e.getKey(), e.getKey());
                Step s = clickInInventory(m, nm, List.of("Inventory full: list these to make room",
                        "Then claim the rest of " + claim.name), Tone.NORMAL, bz(nm), marks);
                if (s != null) return s;
            }
            // no slot to list them in: free one by cancelling the order that's least worth keeping
            Orders.Order free = drop != null ? drop : fix;
            if (slotsFull() && !listable().isEmpty() && free != null && free.slotIndex >= 0) {
                intendedOrder = free;
                stepItem = free.id;
                String nm = displayNames.getOrDefault(listable().keySet().iterator().next(), "");
                return new Step(free.slotIndex, "Cancel " + free.name, List.of("Undercut anyway: frees a slot to list " + nm,
                        "Inventory full: the rest of " + claim.name + " can't be claimed yet"), Tone.WARN, null, null, ordersCommand(), marks);
            }
            return stockStep(m, true);
        }
        if (claim != null && claim.slotIndex >= 0) {
            intendedOrder = claim;
            stepItem = claim.id;
            String what = claim.side == Orders.Side.BUY ? "items" : "coins";
            List<String> cd = new ArrayList<>(List.of("Filled " + claim.filled + "/" + claim.amount + ", collects the " + what));
            if (!claim.mine) cd.add("Co-op order" + (claim.by == null ? "" : " (" + claim.by + ")"));
            return new Step(claim.slotIndex, "Claim " + claim.name, cd, Tone.GOOD, null, null, ordersCommand(), marks);
        }
        // another cancel now would sit out Hypixel's cooldown: relist something first (what you just cancelled, or
        // anything claimed), and the cooldown is over by the time you come back for the next cancel
        // (no timer: after a cancel, relisting comes next until you place an order, so the step never jumps under you)
        int freeNow = Store.settings.orderSlots - Orders.mine().size();
        boolean cancelCooling = cancelCooling();
        if ((fix != null || drop != null) && lastCancelAt > 0 && System.currentTimeMillis() - lastCancelAt < 30_000) {
            StringBuilder inv = new StringBuilder();
            for (String k : toSell.keySet()) {
                String nm = displayNames.getOrDefault(k, k);
                inv.append(nm).append(cantTrade(nm) ? "(can't trade)" : invSlotFor(m, nm) >= 0 ? "(in inv)" : "(not in inv)").append(' ');
            }
            String why = "cancel " + (System.currentTimeMillis() - lastCancelAt) + "ms ago, placed since: " + (Orders.addedAt() >= lastCancelAt)
                    + ", free slots " + freeNow + " (" + Orders.mine().size() + "/" + Store.settings.orderSlots + "), toSell: " + inv
                    + "pick: " + (currentPick() == null ? "none" : currentPick().name()) + ", next cancel: " + (fix != null ? fix.name : drop.name);
            if (!why.replaceAll("\\d+ms", "").equals(lastGapLog)) {
                lastGapLog = why.replaceAll("\\d+ms", "");
                dev.bazaaredge.BazaarEdge.LOG.info("[cancel-gap] " + why);
            }
        }
        if (cancelCooling && (fix != null || drop != null)) {
            for (Map.Entry<String, Long> e : listable().entrySet()) {
                String nm = displayNames.getOrDefault(e.getKey(), e.getKey());
                Step inv = clickInInventory(m, nm, List.of("Relist " + e.getValue() + "x now: another cancel straight away has to wait",
                        "Then come back for the next one"), Tone.NORMAL, bz(nm), marks);
                if (inv != null) return inv;
            }
            Flip next = currentPick();
            if (next != null)
                return new Step(closeSlot(m), "Exit this menu", List.of("Next: buy " + next.name() + ", then come back",
                        "Another cancel straight away has to wait"), Tone.NORMAL, null, null, bz(next.name()), marks);
        }
        if (fix != null && fix.slotIndex >= 0) {
            intendedOrder = fix;
            stepItem = fix.id;
            String better = betterPrice(fix);
            List<String> fd = new ArrayList<>(List.of((fix.mine ? "Yours " : "Co-op" + (fix.by == null ? "" : " (" + fix.by + ")") + ": ")
                    + Text.price(fix.price) + ". Cancel, then relist" + (better == null ? "" : " at " + better)));
            if (isIdleFix(fix)) fd.add(inWarOrSmall(fix));
            return new Step(fix.slotIndex, (fix.matched ? "Matched: " : "Undercut: ") + fix.name, fd,
                    isIdleFix(fix) ? Tone.NORMAL : Tone.WARN, null, null, ordersCommand(), marks);
        }
        if (drop != null && drop.slotIndex >= 0) {
            intendedOrder = drop;
            stepItem = drop.id;
            if (pull(drop)) return new Step(drop.slotIndex, "Cancel " + drop.name, List.of(pullWhy(drop)), Tone.WARN, null, null, ordersCommand(), marks);
            return new Step(drop.slotIndex, "Cancel: " + drop.name, List.of("Undercut, and outbidding isn't worth it now (thin trading or the gap closed)",
                    "Cancelling refunds " + Text.coins(drop.amount * drop.price) + " and frees a slot"), Tone.WARN, null, null, ordersCommand(), marks);
        }
        if (!listable().isEmpty() && !slotsFull()) {
            for (Map.Entry<String, Long> e : listable().entrySet()) {
                String nm = displayNames.getOrDefault(e.getKey(), e.getKey());
                Step inv = clickInInventory(m, nm, List.of("To sell " + e.getValue() + "x: quicker than leaving this menu"),
                        Tone.NORMAL, bz(nm), marks);
                if (inv != null) return inv;
            }
        }
        int free = Store.settings.orderSlots - Orders.mine().size();
        Flip pick = currentPick();
        if (free > 0 && pick != null)
            return new Step(closeSlot(m), "Exit this menu", List.of("Next: buy " + pick.name(), "Esc, Close, or middle click to jump there"),
                    Tone.NORMAL, null, null, bz(pick.name()), marks);
        Step w = waiting(m);
        return new Step(w.slotIndex(), w.headline(), w.details(), Tone.GOOD, null, null, ordersCommand(), marks);
    }

    private static Step orderOptions(Menu m) {
        Orders.Order o = openedOrder != null ? openedOrder : intendedOrder;
        boolean misclick = o != null && intendedOrder != null && (o.side != intendedOrder.side || !o.name.equals(intendedOrder.name))
                && !o.undercut() && !pull(o) && !(o.full() || o.claimable);
        if (misclick) {
            Menu.SlotText back = m.find("go back");
            return new Step(back == null ? closeSlot(m) : back.index(), "Wrong order: " + o.name, List.of("This one is fine. Go back and open "
                    + intendedOrder.name), Tone.WARN, null, null, ordersCommand(), List.of());
        }
        if (o != null && !pull(o) && !(o.full() || o.claimable) && (o.side == Orders.Side.SELL ? Limit.noSell() : Limit.noBuy())) {
            Menu.SlotText back = m.find("go back");
            return new Step(back == null ? closeSlot(m) : back.index(), "Don't cancel " + o.name,
                    List.of("It couldn't be relisted until 00:00 GMT, in " + Limit.resetIn(), "Left up, it can still fill"),
                    Tone.WARN, null, null, ordersCommand(), List.of());
        }
        long sinceCancel = System.currentTimeMillis() - cancelClickAt;
        if (o != null && (o.undercut() || pull(o)) && sinceCancel > 350 && sinceCancel < 5000) {
            Menu.SlotText s = m.find("cancel");
            if (s != null) return new Step(s.index(), "Click Cancel Order again", List.of("Hypixel ignores clicks for a moment after this menu opens"),
                    Tone.WARN, null, null, ordersCommand(), List.of());
        }
        if (o != null && (o.undercut() || pull(o))) {
            Menu.SlotText s = m.find("cancel");
            if (s != null) return new Step(s.index(), "Click Cancel Order",
                    List.of(pull(o) ? pullWhy(o) : worthFixing(o) || isIdleFix(o) ? "Then /flip to relist it" : "Frees the coins and a slot"),
                    Tone.NORMAL, null, null, bz(o.name), List.of());
        }
        if (o != null && o.side == Orders.Side.BUY && (o.full() || o.claimable)) {
            Menu.SlotText flip = m.find("flip");
            String price = betterPrice(o);
            if (flip != null && !Limit.noSell() && !Poller.npcBetter(o.id)) return new Step(flip.index(), "Flip Order" + (price == null ? "" : ": " + price),
                    List.of("Turns it into a sell offer"), Tone.NORMAL, price, "sell price per unit",
                    bz(o.name), List.of());
        }
        return new Step(-1, "Order options", List.of(o == null ? "" : o.name), Tone.NORMAL, null, null, ordersCommand(), List.of());
    }

    /** The price to place this order at now: just ahead of the current best. */
    private static String betterPrice(Orders.Order o) {
        Poller.Snapshot s = Poller.snapshot();
        if (s == null || o.id == null) return null;
        Market.Product p = s.market().products.get(o.id);
        if (p == null) return null;
        boolean buySide = o.side == Orders.Side.BUY && !(o.full() || o.claimable);
        double v = buySide ? p.topBid() + 0.1 : p.topAsk() - 0.1;
        return v > 0 ? Text.price(v) : null;
    }

    // ------------------------------------------------------------------ helpers

    private static Step step(Menu.SlotText s, String head, List<String> details, String sign, String signLabel, String prefill) {
        return new Step(s.index(), head, details, Tone.NORMAL, sign, signLabel, prefill, List.of());
    }

    private static List<String> plus(List<String> l, String extra) {
        List<String> o = new ArrayList<>(l);
        o.add(extra);
        return o;
    }

    /** The big confirm button: the slot named like the order, or failing that the middle slot of the top half. */
    private static Menu.SlotText confirmSlot(Menu m, String orderWord) {
        for (Menu.SlotText s : m.slots) if (s.nameHas(orderWord) && !s.nameHas("cancel")) return s;
        for (Menu.SlotText s : m.slots) if (s.nameHas("confirm")) return s;
        for (Menu.SlotText s : m.slots) if (s.index() == 13) return s;
        return null;
    }

    /** The item a bazaar page is for, from its title ("Farming ➜ Wheat" -> "Wheat"). */
    private static String pageItem(Menu m) {
        int i = m.title.lastIndexOf('➜');
        return i < 0 ? null : m.title.substring(i + 1).trim();
    }

    // ---- handing over to the next core on a live update
    public static void export(Map<String, String> out) {
        StringBuilder b = new StringBuilder();
        for (Map.Entry<String, Long> e : toSell.entrySet())
            b.append(e.getKey()).append("\u0001").append(e.getValue()).append("\u0001").append(displayNames.getOrDefault(e.getKey(), e.getKey())).append("\u0002");
        out.put("guide.toSell", b.toString());
        out.put("guide.skipped", String.join("\u0001", skipped));
        if (focusId != null) out.put("guide.focus", focusId);
        if (stashType != null) out.put("guide.stash", stashType);
    }

    public static void restore(Map<String, String> in) {
        for (String rec : in.getOrDefault("guide.toSell", "").split("\u0002")) {
            String[] f = rec.split("\u0001");
            if (f.length < 3) continue;
            toSell.put(f[0], Long.parseLong(f[1]));
            displayNames.put(f[0], f[2]);
        }
        for (String s : in.getOrDefault("guide.skipped", "").split("\u0001")) if (!s.isEmpty()) skipped.add(s);
        focusId = in.get("guide.focus");
        stashType = in.get("guide.stash");
    }
}
