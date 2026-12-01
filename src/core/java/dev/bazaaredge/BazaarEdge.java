package dev.bazaaredge;

import dev.bazaaredge.engine.Flip;
import dev.bazaaredge.engine.Settings;
import dev.bazaaredge.engine.Text;
import dev.bazaaredge.game.DashboardScreen;
import dev.bazaaredge.game.Fx;
import dev.bazaaredge.game.Guide;
import dev.bazaaredge.game.Menu;
import dev.bazaaredge.game.Orders;
import dev.bazaaredge.game.Overlay;
import dev.bazaaredge.game.Profit;
import dev.bazaaredge.game.PurseReader;
import dev.bazaaredge.game.Session;
import dev.bazaaredge.game.SettingsScreen;
import dev.bazaaredge.game.SignHelper;
import dev.bazaaredge.shim.Hooks;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.minecraft.ChatFormatting;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.gui.screens.inventory.AbstractSignEditScreen;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Bazaar Edge core: a bazaar flip planner for Hypixel SkyBlock. It reads menus and chat and draws hints. It never
 * clicks and never types into menus or signs. The only thing it ever sends is one /bz command when you type /flip or
 * press its key, the same command you'd type yourself.
 *
 * Loaded (and reloaded live) by the loader in dev.bazaaredge.shim; everything here can change without a restart.
 */
public class BazaarEdge implements Hooks {
    public static final Logger LOG = LoggerFactory.getLogger("BazaarEdge");

    private static KeyMapping openKey, panelKey, settingsKey;
    private static boolean openSettings, openDashboard, openStats, openLive, flipQueued;
    private static final Deque<String> recentMenus = new ArrayDeque<>();
    private static final Deque<String> recentChat = new ArrayDeque<>();
    private static int tick;
    private static AbstractSignEditScreen lastSign;
    private static int[] invButton;

    // ------------------------------------------------------------------ lifecycle

    @Override
    public void start(Keys keys, Map<String, String> carried) {
        openKey = keys.flip();
        panelKey = keys.panel();
        settingsKey = keys.settings();
        Store.loadAll();
        Tracker.load();
        Poller.start();
        Carry.restore(carried);
        dev.bazaaredge.dev.Preview.init();
        LOG.info("Bazaar Edge core ready. /bzedge for help.");
    }

    @Override
    public Map<String, String> stop() {
        Map<String, String> out = new HashMap<>();
        try { Carry.save(out); } catch (Throwable t) { LOG.warn("Couldn't hand over state", t); }
        Poller.shutdown();
        Store.saveSettings();
        return out;
    }

    // ------------------------------------------------------------------ game hooks

    @Override
    public void tick(Minecraft mc) {
        if (++tick % 20 == 0 && Store.prefs.autoPurse) {
            double purse = PurseReader.read();
            if (!Double.isNaN(purse) && Math.abs(purse - Store.settings.purse) >= 1) {
                Store.settings.purse = purse;
                Poller.replan();
            }
        }
        while (openKey.consumeClick()) flip();
        if (flipQueued && mc.gui.screen() == null) { flipQueued = false; flip(); }
        if (Session.active() && mc.gui.screen() == null && tick % 10 == 0) Guide.update(null);
        Profit.tick();
        if (tick % 20 == 10) dev.bazaaredge.game.Cookie.tick();
        dev.bazaaredge.game.Flippers.tick();
        while (panelKey.consumeClick()) togglePanel();
        while (settingsKey.consumeClick()) openSettings = true;
        if (openSettings && mc.gui.screen() == null) { openSettings = false; mc.gui.setScreen(new SettingsScreen()); }
        if (openDashboard && mc.gui.screen() == null) { openDashboard = false; mc.gui.setScreen(new DashboardScreen()); }
        if (openStats && mc.gui.screen() == null) { openStats = false; mc.gui.setScreen(new dev.bazaaredge.game.StatsScreen(null)); }
        if (openLive && mc.gui.screen() == null) { openLive = false; mc.gui.setScreen(dev.bazaaredge.game.StatsScreen.live(null)); }
    }

