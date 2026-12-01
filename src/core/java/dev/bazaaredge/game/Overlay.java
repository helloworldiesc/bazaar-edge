package dev.bazaaredge.game;

import dev.bazaaredge.Poller;
import dev.bazaaredge.Store;
import dev.bazaaredge.Tracker;
import dev.bazaaredge.engine.Flip;
import dev.bazaaredge.engine.Planner;
import dev.bazaaredge.engine.Text;
import dev.bazaaredge.mixin.ContainerScreenAccessor;
import dev.bazaaredge.mixin.SignEditScreenAccessor;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.gui.screens.inventory.AbstractSignEditScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.world.inventory.Slot;

import java.util.ArrayList;
import java.util.List;
import java.util.function.DoubleUnaryOperator;

/**
 * Draws the slot highlight, the side panel and the sign helper.
 *
 * Panel, top to bottom: header (purse, slots), four numbers (session, total, pending, plan rate), the session graph,
 * the next step, then the plan. Text wraps to the panel width; when the plan has more rows than fit, the panel says
 * how many are hidden instead of clipping.
 */
public final class Overlay {
    // surfaces and ink
    // filled from the current theme at the start of every draw
    private static int BG_TOP, BG_BOTTOM, EDGE, SHINE, INSET, FOCUS, WHITE, GREY, DIM, ACCENT, GOOD, WARN, BAD;
    private static final int GRID = 0x22FFFFFF;

    static void applyTheme() {
        Theme t = Theme.current();
        BG_TOP = t.bgTop(); BG_BOTTOM = t.bgBottom(); EDGE = t.edge(); SHINE = t.shine(); INSET = t.inset(); FOCUS = t.focus();
        WHITE = t.white(); GREY = t.grey(); DIM = t.dim(); ACCENT = t.accent(); GOOD = t.good(); WARN = t.warn(); BAD = t.bad();
        GRAPH_H = t.graphH(); RADIUS = t.radius();
    }

    static { applyTheme(); }
    // graph series, checked for colour-blind separation on the panel background
    private static final int BANKED = 0xFF5B93F0, WITH_PENDING = 0xFFC77B30;

    private static final int PAD = 6, GAP = 5, MIN_PANEL = 130, MAX_PANEL = 200;
    private static int GRAPH_H = 34, RADIUS = 4;

    /** Clickable buttons drawn by the panel last frame. */
    public record Btn(int x, int y, int w, int h, Runnable action) {}
    public static final List<Btn> buttons = new ArrayList<>();

    /** Clickable plan rows from the last frame. */
    public record Row(int x1, int y1, int x2, int y2, String id) {}
    public static final List<Row> rows = new ArrayList<>();

    private static Object drawnOn; // the screen the buttons and rows above belong to

    /** Starts a frame on a screen: whatever was clickable before is gone. */
    public static void begin(Object screen) {
        rows.clear();
        buttons.clear();
        drawnOn = screen;
    }

    /** Only what was drawn on this very screen may take its clicks; a closed menu's buttons are never left behind. */
    public static boolean drawnOn(Object screen) { return drawnOn == screen; }

    // ------------------------------------------------------------------ container screens

    public static void drawContainer(AbstractContainerScreen<?> screen, Menu menu, Guide.Step step, GuiGraphicsExtractor g,
                                     int mouseX, int mouseY) {
        applyTheme();
        Font font = Minecraft.getInstance().font;
        ContainerScreenAccessor acc = (ContainerScreenAccessor) screen;
        int left = acc.bazaaredge$leftPos(), top = acc.bazaaredge$topPos(), imageW = acc.bazaaredge$imageWidth();
        g.nextStratum();

        boolean stepIsForThisMenu = Guide.lastFor() == screen;
        for (Slot slot : screen.getMenu().slots) {
            int sx = left + slot.x, sy = top + slot.y;
            if (stepIsForThisMenu && slot.index == step.slotIndex()) { targetX = sx; targetY = sy; hasTarget = true; }
            for (Guide.Mark mark : step.marks())
                if (mark.slotIndex() == slot.index && slot.index != step.slotIndex()) g.outline(sx - 1, sy - 1, 18, 18, mark.color());
        }

        areaX = left; areaY = top; areaW = imageW; areaH = acc.bazaaredge$imageHeight();
        drawHighlight(g, screen, step.slotIndex());
        if (menu.kind == Menu.Kind.ORDERS) claimBubbles(g, font, screen, left, top);

        begin(screen);
        boolean useLeft = panelLeft(left, imageW, screen.width), panelShown = false;
        if (Store.prefs.panel) {
            panelShown = placePanel(g, font, left, top, imageW, screen.width, screen.height, step, mouseX, mouseY);
            if (!panelShown) compact(g, font, screen.width, top, step);
        }
        if (Store.prefs.callout && step.slotIndex() >= 0 && stepIsForThisMenu) {
            boolean calloutRight = !panelShown || useLeft;
            callout(g, font, screen, left, top, imageW, step, calloutRight);
        }
    }

    /** Whether the panel goes left of the menu: where you dragged it, or by the dock setting. */
    private static boolean panelLeft(int left, int imageW, int sw) {
        int spaceLeft = left - 10, spaceRight = sw - (left + imageW) - 10;
        if (Store.prefs.panelX >= 0) return Store.prefs.panelX < 0.5 ? spaceLeft >= MIN_PANEL || spaceRight < MIN_PANEL : spaceRight < MIN_PANEL && spaceLeft >= MIN_PANEL;
        return switch (Store.prefs.dock) {
            case "left" -> spaceLeft >= MIN_PANEL || spaceRight < MIN_PANEL;
            case "right" -> spaceRight < MIN_PANEL && spaceLeft >= MIN_PANEL;
            default -> spaceLeft >= MIN_PANEL;
        };
    }

    /** The panel beside a menu, never over it. False when neither side has room. */
    private static boolean placePanel(GuiGraphicsExtractor g, Font font, int left, int top, int imageW, int sw, int sh, Guide.Step step, int mx, int my) {
        int spaceLeft = left - 10, spaceRight = sw - (left + imageW) - 10;
        boolean useLeft = panelLeft(left, imageW, sw);
        int space = useLeft ? spaceLeft : spaceRight;
        if (space < MIN_PANEL) return false;
        int maxW = switch (String.valueOf(Store.prefs.panelWidth)) { case "narrow" -> 160; case "wide" -> 240; default -> MAX_PANEL; };
        int w = Math.min(maxW, space);
        int lo = useLeft ? 4 : left + imageW + 6, hi = useLeft ? left - 6 - w : sw - 4 - w;
        int x = Store.prefs.panelX < 0 ? (useLeft ? hi : lo) : Math.max(lo, Math.min(hi, (int) Math.round(Store.prefs.panelX * (sw - w))));
        besideMenu = true;
        try { panel(g, font, x, w, top, sh, step, mx, my); } finally { besideMenu = false; }
        return true;
    }

    /** For the HUD mover: the panel as it would sit beside a menu here. Its buttons don't work there. */
    static void previewPanel(GuiGraphicsExtractor g, int left, int top, int imageW, int imageH, int sw, int sh) {
        areaX = left; areaY = top; areaW = imageW; areaH = imageH;
        panelRect = new int[]{0, 0, 0, 0};
        Guide.Step step = Guide.last();
        if (step != null) placePanel(g, Minecraft.getInstance().font, left, top, imageW, sw, sh, step, -1, -1);
        begin(null);
    }

    /** Where the panel, inventory card and sign helper were last drawn (x, y, w, h). */
    static int[] panelRect = {0, 0, 0, 0}, cardRect = {0, 0, 0, 0}, signRect = {0, 0, 0, 0};

    // the highlight and its callout glide between positions on springs
    private static final Glow.Spring HL_X = new Glow.Spring(), HL_Y = new Glow.Spring(), CO_X = new Glow.Spring(), CO_Y = new Glow.Spring();
    private static int targetX, targetY;
    private static boolean hasTarget;
    private static double hlX, hlY;
    private static long hlSeen, coChangedAt;
    private static boolean hlFresh;
    private static String coHeadline = "";

    private static double areaX, areaY, areaW, areaH;
    private static boolean besideMenu; // the panel is being drawn next to a menu (so position settings apply)

    // the box only moves to a spot the guide has pointed at for a moment: a step that flashes up for a tick while a
    // menu settles (an inventory slot, a stand-in) never pulls it off course, so it goes straight to the real target
    private static final long SETTLE_MS = 0; // waiting made it feel laggy; half-loaded menus are held back in Guide instead
    private static Object candScreen;
    private static int candSlot = Integer.MIN_VALUE;
    private static long candSince;
    private static double confX, confY;  // the settled target the box is heading for
    private static boolean hlHidden = true;

    private static void drawHighlight(GuiGraphicsExtractor g, Object screen, int slot) {
        if (!hasTarget) return;
        hasTarget = false;
        long now = System.currentTimeMillis();
        if (screen != candScreen || slot != candSlot) { candScreen = screen; candSlot = slot; candSince = now; }
        boolean settled = now - candSince >= SETTLE_MS;
        if (!settled && (hlHidden || now - hlSeen > 1200)) { hlHidden = true; hlSeen = now; return; } // nothing shown yet: wait
        if (settled) { confX = targetX; confY = targetY; }
        hlFresh = hlHidden || now - hlSeen > 1200; // appearing: show it in place, don't fly in from an old spot
        hlHidden = false;
        hlSeen = now;
        hlX = HL_X.update(confX, now, hlFresh);
        hlY = HL_Y.update(confY, now, hlFresh);
        SlotStyle.draw(g, SlotStyle.current(), hlX, hlY, SlotStyle.color(), areaX, areaY, areaW, areaH);
    }

    /** A small bubble floating over each order that's ready to claim: what's waiting in it. */
    private static void claimBubbles(GuiGraphicsExtractor g, Font font, AbstractContainerScreen<?> screen, int left, int top) {
        long now = System.currentTimeMillis();
        double tax = Store.settings.tax();
        for (Orders.Order o : Orders.managed()) {
            if (!(o.claimable || o.full()) || o.slotIndex < 0) continue;
            Slot slot = null;
            for (Slot s : screen.getMenu().slots) if (s.index == o.slotIndex) { slot = s; break; }
            if (slot == null) continue;
            String label;
            int col;
            if (o.side == Orders.Side.SELL) {
                // the same sum as the popup when you claim: coins after tax, minus what those units cost you.
                // Only what's waiting: "Filled" also counts units you already claimed from this order.
                long units = o.waitingUnits(tax);
                double coins = !Double.isNaN(o.waiting) ? o.waiting : units * (Double.isNaN(o.price) ? 0 : o.price) * (1 - tax);
                Tracker.ItemBook book = Tracker.held(o.name);
                long matched = book == null ? 0 : Math.min(units, book.held);
                if (matched > 0) {
                    double profit = coins * matched / units - book.heldCost / book.held * matched;
                    label = (profit >= 0 ? "+" : "-") + Text.coins(Math.abs(profit));
                    col = profit >= 0 ? GOOD : BAD;
                } else {
                    label = Text.coins(coins) + " coins"; // never saw what you paid: coins, not profit
                    col = GREY;
                }
            } else {
                label = (Double.isNaN(o.waiting) ? Math.max(o.filled, o.amount) : o.waitingUnits(tax)) + "x";
                col = ACCENT;
            }
            double bob = Glow.animations() ? Math.sin(now / 380.0 + o.slotIndex) * 1.2 : 0;
            int tw = Theme.w(font, label);
            double bw = tw + 8, bh = 10, bx = left + slot.x + 8 - bw / 2, by = top + slot.y - 8 + bob;
            Fx.avoid(bx, by, bw, bh + 2);
            if (Flair.soapBubbles()) {
                // a soap film a little bigger than the label, floating a touch more
                double fb = Glow.animations() ? Math.sin(now / 520.0 + o.slotIndex * 1.7) * 0.8 : 0;
                Flair.soapBubble(g, o.name, bx - 2, by - 2 + fb, bw + 4, bh + 4, o.slotIndex);
                Hd.roundRect(g, bx + 1, by + 1 + fb, bw - 2, bh - 2, 4, 0x90101418);
                Theme.txt(g, font, label, (int) Math.round(bx + 4), (int) Math.round(by + 1 + fb), col, true);
                continue;
            }
            Flair.noteBubble(o.name, bx, by, bw, bh);
            Hd.glow(g, bx, by, bw, bh, 3, 5, col, (int) (0x30 + Glow.pulse(1600) * 0x20));
            Hd.roundRect(g, bx, by, bw, bh, 5, 0xE0141820, 0xE00C0E14);
            Hd.roundBorder(g, bx, by, bw, bh, 5, (col & 0xFFFFFF) | 0xC0000000);
            // the little tail pointing down at the slot
            Hd.roundRect(g, bx + bw / 2 - 1, by + bh - 0.5, 2, 2, 1, (col & 0xFFFFFF) | 0xC0000000);
            Theme.txt(g, font, label, (int) Math.round(bx + 4), (int) Math.round(by + 1), col, false);
        }
    }

