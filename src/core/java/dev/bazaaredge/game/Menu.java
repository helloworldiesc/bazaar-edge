package dev.bazaaredge.game;

import dev.bazaaredge.engine.Text;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.ItemLore;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Reads the open Hypixel menu: its title, and each slot's name and description lines, all with colour codes removed.
 * Menu names come from what Hypixel shows (cross-checked with the open-source Skyblocker and SkyHanni mods).
 */
public final class Menu {

    public enum Kind {
        BAZAAR,        // main bazaar, categories, search results
        ITEM,          // one item's page (has Create Buy Order / Create Sell Offer)
        AMOUNT,        // "How many do you want?"
        BUY_PRICE,     // "How much do you want to pay?"
        SELL_PRICE,    // "At what price are you selling?"
        CONFIRM_BUY,   // "Confirm Buy Order"
        CONFIRM_SELL,  // "Confirm Sell Offer"
        ORDERS,        // "Your Bazaar Orders" / "Co-op Bazaar Orders"
        ORDER_OPTIONS, // "Order options" (after clicking one of your orders)
        STASH,         // /viewstash material or /viewstash item
        SHOP,          // an NPC's shop or the Trades menu, only while you have something to sell there
        OTHER
    }

    public record SlotText(Slot slot, int index, String name, List<String> lore, ItemStack stack) {
        public String nameKey() { return Text.key(name); }
        public boolean nameHas(String part) { return nameKey().contains(part.toLowerCase(Locale.ROOT)); }
        public String loreJoined() { return String.join("\n", lore); }
    }

    public final AbstractContainerScreen<?> screen;
    public final String title;
    public final Kind kind;
    public final List<SlotText> slots;

    private Menu(AbstractContainerScreen<?> screen, String title, Kind kind, List<SlotText> slots) {
        this.screen = screen;
        this.title = title;
        this.kind = kind;
        this.slots = slots;
    }

    /** The open menu, or null when the screen isn't a container. */
    public static Menu current() {
        Screen s = Minecraft.getInstance().gui.screen();
        return s instanceof AbstractContainerScreen<?> c ? read(c) : null;
    }

    public static Menu read(AbstractContainerScreen<?> c) {
        String title = Text.strip(c.getTitle().getString());
        List<SlotText> slots = new ArrayList<>();
        for (Slot slot : c.getMenu().slots) {
            if (slot.container instanceof Inventory) continue; // your own inventory, not the menu
            ItemStack st = slot.getItem();
            if (st.isEmpty()) continue;
            List<String> lore = new ArrayList<>();
            ItemLore l = st.get(DataComponents.LORE);
            if (l != null) for (Component line : l.lines()) lore.add(Text.strip(line.getString()));
            String nm = Text.strip(st.getHoverName().getString());
            slots.add(new SlotText(slot, slot.index, nm, lore, st));
            // remember item pictures for the panel (orders show as "BUY Item Name")
            String bare = nm.startsWith("BUY ") || nm.startsWith("SELL ") ? nm.substring(nm.indexOf(' ') + 1) : nm;
            String pid = dev.bazaaredge.Poller.idForName(bare);
            if (pid != null) Icons.remember(pid, st);
        }
        return new Menu(c, title, kindOf(title, slots), slots);
    }

