package dev.bazaaredge.dev;

import dev.bazaaredge.BazaarEdge;
import dev.bazaaredge.Poller;
import dev.bazaaredge.Store;
import dev.bazaaredge.engine.Flip;
import dev.bazaaredge.game.Guide;
import dev.bazaaredge.mixin.SignEditScreenAccessor;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.ContainerScreen;
import net.minecraft.client.gui.screens.inventory.SignEditScreen;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ItemLore;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.SignBlockEntity;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

/**
 * Developer check, only active with -Dbazaaredge.preview=true (gradlew runPreview). Opens look-alike copies of the
 * bazaar menus in a local world, screenshots each at a few GUI sizes, then quits. Lets the highlight, panel and sign
 * helper be checked without Hypixel.
 */
public final class Preview {
    private static final List<Runnable> steps = new ArrayList<>();
    private static int wait = 0;
    private static boolean built = false;
    private static boolean worldStarted = false;

    public static void init() {
        if (!Boolean.getBoolean("bazaaredge.preview")) return;
        BazaarEdge.LOG.info("Preview mode on");
        ClientTickEvents.END_CLIENT_TICK.register(Preview::tick);
    }

    private static void tick(Minecraft mc) {
        if (mc.player == null) {
            if (!worldStarted && mc.gui.screen() instanceof net.minecraft.client.gui.screens.TitleScreen) {
                worldStarted = true;
                if (java.nio.file.Files.isDirectory(mc.gameDirectory.toPath().resolve("saves/New World"))) mc.createWorldOpenFlows().openWorld("New World", () -> {});
                else net.minecraft.client.gui.screens.worldselection.CreateWorldScreen.testWorld(mc, () -> {});
            }
            return;
        }
        if (!built) {
            if (Poller.snapshot() == null) return;
            Store.settings.purse = 100_000_000;
            Store.prefs.autoPurse = false;
            Poller.replan();
            wait = 60; // let the replan land
            build(mc);
            built = true;
            return;
        }
        if (wait-- > 0) return;
        if (steps.isEmpty()) { BazaarEdge.LOG.info("Preview done"); mc.stop(); return; }
        steps.remove(0).run();
        wait = 15;
    }

    private static void build(Minecraft mc) {
        for (int scale : new int[]{3, 2, 4}) {
            steps.add(() -> { mc.options.guiScale().set(scale); mc.resizeGui(); });
            scene(mc, scale, "bazaar", () -> {
                Flip f = Guide.currentPick();
                SimpleContainer c = new SimpleContainer(54);
                c.setItem(0, item(Items.WHEAT, "Farming"));
                c.setItem(20, item(Items.DIAMOND, f == null ? "Diamond" : f.name(), "Buy price: 1,000 coins"));
                c.setItem(21, item(Items.EMERALD, "Something Else"));
                c.setItem(45, item(Items.OAK_SIGN, "Search", "Find products by name!"));
                c.setItem(50, item(Items.BOOK, "Manage Orders", "You don't have any ongoing orders."));
                return chest(mc, c, "Bazaar ➜ Mining");
            });
            scene(mc, scale, "item", () -> {
                Flip f = Guide.currentPick();
                SimpleContainer c = new SimpleContainer(36);
                c.setItem(10, item(Items.GOLDEN_HORSE_ARMOR, "Buy Instantly"));
                c.setItem(11, item(Items.HOPPER, "Sell Instantly"));
                c.setItem(13, item(Items.DIAMOND, f == null ? "Diamond" : f.name()));
                c.setItem(15, item(Items.MAP, "Create Buy Order", "Click to setup a buy order!"));
                c.setItem(16, item(Items.FILLED_MAP, "Create Sell Offer"));
                return chest(mc, c, "Mining ➜ " + (f == null ? "Diamond" : f.name()));
            });
            scene(mc, scale, "amount", () -> {
                SimpleContainer c = new SimpleContainer(36);
                c.setItem(10, item(Items.PAPER, "Buy a stack!", "Amount: 64x"));
                c.setItem(12, item(Items.PAPER, "Buy a big stack!", "Amount: 160x"));
                c.setItem(16, item(Items.OAK_SIGN, "Custom Amount", "Buy Order Quantity", "Click to specify!"));
                return chest(mc, c, "How many do you want?");
            });
            scene(mc, scale, "sign-amount", () -> sign(""));
            scene(mc, scale, "price", () -> {
                SimpleContainer c = new SimpleContainer(36);
                c.setItem(10, item(Items.GOLD_NUGGET, "Same as Top Order", "Price per unit: 1.0 coins"));
                c.setItem(12, item(Items.GOLD_INGOT, "Top Order +0.1", "Price per unit: 1.1 coins"));
                c.setItem(16, item(Items.OAK_SIGN, "Custom Price", "Click to specify!"));
                return chest(mc, c, "How much do you want to pay?");
            });
            scene(mc, scale, "sign-price-partial", () -> {
                String want = Guide.last().signValue();
                return sign(want == null || want.length() < 2 ? "1" : want.substring(0, want.length() / 2));
            });
            scene(mc, scale, "sign-price-wrong", () -> sign("999999999"));
            scene(mc, scale, "orders", () -> {
                Flip f = Guide.currentPick();
                SimpleContainer c = new SimpleContainer(54);
                c.setItem(10, item(Items.DIAMOND, "BUY " + (f == null ? "Diamond" : f.name()),
                        "Order amount: 64x", "Filled: 64/64 100%!", "Price per unit: 1,000 coins", "You have 64 items to claim!"));
                c.setItem(11, item(Items.WHEAT, "SELL Wheat", "Offer amount: 640x", "Filled: 10/640 1.5%",
                        "Price per unit: 99,999 coins"));
                return chest(mc, c, "Your Bazaar Orders");
            });
        }
    }

    private static void scene(Minecraft mc, int scale, String name, Supplier<Screen> screen) {
        steps.add(() -> mc.gui.setScreen(screen.get()));
        steps.add(() -> {}); // let a screen tick run so the guide computes its step
        steps.add(() -> Screenshot.grab(mc, false));
        steps.add(() -> BazaarEdge.LOG.info("Preview shot: {} at gui scale {}", name, scale));
    }

    private static Screen chest(Minecraft mc, SimpleContainer c, String title) {
        int rows = c.getContainerSize() / 9;
        ChestMenu menu = rows == 6 ? ChestMenu.sixRows(0, mc.player.getInventory(), c)
                : new ChestMenu(rows == 4 ? net.minecraft.world.inventory.MenuType.GENERIC_9x4 : net.minecraft.world.inventory.MenuType.GENERIC_9x3,
                0, mc.player.getInventory(), c, rows);
        return new ContainerScreen(menu, mc.player.getInventory(), Component.literal(title));
    }

    private static Screen sign(String typed) {
        SignBlockEntity be = new SignBlockEntity(BlockPos.ZERO, Blocks.OAK_SIGN.defaultBlockState());
        be.setLevel(Minecraft.getInstance().level);
        SignEditScreen s = new SignEditScreen(be, true, false);
        String[] msgs = ((SignEditScreenAccessor) s).bazaaredge$messages();
        if (msgs != null && msgs.length > 0) msgs[0] = typed;
        return s;
    }

    private static ItemStack item(Item item, String name, String... lore) {
        ItemStack st = new ItemStack(item);
        st.set(DataComponents.CUSTOM_NAME, Component.literal(name));
        List<Component> l = new ArrayList<>();
        for (String s : lore) l.add(Component.literal(s));
        st.set(DataComponents.LORE, new ItemLore(l));
        return st;
    }
}