    /** A small label beside the menu, level with the slot to click, joined to it by a thin line. */
    private static void callout(GuiGraphicsExtractor g, Font font, AbstractContainerScreen<?> screen, int left, int top,
                                int imageW, Guide.Step step, boolean right) {
        Slot target = null;
        for (Slot s : screen.getMenu().slots) if (s.index == step.slotIndex()) { target = s; break; }
        if (target == null || hlHidden) return; // the label follows the box: hidden while it waits for a settled target
        int lh = font.lineHeight + 1;
        int space = right ? screen.width - (left + imageW) - 10 : left - 10;
        if (space < 60) return;
        net.minecraft.world.item.ItemStack icon = target.getItem();
        boolean hasIcon = icon != null && !icon.isEmpty();
        int iconW = hasIcon ? 20 : 0;
        int w = Math.min(130 + iconW, space);
        List<FormattedCharSequence> lines = wrap(font, step.headline(), w - 12 - iconW);
        int h = Math.max(hasIcon ? 22 : 0, lines.size() * lh + 8);
        long now = System.currentTimeMillis();
        double sy = hlY + 8;
        int yTarget = Math.max(4, Math.min((int) Math.round(confY + 8 - h / 2.0), screen.height - h - 4));
        int xTarget = right ? left + imageW + 6 : left - 6 - w;
        double y = CO_Y.update(yTarget, now, hlFresh), x = CO_X.update(xTarget, now, hlFresh);
        if (!step.headline().equals(coHeadline)) { coHeadline = step.headline(); coChangedAt = now; }
        Glow.Reveal rv = Glow.Reveal.of(now - coChangedAt);
        if (rv.chars() < 1) lines = wrap(font, step.headline().substring(0, Math.round(step.headline().length() * rv.chars())), w - 12 - iconW);
        int c = SlotStyle.color() | 0xFF000000;
        if (Flair.gentleman()) {
            double gx = right ? x + w + 5 : x - 5 - Flair.GW;
            if (gx >= 2 && gx + Flair.GW <= screen.width - 2) {
                double gy = Math.max(2, Math.min(screen.height - Flair.GH - 2, y + h - Flair.GH + 2));
                Flair.gentleman(g, "callout", gx, gy, step.headline());
                Flair.tail(g, right ? x + w : x, y + h / 2.0, right, BG_BOTTOM, EDGE);
            }
        }
        double sx = right ? hlX + 17 : hlX - 1;
        double ex = right ? x : x + w;
        final double fsx = sx, fex = ex, fsy = sy;
        int march = Glow.animations() ? (int) (now / 90 % 4) : 0;
        Hd.physical(g, s -> {
            int a = (int) Math.round(Math.min(fsx, fex) * s), b = (int) Math.round(Math.max(fsx, fex) * s), yy = (int) Math.round(fsy * s);
            int step4 = 4 * s, dash = 2 * s;
            int off = (right ? march : 3 - march) * s;
            for (int i = a + off; i < b; i += step4) g.fill(i, yy, Math.min(b, i + dash), yy + 1, (c & 0xFFFFFF) | 0xB0000000);
        });
        Fx.avoid(x, y, w, h);
        Hd.roundRect(g, x, y, w, h, RADIUS, BG_TOP, BG_BOTTOM);
        if (Theme.current().id().equals("glass")) glassSheen(g, x, y, w, h);
        Hd.roundBorder(g, x, y, w, h, RADIUS, EDGE);
        Glow.aura(g, x, y, w, h, c, 2, RADIUS);
        Hd.roundRect(g, right ? x + 2 : x + w - 4, y + 3, 2, h - 6, 1, c);
        if (hasIcon) {
            float bob = Glow.animations() ? (float) Math.sin(now / 420.0) * 0.8f : 0;
            Hd.haze(g, x + 7, y + h / 2.0 - 5 + bob, 14, 10, 4, c, 0x30);
            g.item(icon, (int) Math.round(x) + 6, (int) Math.round(y + h / 2.0 - 8 + bob));
        }
        int ty = (int) Math.round(y + (h - lines.size() * lh) / 2.0) + 1, tx = (int) Math.round(x) + 7 + iconW + Math.round(rv.dx());
        int textA = Math.max(5, (int) (255 * rv.alpha()));
        if (rv.scale() < 1) {
            g.pose().pushMatrix();
            g.pose().translate(tx, ty);
            g.pose().scale(rv.scale(), rv.scale());
            g.pose().translate(-tx, -ty);
        }
        for (FormattedCharSequence s : lines) { Theme.txt(g, font, s, tx, ty, (textA << 24) | (WHITE & 0xFFFFFF), true); ty += lh; }
        if (rv.scale() < 1) g.pose().popMatrix();
    }