    @Override
    public void screenTick(Screen screen) {
        if (screen instanceof AbstractContainerScreen<?> c && !(screen instanceof InventoryScreen)) {
            Menu m = Menu.read(c);
            cachedMenu = m;
            cachedFor = screen;
            if (!m.isBazaar()) return;
            dev.bazaaredge.game.Blur.hook(screen);
            Guide.update(m);
            remember(m);
        } else if (screen instanceof AbstractSignEditScreen sign) {
            // works out the value and copies it (retried each tick until the clipboard really has it)
            boolean first = !sign.equals(lastSign);
            lastSign = sign;
            SignHelper.tick(sign);
            if (first) rememberText("Sign prompt: " + SignHelper.promptLines() + "\nWould copy: " + SignHelper.value());
        }
    }

    private static Menu cachedMenu;
    private static Screen cachedFor;
    private static double frameMs;      // average time Bazaar Edge spends drawing per frame
    private static long frames;

    @Override
    public void screenExtract(Screen screen, GuiGraphicsExtractor g, int mx, int my, float delta) {
        long t0 = System.nanoTime();
        if (screen instanceof AbstractContainerScreen<?>) Overlay.begin(screen); // this frame adds back what it draws
        if (screen instanceof InventoryScreen inv) invButton = Overlay.inventoryButton(g, inv, mx, my);
        else if (screen instanceof AbstractContainerScreen<?> c) {
            // the menu is read once per game tick (screenTick); drawing reuses that instead of re-reading every frame
            Menu m = cachedFor == screen && cachedMenu != null ? cachedMenu : Menu.read(c);
            if (cachedFor != screen) { cachedMenu = m; cachedFor = screen; }
            if (m.isBazaar()) Overlay.drawContainer(c, m, Guide.last(), g, mx, my);
        } else if (screen instanceof AbstractSignEditScreen sign) Overlay.drawSign(sign, g);
        // popups show over every screen (the HUD hides behind menus)
        Fx.draw(g, screen.width, screen.height);
        timed(t0);
    }

    private static void timed(long t0) {
        double ms = (System.nanoTime() - t0) / 1e6;
        frameMs = frames++ == 0 ? ms : frameMs * 0.97 + ms * 0.03;
    }

    @Override
    public boolean screenClick(Screen screen, MouseButtonEvent e) {
        Minecraft mc = Minecraft.getInstance();
        boolean ours = Overlay.drawnOn(screen);
        if (ours) for (Overlay.Btn b : Overlay.buttons) {
            if (e.x() >= b.x() && e.x() < b.x() + b.w() && e.y() >= b.y() && e.y() < b.y() + b.h()) {
                mc.execute(b.action());
                return false; // a click on our panel's button, not the menu
            }
        }
        if (screen instanceof InventoryScreen) {
            if (invButton != null && e.x() >= invButton[0] && e.x() < invButton[0] + invButton[2]
                    && e.y() >= invButton[1] && e.y() < invButton[1] + invButton[3]) {
                mc.execute(() -> mc.gui.setScreen(new DashboardScreen()));
                return false;
            }
            return true;
        }
        if (!(screen instanceof AbstractContainerScreen<?> c)) return true;
        Menu menu = cachedFor == screen && cachedMenu != null ? cachedMenu : Menu.read(c);
        boolean bazaar = menu.isBazaar();
        if (bazaar && openKey.matchesMouse(e)) { mc.execute(BazaarEdge::flip); return false; }
        if (bazaar) {
            Fx.clicked(e.x(), e.y());
            // which slot was clicked: the guide follows what you actually did (misclicks included)
            dev.bazaaredge.mixin.ContainerScreenAccessor acc = (dev.bazaaredge.mixin.ContainerScreenAccessor) c;
            int sx = (int) e.x() - acc.bazaaredge$leftPos(), sy = (int) e.y() - acc.bazaaredge$topPos();
            for (net.minecraft.world.inventory.Slot slot : c.getMenu().slots) {
                if (sx < slot.x || sx >= slot.x + 16 || sy < slot.y || sy >= slot.y + 16) continue;
                Guide.slotClicked(c, slot.index);
                if (menu.kind == Menu.Kind.ORDERS)
                    for (Orders.Order o : Orders.known()) if (o.slotIndex == slot.index) Guide.orderClicked(o);
                if (menu.kind == Menu.Kind.ORDER_OPTIONS) {
                    String nm = dev.bazaaredge.engine.Text.strip(slot.getItem().getHoverName().getString()).toLowerCase();
                    if (nm.contains("cancel")) {
                        Guide.cancelClicked();
                    }
                }
                break;
            }
        }
        if (ours) for (Overlay.Row r : Overlay.rows) {
            if (e.x() >= r.x1() && e.x() < r.x2() && e.y() >= r.y1() && e.y() < r.y2()) {
                if (e.button() == 1) Guide.skip(r.id()); else Guide.focus(r.id());
                return false; // a click on our panel, not the menu
            }
        }
        return true;
    }