    private static Kind kindOf(String title, List<SlotText> slots) {
        String t = title.toLowerCase(Locale.ROOT);
        if (t.startsWith("how many do you want")) return Kind.AMOUNT;
        if (t.startsWith("how much do you want to pay")) return Kind.BUY_PRICE;
        if (t.startsWith("at what price are you selling")) return Kind.SELL_PRICE;
        if (t.startsWith("confirm buy order")) return Kind.CONFIRM_BUY;
        if (t.startsWith("confirm sell offer")) return Kind.CONFIRM_SELL;
        if (t.endsWith("bazaar orders")) return Kind.ORDERS;
        if (t.startsWith("order options")) return Kind.ORDER_OPTIONS;
        if (t.contains("stash")) return Kind.STASH;
        for (SlotText s : slots) if (s.nameHas("create buy order") || s.nameHas("create sell offer")) return Kind.ITEM;
        // every shop has a "Sell Item" slot, which shows the last thing sold (to buy back) after a sale
        for (SlotText s : slots) if (s.nameKey().equals("sell item") || s.loreJoined().toLowerCase(Locale.ROOT).contains("click to buyback"))
            return Guide.npcWaiting() ? Kind.SHOP : Kind.OTHER;
        if (t.startsWith("bazaar") || t.contains("➜")) return Kind.BAZAAR; // the arrow in "Bazaar ➜ Farming"
        return Kind.OTHER;
    }

    public boolean isBazaar() { return kind != Kind.OTHER; }

    /** The menu slot index showing your inventory slot {@code invSlot} (9-35 main, 0-8 hotbar), or -1. */
    public int invSlotIndex(int invSlot) {
        for (Slot s : screen.getMenu().slots)
            if (s.container instanceof Inventory && s.getContainerSlot() == invSlot) return s.index;
        return -1;
    }

    public SlotText find(String namePart) {
        for (SlotText s : slots) if (s.nameHas(namePart)) return s;
        return null;
    }

    /** The slot showing this item, matched by name (exact first, then contained). */
    public SlotText findItem(String itemName) {
        String want = dev.bazaaredge.Poller.nameKey(itemName);
        if (want.isEmpty()) return null;
        // 1. same words in the name (any order, numerals either way)
        for (SlotText s : slots) if (dev.bazaaredge.Poller.nameKey(s.name).equals(want)) return s;
        // 2. books and some others carry the real name in their first description lines
        for (SlotText s : slots)
            for (int i = 0; i < Math.min(3, s.lore.size()); i++)
                if (dev.bazaaredge.Poller.nameKey(s.lore.get(i)).equals(want)) return s;
        // 3. the slot's name has every word of the item plus one or two extra (a tier, a tag), never fewer words
        java.util.Set<String> need = new java.util.HashSet<>(java.util.Arrays.asList(want.split(" ")));
        for (SlotText s : slots) {
            String k = dev.bazaaredge.Poller.nameKey(s.name);
            java.util.Set<String> have = new java.util.HashSet<>(java.util.Arrays.asList(k.split(" ")));
            if (have.containsAll(need) && have.size() <= need.size() + 2) return s;
        }
        return null;
    }

    private static final Pattern PRICE = Pattern.compile("([\\d,]+(?:\\.\\d+)?[kKmMbB]?) coins?(?: each)?", Pattern.CASE_INSENSITIVE);
    private static final Pattern PER_UNIT = Pattern.compile("(?:price per unit|per unit|unit price)[: ]+([\\d,]+(?:\\.\\d+)?[kKmMbB]?)", Pattern.CASE_INSENSITIVE);

    /** The per-unit price a price-choice button offers, read from its description; NaN when it doesn't say. */
    public static double offeredPrice(SlotText s) {
        for (String line : s.lore) {
            Matcher m = PER_UNIT.matcher(line);
            if (m.find()) return Text.parseNumber(m.group(1));
        }
        for (String line : s.lore) {
            String l = line.toLowerCase(Locale.ROOT);
            if (l.contains("total") || l.contains("purse") || l.contains("you have")) continue;
            Matcher m = PRICE.matcher(line);
            if (m.find() && l.contains("each")) return Text.parseNumber(m.group(1));
        }
        return Double.NaN;
    }

    /** Text dump of the whole menu, for fixing name mismatches. */
    public String dump() {
        StringBuilder b = new StringBuilder("Title: ").append(title).append("\nKind: ").append(kind).append('\n');
        for (SlotText s : slots) {
            b.append("\n[").append(s.index).append("] ").append(s.name).append('\n');
            for (String l : s.lore) b.append("    ").append(l).append('\n');
        }
        return b.toString();
    }
}