    /**
     * The full panel at a given spot; also used by the dashboard screen. What it shows depends on the detail level
     * (super minimal: just the next step; minimal: + session number; informative: the full panel; elaborate: + more
     * reasons and stats), and the order on the theme's layout (some themes put the next step first).
     */
    public static void panel(GuiGraphicsExtractor g, Font font, int x, int w, int yWanted, int screenH, Guide.Step step, int mx, int my) {
        applyTheme();
        int inner = w - PAD * 2;
        int lh = font.lineHeight + 1;
        Poller.Snapshot snap = Poller.snapshot();
        Planner.Plan plan = snap == null ? null : snap.plan();
        long now = System.currentTimeMillis();
        Theme theme = Theme.current();
        String detail = Store.prefs.detail == null ? "informative" : Store.prefs.detail;
        boolean elaborate = detail.equals("elaborate");

        // which sections, in which order
        List<String> order = new ArrayList<>(switch (detail) {
            case "super" -> List.of("next");
            case "minimal" -> List.of("header", "hero", "next", "risky");
            case "elaborate" -> List.of("header", "hero", "tiles", "meters", "graph", "next", "risky", "plan", "stats");
            default -> List.of("header", "hero", "tiles", "meters", "graph", "next", "risky", "plan");
        });
        if (!LossGuard.asking().isEmpty() || !LossGuard.holding().isEmpty()) order.add(order.indexOf("next") + 1, "loss");
        if (!order.contains("hero")) order.add("cashout"); // normally a button beside the profit; on its own when that isn't shown
        if (order.contains("tiles") && Flippers.on() && Store.prefs.flippersPanel) order.add(order.indexOf("graph") + 1, "flippers");
        if (theme.nextFirst() && order.contains("header")) {
            boolean loss = order.remove("loss");
            order.remove("next");
            order.remove("risky");
            int at = order.indexOf("header") + 1;
            order.add(at, "risky");
            if (loss) order.add(at, "loss");
            order.add(at, "next");
        }

        // slide in a little when a menu opens
        Object screen = Minecraft.getInstance().gui.screen();
        if (screen != lastScreen) {
            lastScreen = screen;
            if (now - lastPanelAt > 1200) openedAt = now; // only when the bazaar first opens, not menu to menu
        }
        lastPanelAt = now;
        String ent = Store.prefs.entrance == null ? "slide" : Store.prefs.entrance;
        if (!ent.equals("slide") && !Glow.animations()) ent = "none";
        long since = now - openedAt;
        if (ent.equals("slide")) {
            float t = Math.min(1f, since / 200f);
            int slide = Math.round((1 - (1 - (1 - t) * (1 - t))) * -10);
            x += slide;
        }
        int cx = x + PAD;

        double session = Tracker.sessionProfit(), hours = Tracker.sessionHours();
        shownSession += (session - shownSession) * 0.18;
        if (Math.abs(session - shownSession) < 1) shownSession = session;

        // measure every section
        String[] tag = tagFor(step);
        int tagW = Theme.w(font, tag[0]) + 8;
        List<FormattedCharSequence> head = wrap(font, step.headline(), inner - 10 - tagW);
        List<FormattedCharSequence> details = new ArrayList<>();
        for (String d : step.details()) if (!d.isEmpty()) details.addAll(wrap(font, d, inner - 10));
        int nextH = 5 + (head.size() + details.size()) * lh + 4;

        String footer = detail.equals("super") || detail.equals("minimal") ? null : footerText(snap);
        Flip risky = Guide.riskyOffer();
        List<FormattedCharSequence> riskLines = new ArrayList<>();
        if (risky != null) {
            riskLines.addAll(wrap(font, risky.name() + "  " + signed(risky.profitPerHour()) + "/h potential", inner - 10));
            for (int i = 0; i < Math.min(elaborate ? 4 : 2, risky.warnings().size()); i++) riskLines.addAll(wrap(font, risky.warnings().get(i), inner - 10));
        }
        int riskH = risky == null ? 0 : 5 + lh + riskLines.size() * lh + 3 + lh + 4 + 4;
        // losses: the one to answer, then what you chose to hold
        List<LossGuard.Loss> lossAsk = LossGuard.asking(), lossHeld = LossGuard.holding();
        List<FormattedCharSequence> lossLines = new ArrayList<>();
        if (!lossAsk.isEmpty()) {
            LossGuard.Loss l = lossAsk.get(0);
            lossLines.addAll(wrap(font, l.qty() + "x " + l.name() + "  " + l.amount(), inner - 14));
            lossLines.addAll(wrap(font, "Cost " + Text.price(l.cost()) + ", brings " + Text.price(l.net()) + " after tax", inner - 14));
            if (lossAsk.size() > 1) lossLines.addAll(wrap(font, "+" + (lossAsk.size() - 1) + " more to answer after this", inner - 14));
        }
        int heldShown = Math.min(3, lossHeld.size()), heldRow = lh + 4;
        int lossAskH = lossAsk.isEmpty() ? 0 : 5 + lh + lossLines.size() * lh + 3 + lh + 3 + 5;
        int lossH = lossAskH + (lossAskH > 0 && heldShown > 0 ? 4 : 0) + heldShown * heldRow + (lossHeld.size() > heldShown ? lh : 0);
        int cashH = lh + 3;
        int heroH = font.lineHeight * 2 + 3, tileH = lh * 2 + 6, meterH = lh + 6 + lh + 1;
        List<String> stats = new ArrayList<>();
        if (elaborate) {
            stats.add("Best flip " + signed(Tracker.bestFlip()) + "   total flips " + Tracker.sessionFlips());
            stats.add("Watched " + Store.history.coveredMinutes() + " min   mode " + Store.settings.riskMode
                    + (snap == null ? "" : "   data " + Math.max(0, (now - snap.market().lastUpdated) / 1000) + "s"));
        }
        int fixedH = PAD * 2 + (footer == null ? 0 : GAP + lh);
        for (String sec : order) fixedH += switch (sec) {
            case "header" -> lh + GAP;
            case "hero" -> heroH + GAP;
            case "tiles" -> tileH + GAP;
            case "meters" -> meterH + GAP;
            case "graph" -> GRAPH_H + lh + 2 + GAP;
            case "flippers" -> lh + GAP;
            case "next" -> nextH + GAP;
            case "risky" -> risky == null ? 0 : riskH + GAP;
            case "loss" -> lossH + GAP;
            case "cashout" -> cashH + GAP;
            case "plan" -> lh;
            case "stats" -> stats.size() * lh + GAP;
            default -> 0;
        };
        fixedH -= GAP; // no gap after the last section
        // cards / divided: every section measured on its own, with room for its card or divider
        String layout = Store.prefs.layout == null ? "stacked" : Store.prefs.layout;
        boolean cards = layout.equals("cards"), sectioned = cards || layout.equals("divided");
        int cardPad = cards ? PAD : 0, between = cards ? 4 : GAP + 4, outer = cards ? 0 : PAD;
        int G = sectioned ? cardPad * 2 + between : GAP; // from one section's end to the next one's start
        java.util.Map<String, Integer> secH = new java.util.HashMap<>();
        for (String sec : order) secH.put(sec, switch (sec) {
            case "header" -> lh;
            case "hero" -> heroH;
            case "tiles" -> tileH;
            case "meters" -> lh * 2 + 6; // what meters() really advances
            case "graph" -> GRAPH_H + lh + 2;
            case "flippers" -> lh;
            case "next" -> nextH;
            case "risky" -> risky == null ? 0 : riskH;
            case "loss" -> lossH;
            case "cashout" -> cashH;
            case "plan" -> lh;
            case "stats" -> stats.size() * lh;
            default -> 0;
        });
        if (sectioned) {
            int n = 0, sum = 0;
            for (String sec : order) { int sh = secH.get(sec); if (sh > 0) { n++; sum += sh + cardPad * 2; } }
            fixedH = outer * 2 + sum + Math.max(0, n - 1) * between + (footer == null ? 0 : 3 + lh);
        }
        int maxH = screenH - 8;

        // plan rows that fit (informative: up to 4, elaborate: as many as fit, with a reason line)
        List<List<Line>> planRows = new ArrayList<>();
        int planH = 0, hidden = 0;
        Flip pick = Guide.currentPick();
        String focus = pick == null ? null : pick.id();
        boolean showPlan = order.contains("plan") && plan != null;
        if (showPlan) {
            int cap = elaborate ? 99 : 4;
            for (Flip f : plan.picks()) {
                List<Line> r = planRow(font, f, inner, f.id().equals(focus), elaborate);
                int h = r.size() * lh + 3;
                if (planRows.size() >= cap || fixedH + planH + h + lh > maxH) { hidden = plan.picks().size() - planRows.size(); break; }
                planRows.add(r);
                planH += h;
            }
        }
        boolean noPicks = showPlan && plan.picks().isEmpty();
        int h = fixedH + planH + (hidden > 0 || noPicks ? lh : 0);
        secH.put("plan", lh + planH + (hidden > 0 || noPicks ? lh : 0));
        if (besideMenu) {
            String al = String.valueOf(Store.prefs.panelAlign);
            if (al.equals("middle")) yWanted = (int) Math.round(areaY + areaH / 2 - h / 2.0);
            else if (al.equals("bottom")) yWanted = (int) Math.round(areaY + areaH - h);
        }
        if (besideMenu && Store.prefs.panelY >= 0) yWanted = 4 + (int) Math.round(Store.prefs.panelY * Math.max(0, screenH - 8 - h));
        int y = Math.max(4, Math.min(yWanted, screenH - 4 - h));
        panelRect = new int[]{x, y, w, h};

        // the opening animation: fades, a rise, a zoom, an unroll, or sections one after another (cascade)
        float e = ent.equals("none") || ent.equals("slide") || ent.equals("cascade") ? 1f
                : ease(since / (ent.equals("unroll") ? 340f : 260f));
        boolean posed = false, clipped = false;
        if (e < 1f) {
            switch (ent) {
                case "fade" -> Hd.fade = e;
                case "rise" -> { Hd.fade = e; g.pose().pushMatrix(); g.pose().translate(0, (1 - e) * 10); posed = true; }
                case "zoom" -> {
                    Hd.fade = e;
                    float k = 0.9f + 0.1f * e;
                    g.pose().pushMatrix();
                    g.pose().translate(x + w / 2f, y + h / 2f);
                    g.pose().scale(k, k);
                    g.pose().translate(-(x + w / 2f), -(y + h / 2f));
                    posed = true;
                }
                case "unroll" -> {
                    g.enableScissor(x - 12, y - 12, x + w + 12, y - 12 + Math.max(1, Math.round((h + 24) * e)));
                    clipped = true;
                }
                default -> {}
            }
        }
        try {
        shadow(g, x, y, w, h, cards);
        if (!cards) {
            panelBox(g, x, y, w, h);
            Glow.aura(g, x, y, w, h, ACCENT, 3, RADIUS);
            Hd.hairline(g, x + RADIUS, x + w - RADIUS, y + 0.5, (ACCENT & 0xFFFFFF) | 0xB0000000); // accent line along the top
        }

        int ty = sectioned ? y + outer + cardPad : y + PAD;
        tooltip = null;
        int secIndex = 0;
        boolean cascading = ent.equals("cascade") && since < 260 + order.size() * 45L;
        for (String sec : order) {
            int sh = secH.getOrDefault(sec, 0);
            if (sectioned && sh <= 0) continue;
            if (cascading) {
                float ei = ease((since - secIndex * 45f) / 220f);
                Hd.fade = ei;
                g.pose().pushMatrix();
                g.pose().translate((1 - ei) * -8, 0);
            }
            if (cards) {
                card(g, x, ty - cardPad, w, sh + cardPad * 2);
                if (secIndex == 0) Hd.hairline(g, x + RADIUS, x + w - RADIUS, ty - cardPad + 0.5, (ACCENT & 0xFFFFFF) | 0xB0000000);
            } else if (sectioned && secIndex > 0) {
                Hd.hairline(g, x + PAD, x + w - PAD, ty - between / 2.0, theme.light() ? 0x22000000 : 0x26FFFFFF);
            }
            secIndex++;
            try {
            switch (sec) {
                case "header" -> {
                    Theme.grad(g, font, "BAZAAR EDGE", cx, ty, Theme.titleStops(), 5200, 1f, true, 0);
                    double allTime = Tracker.allTimeProfit();
                    String totalV = signed(allTime);
                    int tvw = Theme.w(font, totalV);
                    Theme.grad(g, font, totalV, x + w - PAD - tvw, ty, allTime < 0 ? Theme.loss() : Theme.realised(), 6500, 1f, false, 0);
                    Theme.txt(g, font, "all time", x + w - PAD - tvw - 4 - Theme.w(font, "all time"), ty, DIM, false);
                    ty += lh + G;
                }
                case "hero" -> {
                    String hero = signed(shownSession);
                    if (lastSession != Double.NEGATIVE_INFINITY && session > lastSession + 0.5) { deltaAmt = session - lastSession; deltaAt = now; }
                    lastSession = session;
                    float flash = Glow.animations() ? Math.max(0, 1 - (now - deltaAt) / 700f) : 0;
                    Theme.grad(g, font, hero, cx, ty, session < 0 ? Theme.loss() : Theme.realised(), 3600, 2f, true, flash * 0.6f);
                    int heroW = Theme.w(font, hero) * 2;
                    if (Glow.animations() && now - deltaAt < 1600) {
                        float k = (now - deltaAt) / 1600f;
                        String dtxt = "+" + Text.coins(deltaAmt);
                        int a = Math.max(5, (int) (255 * (1 - k * k)));
                        Theme.txt(g, font, dtxt, cx + heroW - Theme.w(font, dtxt), (int) (ty - 2 - k * 9), (a << 24) | (GOOD & 0xFFFFFF), true);
                    }
                    double recent = Tracker.recentPerHour(); // the last hour of sales, not the whole session
                    String rate = Double.isNaN(recent) ? "this session" : signed(recent) + "/h";
                    // the cash out button on the right, two lines tall so there's room for the labels
                    boolean out = CashOut.on();
                    int cw = Math.max(Theme.w(font, "Cash"), Math.max(Theme.w(font, "out"), Theme.w(font, "Stop"))) + 12;
                    int cbx = cx + inner - cw, cbh = lh * 2 + 2, cby = ty + (heroH - cbh) / 2;
                    boolean onCash = mx >= cbx && mx < cbx + cw && my >= cby && my < cby + cbh;
                    goldButton(g, font, cbx, cby, cw, cbh, out ? List.of("Stop") : List.of("Cash", "out"), mx, my, CashOut::toggle);
                    int room = cbx - 6 - (cx + heroW + 8);
                    String lab = null;
                    for (String l : out ? new String[]{"CASHING OUT", "CASHING"} : new String[]{"FLIP PROFIT", "PROFIT"}) if (Theme.w(font, l) <= room) { lab = l; break; }
                    if (lab != null) Theme.txt(g, font, lab, cx + heroW + 8, ty + 1, out ? WARN : DIM, false);
                    if (Theme.w(font, rate) <= room)
                        Theme.txt(g, font, rate, cx + heroW + 8, ty + lh + 1, Double.isNaN(recent) ? GREY : recent >= 0 ? GOOD : BAD, false);
                    if (onCash) tooltip = cashTip();
                    else if (mx >= cx && mx < cx + inner && my >= ty && my < ty + heroH) tooltip = heroTip();
                    ty += heroH + G;
                }
                case "tiles" -> {
                    int tw = (inner - 8) / 3;
                    double pend = Profit.pending(), avg = Tracker.avgPlaceSeconds();
                    if (tile(g, font, cx, ty, tw, tileH, "PENDING", (Profit.pendingPartial() ? ">" : "") + signed(pend), pend < 0 ? BAD : WHITE, mx, my)) {
                        List<String> t2 = new ArrayList<>(List.of("If your open orders finished at today's prices"));
                        int n = 0;
                        for (String[] b : Profit.breakdown()) { if (n++ >= 5) break; t2.add(b[0] + "  " + b[1]); }
                        if (Profit.breakdown().isEmpty()) t2.add("Nothing open");
                        tooltip = t2;
                    }
                    if (tile(g, font, cx + tw + 4, ty, tw, tileH, "FLIPS", Tracker.sessionFlips() + (Fx.streak() >= 2 ? "  x" + Fx.streak() : ""), WHITE, mx, my))
                        tooltip = List.of("Flips sold this session: " + Tracker.sessionFlips(), "Profit streak: " + Fx.streak(),
                                "Best single flip: " + signed(Tracker.bestFlip()));
                    if (tile(g, font, cx + (tw + 4) * 2, ty, tw, tileH, "SPEED", Double.isNaN(avg) ? "-" : String.format("%.1fs", avg), WHITE, mx, my))
                        tooltip = List.of("Time from /flip to the order placed", "Average of your last 10 orders",
                                Tracker.bestPlaceSeconds() > 0 ? String.format("Best ever: %.1fs", Tracker.bestPlaceSeconds()) : "No best yet");
                    ty += tileH + G;
                }
                case "meters" -> { ty = meters(g, font, x, w, cx, inner, ty, lh, now); ty += G; }
                case "graph" -> { graph(g, font, cx, ty, inner, mx, my); ty += GRAPH_H + lh + 2 + G; }
                case "flippers" -> { flippersLine(g, font, x, w, cx, inner, ty, lh, mx, my); ty += lh + G; }
                case "next" -> { nextBox(g, font, step, tag, tagW, head, details, cx, inner, ty, nextH, lh, now); ty += nextH + G; }
                case "risky" -> {
                    if (risky == null) break;
                    final String rid = risky.id();
                    Hd.roundRect(g, cx, ty, inner, riskH, RADIUS - 1, INSET);
                    Hd.roundBorder(g, cx, ty, inner, riskH, RADIUS - 1, (WARN & 0xFFFFFF) | 0x90000000);
                    if (!theme.flat()) Hd.glow(g, cx, ty, inner, riskH, 4, RADIUS - 1, WARN, (int) (0x20 + Glow.pulse(1800) * 0x20));
                    int ry = ty + 5;
                    Theme.grad(g, font, "RISKY FLIP", cx + 7, ry, new int[]{WARN, Glow.mix(WARN, 0xFFFF8A6B, 0.5f), WARN}, 3000, 1f, false, 0);
                    String ask = "Take it?";
                    Theme.txt(g, font, ask, cx + inner - 7 - Theme.w(font, ask), ry, DIM, false);
                    ry += lh;
                    for (int i = 0; i < riskLines.size(); i++) { Theme.txt(g, font, riskLines.get(i), cx + 7, ry, i == 0 ? WHITE : GREY, false); ry += lh; }
                    ry += 3;
                    int bw = (inner - 14 - 6) / 2, bh = lh + 3;
                    button(g, font, cx + 7, ry, bw, bh, "Take it", GOOD, mx, my, () -> Guide.acceptRisky(rid));
                    button(g, font, cx + 7 + bw + 6, ry, bw, bh, "No", BAD, mx, my, () -> Guide.declineRisky(rid));
                    ty += riskH + G;
                }
                case "loss" -> {
                    if (lossAskH > 0) {
                        final LossGuard.Loss l = lossAsk.get(0);
                        Hd.roundRect(g, cx, ty, inner, lossAskH, RADIUS - 1, INSET);
                        Hd.roundBorder(g, cx, ty, inner, lossAskH, RADIUS - 1, (BAD & 0xFFFFFF) | 0x90000000);
                        int ly = ty + 5;
                        Theme.grad(g, font, "SELL AT A LOSS?", cx + 7, ly, Theme.loss(), 3000, 1f, false, 0);
                        ly += lh;
                        for (int i = 0; i < lossLines.size(); i++) { Theme.txt(g, font, lossLines.get(i), cx + 7, ly, i == 0 ? WHITE : GREY, false); ly += lh; }
                        ly += 3;
                        int bw = (inner - 14 - 6) / 2, bh = lh + 3;
                        button(g, font, cx + 7, ly, bw, bh, "Sell", BAD, mx, my, () -> LossGuard.choose(l, true));
                        button(g, font, cx + 7 + bw + 6, ly, bw, bh, "Hold", GOOD, mx, my, () -> LossGuard.choose(l, false));
                        ty += lossAskH;
                        if (heldShown > 0) ty += 4;
                    }
                    for (int i = 0; i < heldShown; i++) {
                        final LossGuard.Loss l = lossHeld.get(i);
                        int bw = Theme.w(font, "Sell") + 8;
                        button(g, font, cx + inner - bw, ty, bw, lh + 2, "Sell", GREY, mx, my, () -> LossGuard.choose(l, true));
                        String amt = l.amount();
                        int aw = Theme.w(font, amt);
                        Theme.txt(g, font, amt, cx + inner - bw - 6 - aw, ty + 2, BAD, false);
                        Theme.txt(g, font, Theme.fit(font, "Holding " + l.qty() + "x " + l.name(), inner - bw - 12 - aw), cx, ty + 2, GREY, false);
                        ty += heldRow;
                    }
                    if (lossHeld.size() > heldShown) { Theme.txt(g, font, "+" + (lossHeld.size() - heldShown) + " more held", cx, ty, DIM, false); ty += lh; }
                    ty += G;
                }
                case "cashout" -> {
                    boolean out = CashOut.on();
                    if (out) {
                        int bw = Theme.w(font, "Stop") + 14;
                        Theme.grad(g, font, "CASHING OUT", cx, ty + 2, new int[]{WARN, Glow.mix(WARN, 0xFFFFFFFF, 0.4f), WARN}, 3000, 1f, false, 0);
                        goldButton(g, font, cx + inner - bw, ty, bw, lh + 3, List.of("Stop"), mx, my, CashOut::stop);
                    } else goldButton(g, font, cx, ty, inner, lh + 3, List.of("Cash out"), mx, my, CashOut::start);
                    if (mx >= cx && mx < cx + inner && my >= ty && my < ty + cashH) tooltip = cashTip();
                    ty += cashH + G;
                }
                case "plan" -> {
                    Theme.txt(g, font, "PLAN", cx, ty, DIM, false);
                    if (plan != null) {
                        String lim = plan.picks().isEmpty() ? "" : signed(plan.profitPerHour()) + "/h";
                        Theme.txt(g, font, lim, x + w - PAD - Theme.w(font, lim), ty, GREY, false);
                    }
                    ty += lh;
                    for (List<Line> r : planRows) {
                        String id = r.get(0).id();
                        int rowTop = ty;
                        if (id.equals(focus)) {
                            g.fill(x + 1, ty - 1, x + w - 1, ty + r.size() * lh + 1, Hd.f(FOCUS));
                            Hd.roundRect(g, x + 1, ty - 1, 2, r.size() * lh + 2, 1, ACCENT);
                        }
                        if (mx >= x && mx < x + w && my >= ty - 1 && my < ty + r.size() * lh + 1)
                            g.fill(x + 1, ty - 1, x + w - 1, ty + r.size() * lh + 1, Hd.f(theme.light() ? 0x10000000 : 0x12FFFFFF));
                        for (Line l : r) {
                            Theme.txt(g, font, l.text(), cx, ty, l.color(), false);
                            if (l.right() != null) Theme.txt(g, font, l.right(), x + w - PAD - Theme.w(font, l.right()), ty, l.color(), false);
                            ty += lh;
                        }
                        rows.add(new Row(x, rowTop - 1, x + w, ty + 2, id));
                        ty += 3;
                    }
                    if (hidden > 0) { Theme.txt(g, font, "+" + hidden + " more" + (elaborate ? " (taller window shows them)" : ""), cx, ty, DIM, false); ty += lh; }
                    else if (noPicks) { Theme.txt(g, font, Guide.waitReason(), cx, ty, GREY, false); ty += lh; }
                    ty += G;
                }
                case "stats" -> {
                    for (String s2 : stats) { Theme.txt(g, font, Theme.fit(font, s2, inner), cx, ty, DIM, false); ty += lh; }
                    ty += G;
                }
                default -> {}
            }
            } finally {
                if (cascading) { g.pose().popMatrix(); Hd.fade = 1f; }
            }
        }
        if (footer != null) Theme.txt(g, font, footer, cx, sectioned ? ty - G + cardPad + 3 : ty - 2, Poller.lastError() != null ? BAD : DIM, false);
        if (tooltip != null) drawTooltip(g, font, tooltip, mx, my);
        } finally {
            Hd.fade = 1f;
            if (posed) g.pose().popMatrix();
            if (clipped) g.disableScissor();
        }
    }