    @Override
    public boolean screenKey(Screen screen, KeyEvent e) {
        if (!(screen instanceof AbstractContainerScreen<?> c) || screen instanceof InventoryScreen) return true;
        if (openKey.matches(e) && Menu.read(c).isBazaar()) { Minecraft.getInstance().execute(BazaarEdge::flip); return false; }
        if (panelKey.matches(e)) { togglePanel(); return false; }
        return true;
    }

    @Override
    public void chat(Component message) {
        String line = message.getString();
        if (Text.strip(line).startsWith("[Bazaar]")) {
            if (recentChat.size() >= 40) recentChat.removeFirst();
            recentChat.addLast(Text.strip(line));
        }
        try { Tracker.onChat(line); } catch (Exception e) { LOG.warn("Couldn't read bazaar message: {}", line, e); }
    }

    @Override
    public void hud(GuiGraphicsExtractor g) {
        Minecraft m = Minecraft.getInstance();
        if (m.gui.screen() != null) return;
        long t0 = System.nanoTime();
        if (Session.active() && Poller.snapshot() != null)
            Overlay.sessionPrompt(g, g.guiWidth(), g.guiHeight(), "[" + flipKeyName() + "] or /flip:");
        Fx.draw(g, g.guiWidth(), g.guiHeight());
        timed(t0);
    }

    // ------------------------------------------------------------------ actions

    /** The name of the key bound to /flip, for hints. */
    public static String flipKeyName() { return openKey == null ? "?" : openKey.getTranslatedKeyMessage().getString(); }

    /** From the dashboard's "Flip next" button. */
    public static void flipFromButton() { flipQueued = true; }