    /** Ease out: quick start, gentle landing. 0..1 in, 0..1 out (clamped). */
    private static float ease(float t) {
        t = Math.max(0f, Math.min(1f, t));
        float u = 1 - t;
        return 1 - u * u * u;
    }

    private static boolean shadowOn() {
        String sh = Store.prefs.panelShadow;
        return sh != null && !sh.equals("off");
    }

    /** A soft shadow under the whole panel, if chosen (the cards layout gives each card its own). */
    private static void shadow(GuiGraphicsExtractor g, double x, double y, double w, double h, boolean cards) {
        if (!shadowOn() || cards) return;
        boolean deep = Store.prefs.panelShadow.equals("deep");
        Hd.glow(g, x, y + (deep ? 4 : 2), w, h, deep ? 12 : 7, RADIUS, 0x000000, deep ? 0xA0 : 0x70);
    }

    /** One section's card in the cards layout: the panel's surface and edge, with its own shadow if chosen. */
    private static void card(GuiGraphicsExtractor g, int x, int y, int w, int h) {
        if (shadowOn()) {
            boolean deep = Store.prefs.panelShadow.equals("deep");
            Hd.glow(g, x, y + (deep ? 3 : 2), w, h, deep ? 9 : 5, RADIUS, 0x000000, deep ? 0x90 : 0x60);
        }
        panelBox(g, x, y, w, h);
    }

    /** Coins in orders vs free, and order slots. Returns the y after it. */
    private static int meters(GuiGraphicsExtractor g, Font font, int x, int w, int cx, int inner, int ty, int lh, long now) {
        double locked = Profit.inOrders(), free = Math.max(0, Store.settings.purse);
        String coins = Text.coins(locked) + " in orders  " + Text.coins(free) + " free";
        Theme.txt(g, font, "COINS", cx, ty, DIM, false);
        String cf = Theme.fit(font, coins, inner - 40);
        Theme.txt(g, font, cf, x + w - PAD - Theme.w(font, cf), ty, GREY, false);
        int by = ty + lh + 1;
        Hd.roundRect(g, cx, by, inner, 3, 1.5, INSET);
        double share = locked + free <= 0 ? 0 : locked / (locked + free);
        shownShare = Glow.animations() ? shownShare + (share - shownShare) * 0.12 : share;
        int fillW = (int) Math.round(inner * shownShare);
        if (fillW > 0) Hd.roundRect(g, cx, by, fillW, 3, 1.5, Glow.mix(ACCENT, 0xFFFFFFFF, 0.15f), ACCENT);
        if (Glow.animations() && fillW > 8) {
            final int fcx = cx, fby = by, ffw = fillW;
            Hd.physical(g, s -> {
                int span = ffw * s, at = (int) ((now % 2800) / 2800f * (span + 24 * s)) - 12 * s;
                for (int i = 0; i < 12 * s; i++) {
                    int px = fcx * s + at + i;
                    if (px < fcx * s || px >= fcx * s + span) continue;
                    int a = (int) (0x80 * (1 - Math.abs(i - 6 * s) / (6f * s)));
                    g.fill(px, fby * s, px + 1, (fby + 3) * s, (Math.max(0, a) << 24) | 0xFFFFFF);
                }
            });
        }
        ty = by + 5;
        int used = Orders.mine().size(), slotsN = Store.settings.orderSlots;
        Theme.txt(g, font, "SLOTS", cx, ty, DIM, false);
        String slotTxt = used + "/" + slotsN;
        int pipsRight = x + w - PAD - Theme.w(font, slotTxt) - 5;
        Theme.txt(g, font, slotTxt, x + w - PAD - Theme.w(font, slotTxt), ty, used >= slotsN ? WARN : GREY, false);
        int pip = 5, gap = 2, n = Math.min(slotsN, Math.max(1, (pipsRight - (cx + 34)) / (pip + gap)));
        for (int i = 0; i < n; i++) {
            int px = pipsRight - (n - i) * (pip + gap);
            int pc = i < used ? (i == used - 1 ? Glow.mix(ACCENT, 0xFFFFFFFF, Glow.pulse(1600) * 0.45f) : ACCENT) : INSET;
            Hd.roundRect(g, px, ty + 2, pip, pip, 1.5, pc);
        }
        return ty + lh;
    }

    /** How many are flipping now and what they make together. Hover lists them; outside a menu, a click opens the list. */
    private static void flippersLine(GuiGraphicsExtractor g, Font font, int x, int w, int cx, int inner, int ty, int lh, int mx, int my) {
        Flippers.wanted();
        dev.bazaaredge.engine.Live.Board b = Flippers.board();
        boolean hover = mx >= cx && mx < cx + inner && my >= ty && my < ty + lh;
        Theme.txt(g, font, "FLIPPERS", cx, ty, DIM, false);
        String live = b == null ? (Flippers.failed() ? "offline" : "...") : b.live() + " live";
        String rate = b == null || b.live() == 0 ? "" : signed(b.perHour()) + "/h";
        int right = x + w - PAD;
        if (!rate.isEmpty()) {
            Theme.txt(g, font, rate, right - Theme.w(font, rate), ty, b.perHour() >= 0 ? GOOD : BAD, false);
            right -= Theme.w(font, rate) + 8;
        }
        int lx = right - Theme.w(font, live);
        Theme.txt(g, font, live, lx, ty, hover ? WHITE : GREY, false);
        if (b != null && b.live() > 0) Hd.roundRect(g, lx - 7, ty + 2, 4, 4, 2, Glow.mix(GOOD, 0xFFFFFFFF, Glow.pulse(1600) * 0.4f));
        Object open = Minecraft.getInstance().gui.screen();
        boolean menu = open instanceof AbstractContainerScreen<?>;
        if (hover) {
            List<String> tip = new ArrayList<>(List.of("Flipping now" + (menu ? "" : " (click for details)")));
            if (b == null) tip.add(Flippers.failed() ? "Can't reach the server right now" : "Loading");
            else if (b.flippers().isEmpty()) tip.add("Nobody right now");
            else {
                int n = 0;
                for (dev.bazaaredge.engine.Live.Flipper f : b.flippers()) {
                    if (n++ >= 8) { tip.add("and " + (b.live() - 8) + " more"); break; }
                    tip.add(f.shownName() + "  " + (Double.isNaN(f.perHour()) ? "just started" : signed(f.perHour()) + "/h") + "  " + signed(f.profit()));
                }
            }
            tooltip = tip;
        }
        if (!menu && open instanceof net.minecraft.client.gui.screens.Screen parent)
            buttons.add(new Btn(cx, ty, inner, lh, () -> Minecraft.getInstance().gui.setScreen(StatsScreen.live(parent))));
    }

    /** The next step: tag, headline, details, with the step-change flash and the chosen transition. */
    private static void nextBox(GuiGraphicsExtractor g, Font font, Guide.Step step, String[] tag, int tagW,
                                List<FormattedCharSequence> head, List<FormattedCharSequence> details,
                                int cx, int inner, int ty, int nextH, int lh, long now) {
        int toneColor = Integer.parseUnsignedInt(tag[1], 16);
        if (!step.headline().equals(lastHeadline)) { lastHeadline = step.headline(); stepAt = now; }
        float sf = Glow.animations() ? Math.max(0, 1 - (now - stepAt) / 520f) : 0;
        int r = Math.max(1, RADIUS - 1);
        Hd.roundRect(g, cx, ty, inner, nextH, r, INSET);
        if (sf > 0) {
            Hd.roundRect(g, cx, ty, inner, nextH, r, ((int) (sf * 0x30) << 24) | (toneColor & 0xFFFFFF));
            Hd.roundBorder(g, cx, ty, inner, nextH, r, ((int) (sf * 0xD0) << 24) | (toneColor & 0xFFFFFF));
            if (!Theme.current().flat()) Hd.glow(g, cx, ty, inner, nextH, 4, r, toneColor, (int) (sf * 0x40));
        }
        Hd.roundRect(g, cx, ty + 1, 2, nextH - 2, 1, toneColor);
        boolean actionable = !tag[0].equals("WAIT") && !tag[0].equals("...");
        int tagX = cx + inner - tagW - 3;
        int tagA = 0x38 + (actionable ? (int) (Glow.pulse(1400) * 0x38) : 0);
        Hd.roundRect(g, tagX, ty + 4, tagW, lh, lh / 2.0, (toneColor & 0xFFFFFF) | (tagA << 24));
        Theme.txt(g, font, tag[0], tagX + 4, ty + 5, toneColor, false);
        Glow.Reveal rv = Glow.Reveal.of(now - stepAt);
        int ny = ty + 5, slideX = Math.round(rv.dx());
        int ra = Math.max(5, (int) (255 * rv.alpha()));
        List<FormattedCharSequence> headShown = rv.chars() < 1
                ? wrap(font, step.headline().substring(0, Math.round(step.headline().length() * rv.chars())), inner - 10 - tagW) : head;
        for (FormattedCharSequence s : headShown) { Theme.txt(g, font, s, cx + 7 + slideX, ny, (ra << 24) | (WHITE & 0xFFFFFF), true); ny += lh; }
        ny = ty + 5 + head.size() * lh;
        for (FormattedCharSequence s : details) { Theme.txt(g, font, s, cx + 7 + slideX, ny, (ra << 24) | (GREY & 0xFFFFFF), false); ny += lh; }
        if ((tag[0].equals("WAIT") || tag[0].equals("EXIT")) && !Orders.mine().isEmpty()) {
            double prog = Math.min(1, Orders.minutesSinceRead() / Math.max(0.1, Store.settings.checkEveryMinutes));
            Hd.roundRect(g, cx + 3, ty + nextH - 2, (inner - 6) * prog, 1.5, 0.75, (toneColor & 0xFFFFFF) | 0xA0000000);
        }
    }

    private static List<String> tooltip;

    /** What the big number is: sold minus cost, after tax, with this session's figures. */
    private static List<String> heroTip() {
        double[] f = Tracker.sessionFlow();
        List<String> t = new ArrayList<>();
        t.add("Flip profit: sold for, minus what those items cost (after tax)");
        t.add("Sold for  " + Text.coins(f[0]));
        t.add("Those items cost  -" + Text.coins(f[1]));
        t.add("Profit  " + signed(f[0] - f[1]) + "   (tax taken: " + Text.coins(f[2]) + ")");
        if (Math.abs(f[0] - f[1] - Tracker.sessionProfit()) > 1000) t.add("Breakdown counts flips since the stats update");
        double hrs = Tracker.sessionHours();
        t.add("Per hour: profit sold in the last hour" + (hrs < 1 ? " (this session so far)" : ""));
        if (hrs >= 1) t.add("Whole session average  " + signed(Tracker.sessionProfit() / hrs) + "/h");
        t.add("Open orders aren't counted until sold: that's PENDING");
        t.add("Full stats: Stats on the inventory card, or /bzedge stats");
        return t;
    }

    /** A button of polished gold: the metal's light and dark drift across it, with a bright glint passing now and then. */
    private static void goldButton(GuiGraphicsExtractor g, Font font, int x, int y, int w, int h, List<String> lines, int mx, int my, Runnable action) {
        boolean hover = mx >= x && mx < x + w && my >= y && my < y + h, moving = Glow.animations();
        long now = System.currentTimeMillis();
        double drift = moving ? (now % 4200) / 4200.0 : 0.15, glint = moving ? (now % 2800) / 2800.0 * 2.6 - 0.8 : -1;
        if (!Theme.current().flat()) Hd.glow(g, x, y, w, h, 4, 3, 0xFFC94A, (int) ((hover ? 0x50 : 0x2C) + Glow.pulse(2400) * 0x1C));
        Hd.roundRectAcross(g, x, y, w, h, 3, k -> {
            float wave = (float) (0.5 + 0.5 * Math.sin((k - drift) * Math.PI * 2));
            int c = Glow.mix(0xFFC48A1E, 0xFFF6CF63, wave);
            float shine = (float) Math.max(0, 1 - Math.abs(k - glint) / 0.22);
            c = Glow.mix(c, 0xFFFFF6D2, shine * shine * 0.9f);
            return hover ? Glow.mix(c, 0xFFFFFFFF, 0.18f) : c;
        });
        Hd.roundRect(g, x, y, w, h, 3, 0x38FFFFFF, 0x28402000); // lit from above
        Hd.roundBorder(g, x, y, w, h, 3, hover ? 0xFFFFF3C4 : 0xC0FFE9A0);
        int lh = font.lineHeight + 1, ty = y + (h - lines.size() * lh) / 2 + 1;
        for (String l : lines) { Theme.txt(g, font, l, x + (w - Theme.w(font, l)) / 2, ty, 0xFF3A2403, false); ty += lh; }
        buttons.add(new Btn(x, y, w, h, action));
    }

    private static List<String> cashTip() {
        if (CashOut.on()) return List.of("Selling everything, buying nothing", "Stop: buy again");
        double[] buys = CashOut.openBuys();
        return List.of("Stops buying: cancel your buy orders,", "list what you hold, sell until it's gone",
                (int) buys[0] + (buys[0] == 1 ? " buy order" : " buy orders") + " open, " + Text.coins(buys[1]));
    }

    static void button(GuiGraphicsExtractor g, Font font, int x, int y, int w, int h, String label, int color, int mx, int my, Runnable action) {
        boolean hover = mx >= x && mx < x + w && my >= y && my < y + h;
        Hd.roundRect(g, x, y, w, h, 3, (color & 0xFFFFFF) | (hover ? 0x48000000 : 0x24000000));
        Hd.roundBorder(g, x, y, w, h, 3, (color & 0xFFFFFF) | (hover ? 0xE0000000 : 0x80000000));
        Theme.txt(g, font, label, x + (w - Theme.w(font, label)) / 2, y + 2, hover ? WHITE : color, false);
        buttons.add(new Btn(x, y, w, h, action));
    }
    private static double lastSession = Double.NEGATIVE_INFINITY, deltaAmt, shownShare;
    private static long deltaAt, stepAt;
    private static String lastHeadline = "";

    private static void drawTooltip(GuiGraphicsExtractor g, Font font, List<String> lines, int mx, int my) {
        int lh = font.lineHeight + 1, w = 0;
        for (String l : lines) w = Math.max(w, Theme.w(font, l));
        w += 10;
        int h = lines.size() * lh + 8;
        int sw = Minecraft.getInstance().getWindow().getGuiScaledWidth(), sh = Minecraft.getInstance().getWindow().getGuiScaledHeight();
        int x = Math.min(mx + 10, sw - w - 2), y = Math.min(my + 6, sh - h - 2);
        g.nextStratum();
        panelBox(g, x, y, w, h);
        Glow.aura(g, x, y, w, h, ACCENT, 2, RADIUS);
        int ty = y + 4;
        for (int i = 0; i < lines.size(); i++) {
            Theme.txt(g, font, lines.get(i), x + 5, ty, i == 0 ? GREY : WHITE, false);
            ty += lh;
        }
    }

    private static Object lastScreen;
    private static long lastPanelAt;
    private static long openedAt;
    private static double shownSession;

    /** A short tag for the kind of step, and its colour (hex ARGB). */
    private static String[] tagFor(Guide.Step step) {
        String h = step.headline().toLowerCase();
        int c;
        String t;
        if (h.startsWith("claim")) { t = "CLAIM"; c = GOOD; }
        else if (h.startsWith("sells at a loss")) { t = "LOSS"; c = BAD; }
        else if (h.startsWith("cashed out")) { t = "DONE"; c = GOOD; }
        else if (h.startsWith("go back")) { t = "BACK"; c = ACCENT; }
        else if (h.startsWith("undercut") || h.startsWith("matched") || h.startsWith("cancel") || h.startsWith("wrong") || h.contains("stash")) { t = "FIX"; c = WARN; }
        else if (h.startsWith("exit")) { t = "EXIT"; c = ACCENT; }
        else if (h.startsWith("holding your click")) { t = "HELD"; c = GOOD; }
        else if (h.startsWith("order cooldown")) { t = "WAIT"; c = WARN; }
        else if (h.startsWith("order slots full") || h.startsWith("inventory full")) { t = "FULL"; c = WARN; }
        else if (h.startsWith("throw away")) { t = "JUNK"; c = WARN; }
        else if (h.startsWith("wrong order") || h.startsWith("wrong price")) { t = "OOPS"; c = WARN; }
        else if (h.contains("instantly")) { t = "SELL"; c = GOOD; }
        else if (h.startsWith("close") || h.startsWith("waiting") || h.startsWith("nothing")) { t = "WAIT"; c = GREY; }
        else if (h.startsWith("check")) { t = "CHECK"; c = ACCENT; }
        else if (h.startsWith("confirm")) { t = "CONFIRM"; c = GOOD; }
        else if (h.startsWith("sell") || h.contains("sell offer") || h.startsWith("flip order")) { t = "SELL"; c = ACCENT; }
        else if (h.startsWith("loading")) { t = "..."; c = DIM; }
        else if (String.join(" ", step.details()).toLowerCase().matches("(?s).*\\b(sell|offer at)\\b.*")) { t = "SELL"; c = ACCENT; }
        else { t = "BUY"; c = ACCENT; }
        return new String[]{t, Integer.toHexString(c)};
    }