    /**
     * /flip or its key: sends the one /bz command for whatever comes next (the item to buy or sell, or the bazaar for
     * your orders). Exactly one command per press, the same as typing it yourself.
     */
    private static void flip() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) return;
        Session.start();
        Guide.Step step = Guide.update(Menu.current());
        if (step != null && step.chatPrefill() == null && dev.bazaaredge.game.Cookie.missing()) {
            Fx.info("No cookie buff: " + (step.headline().contains("to a shop") ? "open any shop" : "open the Bazaar at its NPC"));
            return;
        }
        String text = step != null && step.chatPrefill() != null ? step.chatPrefill() : "/bz";
        Tracker.startPlacing();
        send(text.substring(1));
    }

    /**
     * Sends through the loader when it can (so other mods inspecting the call stack never see the core), or directly
     * with an older loader that has no queue yet.
     */
    private static void send(String command) {
        try {
            dev.bazaaredge.shim.Loader.class.getMethod("queueCommand", String.class).invoke(null, command);
        } catch (ReflectiveOperationException e) {
            // older loader: send on the game's next task through a method reference, so the stack SkyHanni inspects
            // holds only Minecraft and JDK frames (method-reference classes are hidden from stack traces)
            Minecraft mc = Minecraft.getInstance();
            if (mc.player != null)
                java.util.concurrent.CompletableFuture.completedFuture(command).thenAcceptAsync(mc.player.connection::sendCommand, mc);
        }
    }

    private static void togglePanel() {
        Store.prefs.panel = !Store.prefs.panel;
        Store.saveSettings();
    }

    private static void remember(Menu m) { rememberText(m.dump()); }

    private static void rememberText(String d) {
        if (!recentMenus.isEmpty() && recentMenus.peekLast().equals(d)) return;
        if (recentMenus.size() >= 8) recentMenus.removeFirst();
        recentMenus.addLast(d);
    }

    // ------------------------------------------------------------------ commands

    @Override
    public int command(String root, String args, FabricClientCommandSource src) {
        String[] a = args.isEmpty() ? new String[0] : args.split("\\s+");
        String rest = a.length > 1 ? args.substring(args.indexOf(' ') + 1).trim() : "";
        if (root.equals("flip")) {
            if (a.length > 0 && a[0].equalsIgnoreCase("stop")) Session.stop(); else flip();
            return 1;
        }
        if (a.length == 0) return help(src);
        switch (a[0].toLowerCase()) {
            case "top": return top(src);
            case "purse":
                if (rest.equalsIgnoreCase("auto")) { Store.prefs.autoPurse = true; return saved(src, "Purse is read from the scoreboard again."); }
                double v = Text.parseNumber(rest);
                if (Double.isNaN(v) || v < 0) return err(src, "Write it like /bzedge purse 25m (or 500k, 1.2b, auto).");
                Store.settings.purse = v;
                Store.prefs.autoPurse = false;
                return saved(src, "Purse set to " + Text.coins(v) + " (scoreboard reading off; /bzedge purse auto to undo).");
            case "slots": {
                Double n = num(rest, 1, 50);
                if (n == null) return err(src, "Write it like /bzedge slots 14");
                Store.settings.orderSlots = n.intValue();
                return saved(src, "Order slots: " + Store.settings.orderSlots);
            }
            case "tax": {
                Double n = num(rest, 0, 10);
                if (n == null) return err(src, "Write it like /bzedge tax 1.25");
                Store.settings.taxPercent = n;
                return saved(src, "Bazaar tax: " + n + "%");
            }
            case "fill": {
                Double n = num(rest, 2, 24 * 60);
                if (n == null) return err(src, "Write it like /bzedge fill 30 (minutes)");
                Store.settings.targetFillMinutes = n;
                return saved(src, "Orders sized to fill in about " + Text.minutes(n / 60) + " per side.");
            }
            case "check": {
                Double n = num(rest, 0.5, 120);
                if (n == null) return err(src, "Write it like /bzedge check 5 (minutes)");
                Store.settings.checkEveryMinutes = n;
                return saved(src, "Planning for you checking your orders every " + Text.minutes(n / 60) + ".");
            }
            case "risk": {
                Double n = num(rest, 0, 5);
                if (n == null) return err(src, "Write it like /bzedge risk 1 (0 to 5)");
                Store.settings.riskAversion = n;
                return saved(src, "Risk caution: " + n + " (0 = ignore swings, 1 = normal, 2 = careful)");
            }
            case "npc":
                Store.settings.npcFlips = rest.equalsIgnoreCase("on");
                return saved(src, Store.settings.npcFlips ? "NPC flips on: items are sold to a shop or /trades when it pays more than the bazaar." : "NPC flips off.");
            case "skip": {
                String id = Poller.idForName(rest);
                if (id == null) return err(src, "Don't know that item. Use its name as the bazaar shows it.");
                Store.settings.skip.add(id);
                return saved(src, "Won't suggest " + id + " again (/bzedge unskip to undo).");
            }
            case "unskip": {
                String id = Poller.idForName(rest);
                Store.settings.skip.remove(id);
                Store.settings.lockedReasons.remove(id);
                dev.bazaaredge.game.Guide.clearCantTrade(); // and anything Hypixel refused this session
                return saved(src, "OK, " + id + " can be suggested again.");
            }
            case "session":
                Tracker.resetSession();
                Profit.resetSession();
                return say(src, "Session profit reset.");
            case "cashout":
                dev.bazaaredge.game.CashOut.toggle();
                return say(src, dev.bazaaredge.game.CashOut.on() ? "Cashing out: sells everything, buys nothing. /bzedge cashout again to stop." : "Buying again.");
            case "sell": case "hold": {
                var q = dev.bazaaredge.game.LossGuard.asking();
                if (q.isEmpty()) q = a[0].equalsIgnoreCase("sell") ? dev.bazaaredge.game.LossGuard.holding() : q;
                if (q.isEmpty()) return err(src, "Nothing would sell at a loss right now.");
                dev.bazaaredge.game.LossGuard.choose(q.get(0), a[0].equalsIgnoreCase("sell"));
                return say(src, (a[0].equalsIgnoreCase("sell") ? "Selling " : "Holding ") + q.get(0).name() + " (" + q.get(0).amount() + ").");
            }
            case "dump": return dump(src);
            case "settings": openSettings = true; return 1;
            case "dashboard": openDashboard = true; return 1;
            case "stats": openStats = true; return 1;
            case "flippers": {
                if (!dev.bazaaredge.game.Flippers.available()) return err(src, "Live flippers isn't set up yet.");
                if (rest.isEmpty()) { openLive = true; return 1; }
                if (!rest.equals("name") && !rest.equals("anonymous") && !rest.equals("off")) return err(src, "Write it like /bzedge flippers name (or anonymous, off)");
                dev.bazaaredge.game.Flippers.choose(rest);
                return say(src, dev.bazaaredge.game.Flippers.explain());
            }
            case "test": Fx.profit("Test Item", 64, 1_234_567, false); return 1;
            case "locked": {
                if (Store.settings.lockedReasons.isEmpty()) return say(src, "No locked items.");
                say(src, "Locked items (you don't meet their requirement):");
                for (Map.Entry<String, String> e : Store.settings.lockedReasons.entrySet())
                    say(src, "  " + e.getKey() + ": needs " + e.getValue() + "  (/bzedge unskip to allow again)");
                return 1;
            }
            case "perf": {
                double fps = Minecraft.getInstance().getFps();
                double budget = fps > 0 ? 1000.0 / fps : 16.7;
                return say(src, String.format("Bazaar Edge draws in %.2f ms per frame (%.0f%% of your frame time at %.0f fps). "
                        + "Under about 1 ms means it is not what slows the game.", frameMs, 100 * frameMs / budget, fps));
            }
            default: return help(src);
        }
    }

    private static Double num(String s, double min, double max) {
        try {
            double v = Double.parseDouble(s.trim());
            return v >= min && v <= max ? v : null;
        } catch (Exception e) { return null; }
    }

    private static int help(FabricClientCommandSource src) {
        Settings s = Store.settings;
        say(src, "Type /flip (or " + flipKeyName() + ") to open the next item, then click the blue box. Sign numbers are copied: Ctrl+V, Done.");
        say(src, "Now: purse " + Text.coins(s.purse) + (Store.prefs.autoPurse ? " (from scoreboard)" : " (set by hand)")
                + ", " + s.orderSlots + " order slots, tax " + s.taxPercent + "%, fill target " + Text.minutes(s.targetFillMinutes / 60)
                + ", you check every " + Text.minutes(s.checkEveryMinutes / 60) + ", risk " + s.riskAversion
                + ", NPC flips " + (s.npcFlips ? "on" : "off"));
        say(src, "Change: /bzedge purse <25m|auto>, slots <n>, tax <percent>, fill <minutes>, check <minutes>, risk <0-5>, npc <on|off>");
        say(src, "Also: /bzedge settings, dashboard, stats, " + (dev.bazaaredge.game.Flippers.available() ? "flippers, " : "") + "top, cashout, skip/unskip <item>, session (reset), test (popup), dump (bug report), reload");
        say(src, "Session profit " + (Tracker.sessionProfit() >= 0 ? "+" : "") + Text.coins(Tracker.sessionProfit())
                + ", all time " + (Tracker.allTimeProfit() >= 0 ? "+" : "") + Text.coins(Tracker.allTimeProfit()));
        return 1;
    }

    private static int top(FabricClientCommandSource src) {
        Poller.Snapshot s = Poller.snapshot();
        if (s == null) return say(src, "No bazaar data yet. Give it a few seconds.");
        List<Flip> picks = s.plan().picks();
        say(src, "Plan: +" + Text.coins(s.plan().profitPerHour()) + "/h with " + Text.coins(s.plan().capitalUsed())
                + " in orders, limited by " + s.plan().limitedBy() + ". History: " + Store.history.coveredMinutes() + " min.");
        for (int i = 0; i < picks.size(); i++) {
            Flip f = picks.get(i);
            say(src, (i + 1) + ". " + f.name() + ": " + f.qty() + "x, buy " + Text.price(f.buyPrice()) + ", sell "
                    + Text.price(f.sellPrice()) + ", +" + Text.coins(f.profit()) + " (+" + Text.coins(f.profitPerHour())
                    + "/h), fill " + Text.minutes(f.buyHours()) + " + " + Text.minutes(f.sellHours()));
            for (String w : f.why()) src.sendFeedback(Component.literal("     " + w).withStyle(ChatFormatting.GRAY));
            for (String w : f.warnings()) src.sendFeedback(Component.literal("     ! " + w).withStyle(ChatFormatting.GOLD));
        }
        return 1;
    }

    private static int dump(FabricClientCommandSource src) {
        try {
            Path dir = Store.DIR.resolve("dumps");
            Files.createDirectories(dir);
            Path f = dir.resolve("menus-" + LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss")) + ".txt");
            StringBuilder b = new StringBuilder("Last bazaar menus (oldest first)\n\n");
            for (String m : recentMenus) b.append(m).append("\n----------------------------------------\n");
            b.append("\nLast [Bazaar] chat lines\n");
            for (String l : recentChat) b.append(l).append('\n');
            b.append("\nKnown orders\n");
            for (Orders.Order o : Orders.known())
                b.append(o.side).append(' ').append(o.name).append(" id=").append(o.id).append(" mine=").append(o.mine)
                        .append(' ').append(o.filled).append('/').append(o.amount).append(" @").append(o.price).append('\n');
            Files.writeString(f, b.toString(), StandardCharsets.UTF_8);
            return say(src, "Saved to " + f.toAbsolutePath());
        } catch (Exception e) {
            return say(src, "Couldn't save: " + e.getMessage());
        }
    }

    private static int saved(FabricClientCommandSource src, String msg) {
        Store.saveSettings();
        Poller.replan();
        return say(src, msg);
    }

    private static int err(FabricClientCommandSource src, String msg) {
        src.sendError(Component.literal(msg));
        return 0;
    }

    private static int say(FabricClientCommandSource src, String msg) {
        src.sendFeedback(Component.literal("[Bazaar Edge] ").withStyle(ChatFormatting.AQUA)
                .append(Component.literal(msg).withStyle(ChatFormatting.WHITE)));
        return 1;
    }
}