    private static boolean tile(GuiGraphicsExtractor g, Font font, int x, int y, int w, int h, String label, String value, int color, int mx, int my) {
        boolean hover = mx >= x && mx < x + w && my >= y && my < y + h;
        Hd.roundRect(g, x, y, w, h, 3, INSET);
        if (hover) { Hd.roundRect(g, x, y, w, h, 3, 0x14FFFFFF); Hd.roundBorder(g, x, y, w, h, 3, (ACCENT & 0xFFFFFF) | 0x90000000); }
        Theme.txt(g, font, label, x + 4, y + 3, DIM, false);
        String shownV = Theme.fit(font, value, w - 8);
        if (label.equals("PENDING")) Theme.grad(g, font, shownV, x + 4, y + 3 + font.lineHeight + 2, value.contains("-") ? Theme.loss() : Theme.pending(), 7000, 1f, false, 0);
        else Theme.txt(g, font, shownV, x + 4, y + 3 + font.lineHeight + 2, color, true);
        return hover;
    }

    private static String footerText(Poller.Snapshot snap) {
        if (Poller.lastError() != null) return "Offline, retrying";
        String limit = Limit.shortNote();
        if (limit != null) return limit;
        int watched = Store.history.coveredMinutes();
        if (watched < 30) return "Learning the market " + watched + "/30 min";
        if (snap != null && System.currentTimeMillis() - snap.market().lastUpdated > 120_000) return "Data is stale";
        return null;
    }

    private record Line(FormattedCharSequence text, int color, String right, String id) {}

    private static List<Line> planRow(Font font, Flip f, int inner, boolean focused) { return planRow(font, f, inner, focused, false); }

    private static List<Line> planRow(Font font, Flip f, int inner, boolean focused, boolean why) {
        List<Line> out = new ArrayList<>();
        String rate = signed(f.profitPerHour()) + "/h";
        int ink = focused ? WHITE : GREY;
        List<FormattedCharSequence> name = wrap(font, f.name(), inner - Theme.w(font, rate) - 6);
        for (int i = 0; i < name.size(); i++) out.add(new Line(name.get(i), ink, i == 0 ? rate : null, f.id()));
        String sub = f.qty() + "x  " + Text.coins(f.buyPrice()) + " → " + Text.coins(f.sellPrice()) + "  fills "
                + Text.minutes(f.buyHours()) + " + " + Text.minutes(f.sellHours());
        for (FormattedCharSequence s : wrap(font, sub, inner)) out.add(new Line(s, DIM, null, f.id()));
        if (why && !f.why().isEmpty())
            for (FormattedCharSequence s : wrap(font, f.why().get(0), inner)) out.add(new Line(s, DIM, null, f.id()));
        if (!f.warnings().isEmpty())
            for (FormattedCharSequence s : wrap(font, "! " + String.join(", ", f.warnings()), inner)) out.add(new Line(s, WARN, null, f.id()));
        return out;
    }

    private static void stat(GuiGraphicsExtractor g, Font font, int x, int y, int w, String label, String value, String sub, double sign) {
        Theme.txt(g, font, label, x, y, DIM, false);
        int color = sign < 0 ? BAD : WHITE;
        String v = Theme.w(font, value) <= w ? value : Theme.fit(font, value, w);
        int vy = y + font.lineHeight + 1;
        Theme.txt(g, font, v, x, vy, color, true);
        if (sub != null && Theme.w(font, v) + 4 + Theme.w(font, sub) <= w) Theme.txt(g, font, sub, x + Theme.w(font, v) + 4, vy, DIM, false);
    }

    // ------------------------------------------------------------------ graph

    private static void graph(GuiGraphicsExtractor g, Font font, int x, int y, int w, int mx, int my) {
        List<Profit.Point> pts = Profit.points();
        Hd.roundRect(g, x, y, w, GRAPH_H, 3, INSET);
        if (pts.size() < 2) {
            String s = "Graph starts in a minute";
            Theme.txt(g, font, s, x + (w - Theme.w(font, s)) / 2, y + (GRAPH_H - font.lineHeight) / 2, DIM, false);
            legend(g, font, x, y + GRAPH_H + 2, w, null);
            return;
        }
        double lo = 0, hi = 0;
        for (Profit.Point p : pts) {
            lo = Math.min(lo, Math.min(p.banked(), p.withPending()));
            hi = Math.max(hi, Math.max(p.banked(), p.withPending()));
        }
        if (hi - lo < 1) hi = lo + 1;
        double t0 = pts.get(0).minutes(), t1 = Math.max(t0 + 0.01, pts.get(pts.size() - 1).minutes());
        // room for the pulsing end dots (up to 3 px) and their glow, so a new high or low never touches the frame
        int top = y + 5, bottom = y + GRAPH_H - 5;
        graphBottom = y + GRAPH_H - 1;
        final double flo = lo, fhi = hi;
        DoubleUnaryOperator py = v -> bottom - (v - flo) / (fhi - flo) * (bottom - top);

        double zero = py.applyAsDouble(0);
        Hd.physical(g, s -> { int zy = (int) Math.round(zero * s); for (int i = (x + 2) * s; i < (x + w - 2) * s; i += 4) g.fill(i, zy, i + 2, zy + 1, GRID); });

        int shown = Glow.animations() ? (int) (w * Math.min(1f, (System.currentTimeMillis() - openedAt) / 550f)) : w;
        // the lines and fill are drawn into an image only when the data or size changes, then shown with one draw
        int s = Hd.scale(), Wp = w * s, Hp = GRAPH_H * s;
        Profit.Point lastP = pts.get(pts.size() - 1);
        String key = Wp + "x" + Hp + ":" + pts.size() + ":" + t0 + ":" + lastP.minutes() + ":" + lastP.banked() + ":"
                + lastP.withPending() + ":" + lo + ":" + hi;
        if (graphImg == null || graphImg.w != Wp || graphImg.h != Hp) {
            if (graphImg != null) graphImg.release();
            graphImg = Tex.create(Wp, Hp);
            graphKey = null;
        }
        if (!key.equals(graphKey)) {
            renderGraph(graphImg, pts, t0, t1, py, y, s);
            graphKey = key;
        }
        final int shownP = Math.min(Wp, shown * s);
        final Tex.Img gi = graphImg;
        if (shownP > 0) Hd.physical(g, sc -> g.blit(net.minecraft.client.renderer.RenderPipelines.GUI_TEXTURED, gi.id,
                x * sc, y * sc, 0f, 0f, shownP, Hp, Wp, Hp, Hd.f(0xFFFFFFFF)));
        if (shown >= w) {
            Profit.Point last = pts.get(pts.size() - 1);
            double r = 1.5 + Glow.pulse(1500) * 1.5, ex = x + (w * s - 1 - END_INSET * s + 0.5) / s;
            double yb = py.applyAsDouble(last.banked()), yp = py.applyAsDouble(last.withPending());
            Hd.roundRect(g, ex - r, yp - r, r * 2, r * 2, r, (WITH_PENDING & 0xFFFFFF) | 0x50000000);
            Hd.roundRect(g, ex - 1.25, yp - 1.25, 2.5, 2.5, 1.25, WITH_PENDING);
            Hd.roundRect(g, ex - r, yb - r, r * 2, r * 2, r, (BANKED & 0xFFFFFF) | 0x50000000);
            Hd.roundRect(g, ex - 1.25, yb - 1.25, 2.5, 2.5, 1.25, BANKED);
        }

        Profit.Point hover = null;
        if (mx >= x && mx < x + w && my >= y && my < y + GRAPH_H) {
            double t = t0 + Math.min(1, (mx - x) / (double) (w - 1 - END_INSET)) * (t1 - t0);
            hover = pts.get(0);
            for (Profit.Point p : pts) if (Math.abs(p.minutes() - t) < Math.abs(hover.minutes() - t)) hover = p;
            int hx = x + (int) Math.round((hover.minutes() - t0) / (t1 - t0) * (w - 1 - END_INSET));
            final int fhx = hx;
            Hd.physical(g, sc -> g.fill(fhx * sc, y * sc, fhx * sc + 1, (y + GRAPH_H) * sc, 0x66FFFFFF));
            dot(g, hx, py.applyAsDouble(hover.withPending()), WITH_PENDING);
            dot(g, hx, py.applyAsDouble(hover.banked()), BANKED);
        }
        legend(g, font, x, y + GRAPH_H + 2, w, hover);
    }

    private static void dot(GuiGraphicsExtractor g, double x, double y, int color) {
        Hd.roundRect(g, x - 2.5, y - 2.5, 5, 5, 2.5, BG_BOTTOM); // ring so overlapping dots stay readable
        Hd.roundRect(g, x - 1.75, y - 1.75, 3.5, 3.5, 1.75, color);
    }

    private static int graphBottom;
    private static int bottomOf(DoubleUnaryOperator py) { return graphBottom; }

    private static final int END_INSET = 5; // GUI px kept free at the graph's right edge for the end dots (radius 3 + glow)
    private static Tex.Img graphImg;
    private static String graphKey;

    /**
     * Draws both lines and the fill under "with pending" into the image, at screen pixels: anti-aliased lines (each
     * pixel's coverage of the line), and a fill fading from the line down.
     */
    private static void renderGraph(Tex.Img img, List<Profit.Point> pts, double t0, double t1, DoubleUnaryOperator py, int y, int s) {
        com.mojang.blaze3d.platform.NativeImage im = img.pixels();
        int W = img.w, H = img.h;
        im.fillRect(0, 0, W, H, 0);
        double[] yp = new double[W], yb = new double[W];
        int j = 0;
        for (int col = 0; col < W; col++) {
            int drawW = Math.max(1, W - 1 - END_INSET * s);
            double t = t0 + Math.min(col, drawW) / (double) drawW * (t1 - t0);
            while (j < pts.size() - 2 && pts.get(j + 1).minutes() < t) j++;
            Profit.Point a = pts.get(j), b = pts.get(Math.min(j + 1, pts.size() - 1));
            double span = b.minutes() - a.minutes();
            double f = span <= 0 ? 0 : Math.max(0, Math.min(1, (t - a.minutes()) / span));
            yp[col] = (py.applyAsDouble(a.withPending() + f * (b.withPending() - a.withPending())) - y) * s;
            yb[col] = (py.applyAsDouble(a.banked() + f * (b.banked() - a.banked())) - y) * s;
        }
        int areaRgb = WITH_PENDING & 0xFFFFFF;
        for (int col = 0; col < W; col++) {
            int top = Math.max(0, (int) Math.ceil(yp[col]));
            double depth = Math.max(1, H - yp[col]);
            for (int r = top; r < H; r++) {
                double k = (r - yp[col]) / depth;
                int a = (int) (0x36 * (1 - k) + 0x08 * k);
                blend(im, col, r, (a << 24) | areaRgb);
            }
        }
        double thick = Math.max(2, s * 1.1);
        aaLine(im, yp, WITH_PENDING, thick);
        aaLine(im, yb, BANKED, thick);
        img.upload();
    }

    private static void aaLine(com.mojang.blaze3d.platform.NativeImage im, double[] ys, int color, double t) {
        int H = im.getHeight(), rgb = color & 0xFFFFFF;
        for (int col = 0; col < ys.length; col++) {
            double y0 = col == 0 ? ys[0] : ys[col - 1], y1 = ys[col];
            double lo = Math.min(y0, y1), hi = Math.max(y0, y1);
            int r0 = Math.max(0, (int) Math.floor(lo - t)), r1 = Math.min(H - 1, (int) Math.ceil(hi + t));
            for (int r = r0; r <= r1; r++) {
                double c = r + 0.5, d = c < lo ? lo - c : (c > hi ? c - hi : 0);
                double cov = Math.max(0, Math.min(1, t / 2 + 0.5 - d));
                if (cov > 0.01) blend(im, col, r, ((int) Math.round(cov * 255) << 24) | rgb);
            }
        }
    }

    /** Paints src (ARGB) over the pixel already there. */
    private static void blend(com.mojang.blaze3d.platform.NativeImage im, int x, int y, int src) {
        int dst = im.getPixel(x, y);
        float sa = (src >>> 24) / 255f, da = (dst >>> 24) / 255f;
        float oa = sa + da * (1 - sa);
        if (oa <= 0) return;
        int r = (int) ((((src >> 16) & 255) * sa + ((dst >> 16) & 255) * da * (1 - sa)) / oa);
        int gg = (int) ((((src >> 8) & 255) * sa + ((dst >> 8) & 255) * da * (1 - sa)) / oa);
        int b = (int) (((src & 255) * sa + (dst & 255) * da * (1 - sa)) / oa);
        im.setPixel(x, y, ((int) (oa * 255) << 24) | (r << 16) | (gg << 8) | b);
    }

    /** One series as a continuous 2px line: each column joins up with the previous one. */
    private static void line(GuiGraphicsExtractor g, List<Profit.Point> pts, int x, int shown, int w, double t0, double t1,
                             DoubleUnaryOperator py, boolean pendingSeries) {
        int color = pendingSeries ? WITH_PENDING : BANKED;
        Hd.physical(g, s -> {
            int X = x * s, Wp = w * s, shownP = Math.min(Wp, shown * s), bottom = bottomOf(py) * s;
            int thick = Math.max(2, Math.round(s * 1.1f));
            int prevY = Integer.MIN_VALUE, j = 0;
            for (int col = 0; col < shownP; col++) {
                double t = t0 + col / (double) Math.max(1, Wp - 1) * (t1 - t0);
                while (j < pts.size() - 2 && pts.get(j + 1).minutes() < t) j++;
                Profit.Point a = pts.get(j), b = pts.get(Math.min(j + 1, pts.size() - 1));
                double span = b.minutes() - a.minutes();
                double f = span <= 0 ? 0 : Math.max(0, Math.min(1, (t - a.minutes()) / span));
                double v = pendingSeries ? a.withPending() + f * (b.withPending() - a.withPending())
                        : a.banked() + f * (b.banked() - a.banked());
                int yy = (int) Math.round(py.applyAsDouble(v) * s);
                if (pendingSeries) {
                    // area: fades from the line down to the bottom
                    int mid = yy + (bottom - yy) / 2;
                    g.fill(X + col, yy, X + col + 1, mid, (WITH_PENDING & 0xFFFFFF) | 0x30000000);
                    g.fill(X + col, mid, X + col + 1, bottom, (WITH_PENDING & 0xFFFFFF) | 0x16000000);
                }
                int y1 = prevY == Integer.MIN_VALUE ? yy : Math.min(prevY, yy);
                int y2 = prevY == Integer.MIN_VALUE ? yy : Math.max(prevY, yy);
                g.fill(X + col, y1 - thick / 2, X + col + 1, y2 + (thick + 1) / 2, color);
                prevY = yy;
            }
        });
    }

    /** Names the two lines (so colour is never the only cue), or shows the hovered moment's values. */
    private static void legend(GuiGraphicsExtractor g, Font font, int x, int y, int w, Profit.Point hover) {
        String a = hover == null ? "banked" : signed(hover.banked());
        String b = hover == null ? "with pending" : signed(hover.withPending());
        g.fill(x, y + 3, x + 6, y + 5, BANKED);
        Theme.txt(g, font, a, x + 9, y, GREY, false);
        int bx = x + 9 + Theme.w(font, a) + 10;
        g.fill(bx, y + 3, bx + 6, y + 5, WITH_PENDING);
        Theme.txt(g, font, b, bx + 9, y, GREY, false);
        if (hover != null) {
            double ago = Tracker.sessionHours() * 60 - hover.minutes();
            String when = ago < 1 ? "now" : Text.minutes(ago / 60) + " ago";
            if (bx + 9 + Theme.w(font, b) + 8 + Theme.w(font, when) <= x + w) Theme.txt(g, font, when, x + w - Theme.w(font, when), y, DIM, false);
        }
    }

    // ------------------------------------------------------------------ the session prompt (no menu open)

    /**
     * While a flipping session is on and no menu is open: a small box at the top of the screen with the session's
     * numbers and the one next thing to do.
     */
    public static void sessionPrompt(GuiGraphicsExtractor g, int sw, String keyHint) { sessionPrompt(g, sw, -1, keyHint); }

    /** Last drawn box of the prompt (x, y, w, h), for the HUD mover. */
    public static int[] promptBox = {0, 0, 0, 0};

    public static void sessionPrompt(GuiGraphicsExtractor g, int sw, int sh, String keyHint) {
        applyTheme();
        String detail = Store.prefs.detail == null ? "informative" : Store.prefs.detail;
        boolean superMin = detail.equals("super"), minimal = detail.equals("minimal"), elaborate = detail.equals("elaborate");
        if (sh < 0) sh = Minecraft.getInstance().getWindow().getGuiScaledHeight();
        Guide.Step step = Guide.last();
        if (step == null) return;
        Font font = Minecraft.getInstance().font;
        int lh = font.lineHeight + 1;
        double session = Tracker.sessionProfit(), pend = Profit.pending();
        String stats = signed(session) + "   " + Text.minutes(Tracker.sessionHours()) + "   pending " + signed(pend);
        String hint = step.chatPrefill() == null || superMin ? null : keyHint + "  " + step.chatPrefill();
        int maxW = Math.min(sw - 8, 280);
        int w = Math.max(Theme.w(font, "FLIPPING") + 10 + Theme.w(font, stats), Theme.w(font, step.headline())) + PAD * 2 + 6;
        if (hint != null) w = Math.max(w, Theme.w(font, hint) + PAD * 2 + 6);
        w = Math.min(maxW, w);
        net.minecraft.world.item.ItemStack icon = Icons.get(Guide.stepItem());
        int iconW = icon != null ? 22 : 0;
        if (icon != null) w = Math.min(maxW, w + iconW);
        List<FormattedCharSequence> head = wrap(font, step.headline(), w - PAD * 2 - 6 - iconW);
        List<FormattedCharSequence> det = new ArrayList<>();
        if (!superMin && !minimal) {
            int shown = elaborate ? step.details().size() : Math.min(1, step.details().size());
            for (int i = 0; i < shown; i++) if (!step.details().get(i).isEmpty()) det.addAll(wrap(font, step.details().get(i), w - PAD * 2 - 6 - iconW));
        }
        List<FormattedCharSequence> hintLines = hint == null ? List.of() : wrap(font, hint, w - PAD * 2 - 6 - iconW);
        boolean header = !superMin;
        int h = PAD * 2 + (header ? lh + 3 : 0) + Math.max(icon != null ? 20 : 0, (head.size() + det.size() + hintLines.size()) * lh);
        // where you put it with the HUD mover (centre x, top y as fractions of the screen)
        int x = (int) Math.round(Store.prefs.promptX * sw - w / 2.0), y = (int) Math.round(Store.prefs.promptY * sh);
        x = Math.max(2, Math.min(sw - w - 2, x));
        y = Math.max(2, Math.min(sh - h - 2, y));
        promptBox = new int[]{x, y, w, h};
        if (Flair.gentleman()) {
            double gx = x - Flair.GW - 5 >= 2 ? x - Flair.GW - 5 : x + w + 5;
            double gy = Math.max(2, y + h - Flair.GH);
            if (gx + Flair.GW <= sw - 2) {
                Flair.gentleman(g, "prompt", gx, gy, step.headline());
                Flair.tail(g, gx < x ? x : x + w, y + h / 2.0, gx > x, BG_BOTTOM, EDGE);
            }
        }
        panelBox(g, x, y, w, h);
        Glow.aura(g, x, y, w, h, ACCENT, 3, RADIUS);
        int tone = switch (step.tone()) { case GOOD -> GOOD; case WARN -> WARN; default -> ACCENT; };
        int barTop = header ? lh + PAD + 1 : PAD;
        Hd.roundRect(g, x + 2, y + barTop, 2, h - barTop - 5, 1, tone);
        int ty = y + PAD;
        if (header) {
        Theme.grad(g, font, "FLIPPING", x + PAD, ty, Theme.titleStops(), 5200, 1f, true, 0);
        // right side: realised profit, time, pending, each in its own colour
        String sv = signed(session), mid = "   " + Text.minutes(Tracker.sessionHours()) + "   pending ", pv = signed(pend);
        boolean roomy = Theme.w(font, sv + mid + pv) + Theme.w(font, "FLIPPING") + 10 <= w - PAD * 2;
        int rx = x + w - PAD;
        if (roomy) {
            rx -= Theme.w(font, pv);
            Theme.grad(g, font, pv, rx, ty, pend < 0 ? Theme.loss() : Theme.pending(), 7000, 1f, false, 0);
            rx -= Theme.w(font, mid);
            Theme.txt(g, font, mid, rx, ty, DIM, false);
        }
        rx -= Theme.w(font, sv);
        Theme.grad(g, font, sv, rx, ty, session < 0 ? Theme.loss() : Theme.realised(), 3600, 1f, true, 0);
        ty += lh + 3;
        }
        if (icon != null) itemBadge(g, icon, x + PAD + 4, ty + 1, tone, step.headline().toLowerCase());
        int tx2 = x + PAD + 4 + iconW;
        for (FormattedCharSequence s : head) { Theme.txt(g, font, s, tx2, ty, WHITE, true); ty += lh; }
        for (FormattedCharSequence s : det) { Theme.txt(g, font, s, tx2, ty, GREY, false); ty += lh; }
        for (FormattedCharSequence s : hintLines) { Theme.txt(g, font, s, tx2, ty, DIM, false); ty += lh; }
    }

    /**
     * The item's picture with a little motion: when buying, small dots fall into it; when selling or claiming, coins
     * drift up out of it; otherwise it just floats.
     */
    private static void itemBadge(GuiGraphicsExtractor g, net.minecraft.world.item.ItemStack icon, int x, int y, int tone, String what) {
        long now = System.currentTimeMillis();
        boolean anim = Glow.animations();
        float bob = anim ? (float) Math.sin(now / 450.0) * 0.8f : 0;
        Hd.roundRect(g, x - 1, y - 1, 18, 18, 4, INSET);
        Hd.haze(g, x + 2, y + 4 + bob, 12, 8, 4, tone, (int) (0x28 + Glow.pulse(2000) * 0x18));
        g.item(icon, x, (int) (y + bob));
        if (!anim) return;
        boolean selling = what.startsWith("sell") || what.startsWith("claim") || what.contains("instantly");
        boolean buying = what.startsWith("buy") || what.startsWith("click create buy") || what.startsWith("custom");
        for (int i = 0; i < 3; i++) {
            float t = ((now + i * 400) % 1200) / 1200f;
            int a = (int) (200 * Math.sin(Math.PI * t));
            if (selling) Hd.roundRect(g, x + 4 + i * 4, y + 12 - t * 16, 2.5, 2.5, 1.25, (a << 24) | 0xFFD24A);
            else if (buying) Hd.roundRect(g, x + 4 + i * 4, y - 6 + t * 14, 2, 2, 1, (a << 24) | (tone & 0xFFFFFF));
        }
    }

    // ------------------------------------------------------------------ inventory button

    /** The "Bazaar Edge" button above your inventory; returns its box so clicks can be checked. */
    public static int[] inventoryButton(GuiGraphicsExtractor g, AbstractContainerScreen<?> screen, int mx, int my) {
        ContainerScreenAccessor acc = (ContainerScreenAccessor) screen;
        return card(g, screen, acc.bazaaredge$leftPos(), acc.bazaaredge$topPos(), acc.bazaaredge$imageWidth(), mx, my);
    }

    /** The card beside an inventory at this spot; {@code screen} is the one it's drawn on. */
    static int[] card(GuiGraphicsExtractor g, net.minecraft.client.gui.screens.Screen screen, int left, int top, int imageW, int mx, int my) {
        applyTheme();
        Font font = Minecraft.getInstance().font;
        int lh = font.lineHeight + 1;
        int spaceRight = screen.width - (left + imageW) - 8, spaceLeft = left - 8;
        boolean movedX = Store.prefs.cardX >= 0;
        boolean onRight = movedX ? (Store.prefs.cardX >= 0.5 ? spaceRight >= 70 : spaceLeft < 70) : spaceRight >= 70;
        int w = Math.min(120, movedX ? (onRight ? spaceRight : spaceLeft) : Math.max(spaceRight, spaceLeft));
        cardRect = new int[]{0, 0, 0, 0};
        if (w < 70) return cardRect;
        int x = onRight ? left + imageW + 4 : left - 4 - w;
        if (movedX) {
            int lo = onRight ? left + imageW + 4 : 4, hi = onRight ? screen.width - 4 - w : left - 4 - w;
            x = Math.max(lo, Math.min(Math.max(lo, hi), (int) Math.round(Store.prefs.cardX * (screen.width - w))));
        }

        // what the card says: a few numbers and, during a session, the next step
        List<String[]> rowsTxt = new ArrayList<>();
        if (Session.active()) {
            rowsTxt.add(new String[]{"PROFIT", signed(Tracker.sessionProfit())});
            rowsTxt.add(new String[]{"PENDING", signed(Profit.pending())});
            double avg = Tracker.avgPlaceSeconds();
            rowsTxt.add(new String[]{"FLIPS", Tracker.sessionFlips() + (Double.isNaN(avg) ? "" : String.format("  %.1fs", avg))});
        } else {
            rowsTxt.add(new String[]{"ALL TIME", signed(Tracker.allTimeProfit())});
            Poller.Snapshot snap = Poller.snapshot();
            rowsTxt.add(new String[]{"PLAN", snap == null ? "..." : signed(snap.plan().profitPerHour()) + "/h"});
        }
        List<FormattedCharSequence> next = new ArrayList<>();
        Guide.Step step = Guide.last();
        if (Session.active() && step != null) next = wrap(font, step.headline(), w - 12);
        String footer = Session.active() ? "Click: dashboard" : "/flip to start";
        int h = PAD + lh + 3 + rowsTxt.size() * lh + (next.isEmpty() ? 0 : 3 + next.size() * lh) + 3 + lh + PAD - 2;
        int y = Store.prefs.cardY < 0 ? top : 4 + (int) Math.round(Store.prefs.cardY * Math.max(0, screen.height - 8 - h));
        y = Math.max(4, Math.min(y, screen.height - 4 - h));
        cardRect = new int[]{x, y, w, h};
        boolean hover = mx >= x && mx < x + w && my >= y && my < y + h;

        g.nextStratum();
        panelBox(g, x, y, w, h);
        Hd.roundRect(g, x + 2, y + 3, 2, h - 6, 1, SlotStyle.color() | 0xFF000000);
        if (hover) Hd.roundRect(g, x, y, w, h, 4, 0x16FFFFFF);
        int ty = y + PAD;
        Theme.grad(g, font, "BAZAAR EDGE", x + 8, ty, Theme.titleStops(), 5200, 1f, true, 0);
        // a Stats button on the card: biggest earners, losses, where the money went
        begin(screen);
        int sw = Theme.w(font, "Stats") + 8;
        button(g, font, x + w - PAD - sw, ty - 2, sw, lh + 2, "Stats", ACCENT, mx, my,
                () -> Minecraft.getInstance().gui.setScreen(new StatsScreen(screen)));
        ty += lh + 3;
        for (String[] r : rowsTxt) {
            Theme.txt(g, font, r[0], x + 8, ty, DIM, false);
            int vw = Theme.w(font, r[1]);
            boolean neg = r[1].startsWith("-");
            if (r[0].equals("PENDING")) Theme.grad(g, font, r[1], x + w - PAD - vw, ty, neg ? Theme.loss() : Theme.pending(), 7000, 1f, false, 0);
            else if (r[0].equals("PROFIT") || r[0].equals("ALL TIME")) Theme.grad(g, font, r[1], x + w - PAD - vw, ty, neg ? Theme.loss() : Theme.realised(), 3600, 1f, true, 0);
            else Theme.txt(g, font, r[1], x + w - PAD - vw, ty, neg ? BAD : WHITE, true);
            ty += lh;
        }
        if (!next.isEmpty()) {
            ty += 3;
            for (FormattedCharSequence s : next) { Theme.txt(g, font, s, x + 8, ty, GREY, false); ty += lh; }
        }
        ty += 3;
        Theme.txt(g, font, footer, x + 8, ty, hover ? WHITE : DIM, false);
        return new int[]{x, y, w, h};
    }

    // ------------------------------------------------------------------ small windows

    private static void compact(GuiGraphicsExtractor g, Font font, int screenW, int menuTop, Guide.Step step) {
        int w = Math.min(screenW - 8, 360);
        List<FormattedCharSequence> lines = wrap(font, step.headline(), w - PAD * 2);
        List<FormattedCharSequence> sub = step.details().isEmpty() ? List.of() : wrap(font, step.details().get(0), w - PAD * 2);
        int lh = font.lineHeight + 1;
        int h = (lines.size() + sub.size()) * lh + PAD * 2;
        int x = (screenW - w) / 2, y = Math.max(2, menuTop - h - 2);
        panelBox(g, x, y, w, h);
        int ty = y + PAD;
        for (FormattedCharSequence s : lines) { Theme.txt(g, font, s, x + PAD, ty, WHITE, false); ty += lh; }
        for (FormattedCharSequence s : sub) { Theme.txt(g, font, s, x + PAD, ty, GREY, false); ty += lh; }
    }

    // ------------------------------------------------------------------ signs

    public static void drawSign(AbstractSignEditScreen screen, GuiGraphicsExtractor g) {
        applyTheme();
        String want = SignHelper.value();
        if (want == null) return;
        Font font = Minecraft.getInstance().font;
        String[] msgs = ((SignEditScreenAccessor) screen).bazaaredge$messages();
        String typed = msgs == null || msgs.length == 0 ? "" : msgs[0].trim();

        String status;
        int color;
        if (typed.isEmpty()) {
            status = SignHelper.copied() ? "Copied. Ctrl+V, then Done" : Store.prefs.copyToClipboard ? "Copying..." : "Type it on the first line";
            color = SignHelper.copied() ? GOOD : GREY;
        }
        else if (typed.equals(want)) { status = "Matches. Press Done"; color = GOOD; }
        else if (want.startsWith(typed)) { status = "Keep going: " + want.substring(typed.length()); color = GREY; }
        else { status = "Wrong. Should be " + want + ". Clear and paste again"; color = BAD; }

        signBox(g, font, screen.width, screen.height, want, SignHelper.label() == null ? "value" : SignHelper.label(), status, color);
    }

    /** The sign helper's box; the HUD mover draws a sample of it. */
    static void signBox(GuiGraphicsExtractor g, Font font, int sw, int sh, String want, String what, String status, int color) {
        g.nextStratum();
        String label = what.toUpperCase();
        int big = Theme.w(font, want) * 2;
        int w = Math.min(sw - 8, Math.max(Math.max(Theme.w(font, label), Theme.w(font, status)), big) + PAD * 2 + 12);
        int h = PAD * 2 + font.lineHeight * 4 + 6;
        int x = (sw - w) / 2, y = 6;
        if (Store.prefs.signX >= 0) x = (int) Math.round(Store.prefs.signX * sw - w / 2.0);
        if (Store.prefs.signY >= 0) y = (int) Math.round(Store.prefs.signY * (sh - h));
        x = Math.max(4, Math.min(sw - 4 - w, x));
        y = Math.max(4, Math.min(sh - 4 - h, y));
        signRect = new int[]{x, y, w, h};
        int mid = x + w / 2;
        panelBox(g, x, y, w, h);
        if (color == GOOD) g.fill(x + 1, y + h - 2, x + w - 1, y + h - 1, GOOD);
        Theme.ctxt(g, font, label, mid, y + PAD, DIM);
        Theme.fancy(g, font, want, mid - big / 2f, y + PAD + font.lineHeight + 2, WHITE, ACCENT, 2f);
        Theme.ctxt(g, font, status, mid, y + PAD + font.lineHeight * 3 + 4, color);
    }

    // ------------------------------------------------------------------ helpers

    /** Shaded box with softened corners: vertical gradient, faint top shine, thin edge with the corner pixels left out. */
    static void panelBox(GuiGraphicsExtractor g, int x, int y, int w, int h) {
        Fx.avoid(x, y, w, h);
        Hd.roundRect(g, x, y, w, h, RADIUS, BG_TOP, BG_BOTTOM);
        if (Theme.current().id().equals("glass")) glassSheen(g, x, y, w, h);
        Hd.roundBorder(g, x, y, w, h, RADIUS, EDGE);
        Hd.hairline(g, x + 3, x + w - 3, y + 1, SHINE);
    }

    /**
     * Glass: a frosted sheen over the top half, a thin bright inner rim, and a soft band of reflected light drifting
     * slowly across (clipped to the panel).
     */
    private static void glassSheen(GuiGraphicsExtractor g, double xd, double yd, double wd, double hd) {
        int x = (int) Math.round(xd), y = (int) Math.round(yd), w = (int) Math.round(wd), h = (int) Math.round(hd);
        Hd.roundRect(g, x, y, w, h, RADIUS, 0x26FFFFFF, 0x0CFFFFFF);                       // frost over the whole pane
        Hd.roundRect(g, x + 1, y + 1, w - 2, h * 0.45, Math.max(1, RADIUS - 1), 0x28FFFFFF, 0x00FFFFFF); // brighter top
        Hd.roundBorder(g, x + 1, y + 1, w - 2, h - 2, Math.max(1, RADIUS - 1), 0x50FFFFFF);
        if (!Glow.animations()) return;
        long now = System.currentTimeMillis();
        double band = 26, travel = w + band * 2 + h * 0.4;
        double bx = x - band + ((now % 9000) / 9000.0) * travel;
        g.enableScissor(x + 2, y + 2, x + w - 2, y + h - 2);
        // a slanted band: each strip a little further along than the one above it
        for (int i = 0; i < h; i += 2) {
            double sx = bx - i * 0.4;
            Hd.roundRect(g, sx, y + i, band, 2, 0, 0x0CFFFFFF);
            Hd.roundRect(g, sx + band * 0.3, y + i, band * 0.4, 2, 0, 0x0CFFFFFF);
        }
        g.disableScissor();
    }

    private static List<FormattedCharSequence> wrap(Font font, String s, int width) {
        return font.split(Theme.c(s), Math.max(20, width));
    }

    static String signed(double v) {
        return (v >= 0 ? "+" : "") + Text.coins(v);
    }
}
