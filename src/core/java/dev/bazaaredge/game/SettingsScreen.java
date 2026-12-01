package dev.bazaaredge.game;

import dev.bazaaredge.Poller;
import dev.bazaaredge.Store;
import dev.bazaaredge.engine.Text;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * /bzedge settings, in tabs. A live preview on the right shows the highlight style and colour moving with your motion
 * setting, an instruction appearing with your transition, and a strip of your theme.
 */
public final class SettingsScreen extends Screen {
    private static final int[] SWATCHES = {
            0x3C8CFF, 0x3CE0FF, 0x4CE06A, 0xFFD84A, 0xFF9A3C, 0xFF6AC8, 0xA070FF, 0xF0F0F0,
            0xFF4D6A, 0x2EE6A6, 0x20B2AA, 0xE8B04A, 0xC86BFF, 0x6B8CFF, 0xFFB3C7, 0xB6FF6A};
    private static final double[] RAINBOW = {1e6, 5e6, 10e6, 50e6};
    private static final double[] SIZES = {0.75, 1.0, 1.35};
    private static final String[] SIZE_NAMES = {"Small", "Normal", "Big"};
    private static final String[] TABS = {"Look", "Highlight", "Motion", "HUD", "Strategy", "Orders", "Flair"};
    private static final String[] MOTIONS = {"glide", "swift", "float", "bounce", "elastic", "snap"};
    private static final String[] TRANSITIONS = {"slide", "fade", "type", "pop", "none"};
    private static final String[] DETAILS = {"super", "minimal", "informative", "elaborate"};
    private static final String[] DETAIL_NAMES = {"Super minimal", "Minimal", "Informative", "Elaborate"};
    private static final int W = 280, ROW = 24;
    private static int tab = 0;

    private record Swatch(Button button, int rgb) {}
    private final List<Swatch> swatches = new ArrayList<>();
    private int colX, top, contentY;

    public SettingsScreen() { super(Component.literal("Bazaar Edge settings")); }

    @Override
    protected void init() {
        swatches.clear();
        colX = Math.max(8, (width - W - 130) / 2);
        top = Math.max(6, (height - 260) / 2);
        // tabs
        int[] tws = new int[TABS.length];
        int sum = 0;
        for (int i = 0; i < TABS.length; i++) { tws[i] = font.width(TABS[i]) + 8; sum += tws[i] + 2; }
        int extra = Math.max(0, (W + 2 - sum) / TABS.length); // spread any room left over
        int tx = colX;
        for (int i = 0; i < TABS.length; i++) {
            final int t = i;
            int tw = tws[i] + extra;
            Button b = Button.builder(Component.literal(TABS[i]), btn -> { tab = t; rebuildWidgets(); })
                    .bounds(tx, top + 14, tw, 20).build();
            tx += tw + 2;
            b.active = i != tab;
            addRenderableWidget(b);
        }
        int y = top + 44;
        contentY = y;
        Store.Prefs p = Store.prefs;
        dev.bazaaredge.engine.Settings es = Store.settings;
        switch (TABS[tab]) {
            case "Look" -> {
                addRenderableWidget(cycle(colX, y, 136, () -> "Theme: " + Theme.current().name(), () -> {
                    int i = 0;
                    while (i < Theme.ALL.length && !Theme.ALL[i].id().equals(p.theme)) i++;
                    p.theme = Theme.ALL[(i + 1) % Theme.ALL.length].id();
                }));
                addRenderableWidget(cycle(colX + 144, y, 136, () -> "Font: " + fontName(p.font), () -> p.font = next(Theme.FONTS, p.font)));
                y += ROW;
                addRenderableWidget(cycle(colX, y, 280, () -> "Detail: " + detailName(p.detail), () -> p.detail = next(DETAILS, p.detail)));
                y += ROW;
                addRenderableWidget(cycle(colX, y, 136, () -> "Effects: " + cap(Theme.effects()),
                        () -> p.textEffects = next(new String[]{"off", "subtle", "full"}, Theme.effects())));
                addRenderableWidget(toggle(colX + 144, y, 136, "Animations", () -> p.animations, v -> p.animations = v));
                y += ROW;
                addRenderableWidget(cycle(colX, y, 136, () -> "Layout: " + cap(p.layout),
                        () -> p.layout = next(new String[]{"stacked", "cards", "divided"}, p.layout)));
                addRenderableWidget(cycle(colX + 144, y, 136, () -> "Width: " + cap(p.panelWidth),
                        () -> p.panelWidth = next(new String[]{"narrow", "normal", "wide"}, p.panelWidth)));
                y += ROW;
                addRenderableWidget(cycle(colX, y, 136, () -> "Position: " + cap(p.panelAlign),
                        () -> p.panelAlign = next(new String[]{"top", "middle", "bottom"}, p.panelAlign)));
                addRenderableWidget(cycle(colX + 144, y, 136, () -> "Shadow: " + cap(p.panelShadow),
                        () -> p.panelShadow = next(new String[]{"off", "soft", "deep"}, p.panelShadow)));
            }
            case "Highlight" -> {
                for (int i = 0; i < SWATCHES.length; i++) {
                    int rgb = SWATCHES[i];
                    Button b = Button.builder(Component.empty(), btn -> { p.highlight = (p.highlight & 0xFF000000) | rgb; p.highlightRainbow = false; })
                            .bounds(colX + (i % 8) * 24, y + (i / 8) * 24, 20, 20).build();
                    addRenderableWidget(b);
                    swatches.add(new Swatch(b, rgb));
                }
                addRenderableWidget(cycle(colX + 200, y, 80, () -> "Fill " + Math.round((p.highlight >>> 24) / 2.55) + "%", () -> {
                    int a = p.highlight >>> 24;
                    a = a >= 0xE0 ? 0x40 : a + 0x20;
                    p.highlight = (a << 24) | (p.highlight & 0xFFFFFF);
                }));
                addRenderableWidget(toggle(colX + 200, y + 24, 80, "Rainbow", () -> p.highlightRainbow, v -> p.highlightRainbow = v));
                y += ROW * 2;
                addRenderableWidget(cycle(colX, y, 136, () -> "Style: " + SlotStyle.name(SlotStyle.current()),
                        () -> p.highlightStyle = next(SlotStyle.IDS, SlotStyle.current())));
                addRenderableWidget(toggle(colX + 144, y, 136, "Theme colour", () -> p.highlightFromTheme, v -> p.highlightFromTheme = v));
                y += ROW;
                addRenderableWidget(toggle(colX, y, 136, "Pulse", () -> p.pulse, v -> p.pulse = v));
                addRenderableWidget(toggle(colX + 144, y, 136, "Callout by slot", () -> p.callout, v -> p.callout = v));
            }
            case "Motion" -> {
                addRenderableWidget(cycle(colX, y, 136, () -> "Motion: " + cap(p.motion), () -> p.motion = next(MOTIONS, p.motion)));
                addRenderableWidget(cycle(colX + 144, y, 136, () -> "Transition: " + cap(p.transition), () -> p.transition = next(TRANSITIONS, p.transition)));
                y += ROW;
                addRenderableWidget(toggle(colX, y, 280, "Animations", () -> p.animations, v -> p.animations = v));
                y += ROW;
                addRenderableWidget(cycle(colX, y, 136, () -> "Panel opens: " + cap(p.entrance),
                        () -> p.entrance = next(new String[]{"slide", "fade", "rise", "zoom", "cascade", "unroll", "none"}, p.entrance)));
                addRenderableWidget(toggle(colX + 144, y, 136, "Blur behind", () -> p.blurMenus, v -> p.blurMenus = v));
            }
            case "HUD" -> {
                addRenderableWidget(toggle(colX, y, 136, "Panel", () -> p.panel, v -> p.panel = v));
                addRenderableWidget(cycle(colX + 144, y, 136, () -> "Dock: " + cap(p.dock), () -> p.dock = next(new String[]{"auto", "left", "right"}, p.dock)));
                y += ROW;
                addRenderableWidget(Button.builder(Component.literal("Move HUD..."), b -> minecraft.gui.setScreen(new HudMoverScreen(this)))
                        .bounds(colX, y, 280, 20).build());
                y += ROW;
                addRenderableWidget(toggle(colX, y, 88, "Popups", () -> p.popups, v -> p.popups = v));
                addRenderableWidget(toggle(colX + 96, y, 88, "Sounds", () -> p.sounds, v -> p.sounds = v));
                addRenderableWidget(cycle(colX + 192, y, 88, () -> "Size: " + SIZE_NAMES[sizeIndex()], () -> p.popupScale = SIZES[(sizeIndex() + 1) % SIZES.length]));
                y += ROW;
                addRenderableWidget(cycle(colX, y, 184, () -> "Rainbow from +" + Text.coins(p.rainbowFrom), () -> {
                    int i = 0;
                    while (i < RAINBOW.length && RAINBOW[i] <= p.rainbowFrom) i++;
                    p.rainbowFrom = RAINBOW[i % RAINBOW.length];
                }));
                addRenderableWidget(Button.builder(Component.literal("Test popup"), b -> {
                    double[] samples = {42_000, 380_000, 2_400_000, Math.max(p.rainbowFrom, 12_000_000)};
                    Fx.profit("Test Item", 64, samples[(int) (System.currentTimeMillis() / 1000 % samples.length)], false);
                }).bounds(colX + 192, y, 88, 20).build());
            }
            case "Strategy" -> {
                addRenderableWidget(cycle(colX, y, 136, () -> "Mode: " + cap(es.riskMode), () -> {
                    es.riskMode = next(new String[]{"safe", "balanced", "aggressive"}, es.riskMode);
                    Poller.replan();
                }));
                addRenderableWidget(toggle(colX + 144, y, 136, "Risky offers", () -> es.riskyOffers, v -> { es.riskyOffers = v; Poller.replan(); }));
                y += ROW;
                addRenderableWidget(cycle(colX, y, 280, () -> "Smallest order: " + Text.coins(es.minOrderCoins) + " (smaller wastes a slot)", () -> {
                    double[] steps = {0, 10_000, 50_000, 100_000, 250_000, 1_000_000};
                    int i = 0;
                    while (i < steps.length && steps[i] <= es.minOrderCoins) i++;
                    es.minOrderCoins = steps[i % steps.length];
                    Poller.replan();
                }));
                y += ROW;
                addRenderableWidget(toggle(colX, y, 136, "NPC flips", () -> es.npcFlips, v -> { es.npcFlips = v; Poller.replan(); }));
                addRenderableWidget(toggle(colX + 144, y, 136, "Limit saver", () -> p.limitSaver, v -> { p.limitSaver = v; Poller.replan(); }));
                y += ROW;
                addRenderableWidget(toggle(colX, y, 136, "Ask before losses", () -> p.lossGuard, v -> { p.lossGuard = v; Poller.replan(); }));
                addRenderableWidget(toggle(colX + 144, y, 136, "Skip falling", () -> es.skipFalling, v -> { es.skipFalling = v; Poller.replan(); }));
                y += ROW;
                addRenderableWidget(cycle(colX, y, 280, () -> "Most in one item: " + (es.itemCapPercent <= 0 ? "No cap" : Math.round(es.itemCapPercent) + "% of your coins"), () -> {
                    double[] steps = {0, 30, 20, 15, 10, 5};
                    int i = 0;
                    while (i < steps.length - 1 && steps[i] != es.itemCapPercent) i++;
                    es.itemCapPercent = steps[(i + 1) % steps.length];
                    Poller.replan();
                }));
                y += ROW;
                addRenderableWidget(Button.builder(Component.literal("-"), b -> slots(-1)).bounds(colX, y, 20, 20).build());
                slotButton = Button.builder(Component.literal(slotText()), b -> {}).bounds(colX + 22, y, 236, 20).build();
                slotButton.active = false;
                addRenderableWidget(slotButton);
                addRenderableWidget(Button.builder(Component.literal("+"), b -> slots(1)).bounds(colX + 260, y, 20, 20).build());
            }
            case "Orders" -> {
                addRenderableWidget(toggle(colX, y, 280, "Copy sign values to clipboard", () -> p.copyToClipboard, v -> p.copyToClipboard = v));
                y += ROW;
                addRenderableWidget(toggle(colX, y, 280, "Manage co-op orders", () -> p.manageCoop, v -> p.manageCoop = v));
                y += ROW;
                addRenderableWidget(toggle(colX, y, 280, "Fix small undercuts while waiting", () -> p.idleFixes, v -> p.idleFixes = v));
                y += ROW;
                addRenderableWidget(cycle(colX, y, 280, () -> "Orders open with: /" + p.ordersCommand,
                        () -> p.ordersCommand = "bz".equals(p.ordersCommand) ? "managebazaarorders" : "bz"));
                y += ROW;
                boolean live = Flippers.available();
                addRenderableWidget(toggle(colX, y, live ? 136 : 280, "Live updates", () -> p.liveUpdates, v -> { p.liveUpdates = v; Store.saveSettings(); }));
                if (live) {
                    addRenderableWidget(toggle(colX + 144, y, 136, "Flippers line", () -> p.flippersPanel, v -> p.flippersPanel = v));
                    y += ROW;
                    addRenderableWidget(cycle(colX, y, 280, () -> "Live flippers: " + flippersName(),
                            // Off comes first, so nobody passes through their name on the way to it
                            () -> Flippers.choose(next(new String[]{"off", "anonymous", "name"}, Flippers.mode()))));
                    y += ROW;
                    addRenderableWidget(cycle(colX, y, 280, () -> "Discord leaderboard: " + (!p.leaderboard ? "Off" : Flippers.onLeaderboard() ? "On" : "On (needs My name)"),
                            () -> Flippers.setLeaderboard(!p.leaderboard)));
                }
            }
            case "Flair" -> {
                addRenderableWidget(cycle(colX, y, 280, () -> "Money rain: " + rainName(p.moneyRain),
                        () -> p.moneyRain = next(new String[]{"off", "big", "all"}, p.moneyRain)));
                y += ROW;
                addRenderableWidget(cycle(colX, y, 136, () -> "Popups: " + cap(p.popupStyle),
                        () -> p.popupStyle = next(new String[]{"classic", "gold"}, p.popupStyle)));
                addRenderableWidget(cycle(colX + 144, y, 136, () -> "Bubbles: " + cap(p.bubbleStyle),
                        () -> p.bubbleStyle = next(new String[]{"classic", "soap"}, p.bubbleStyle)));
                y += ROW;
                addRenderableWidget(toggle(colX, y, 136, "Bubble pop", () -> p.bubblePop, v -> p.bubblePop = v));
                addRenderableWidget(toggle(colX + 144, y, 136, "Gentleman", () -> p.gentleman, v -> p.gentleman = v));
                y += ROW;
                addRenderableWidget(Button.builder(Component.literal("Try it: a sample sale"), b -> Fx.sample())
                        .bounds(colX, y, 280, 20).build());
            }
            default -> {}
        }
        addRenderableWidget(Button.builder(Component.literal("Done"), b -> onClose()).bounds(colX + 90, top + 236, 100, 20).build());
    }

    private Button slotButton;

    private String slotText() { return "Order slots: " + Store.settings.orderSlots; }

    private void slots(int d) {
        Store.settings.orderSlots = Math.max(1, Math.min(50, Store.settings.orderSlots + d));
        if (slotButton != null) slotButton.setMessage(Component.literal(slotText()));
        Poller.replan();
    }

    private static String next(String[] all, String cur) {
        for (int i = 0; i < all.length; i++) if (all[i].equals(cur)) return all[(i + 1) % all.length];
        return all[0];
    }

    private static String flippersName() {
        return switch (Flippers.mode()) {
            case "name" -> "My name";
            case "anonymous" -> "Anonymous";
            case "off" -> "Off";
            default -> "Not chosen (nothing sent)";
        };
    }

    private static String rainName(String r) {
        return "big".equals(r) ? "Big flips (1m+)" : "all".equals(r) ? "Every flip" : "Off";
    }

    private static String cap(String s) { return s == null || s.isEmpty() ? "" : Character.toUpperCase(s.charAt(0)) + s.substring(1); }

    private static String fontName(String id) {
        for (int i = 0; i < Theme.FONTS.length; i++) if (Theme.FONTS[i].equals(id)) return Theme.FONT_NAMES[i];
        return Theme.FONT_NAMES[0];
    }

    private static String detailName(String id) {
        for (int i = 0; i < DETAILS.length; i++) if (DETAILS[i].equals(id)) return DETAIL_NAMES[i];
        return DETAIL_NAMES[2];
    }

    private int sizeIndex() {
        for (int i = 0; i < SIZES.length; i++) if (Math.abs(SIZES[i] - Store.prefs.popupScale) < 0.01) return i;
        return 1;
    }

    private Button toggle(int x, int y, int w, String name, Supplier<Boolean> get, Consumer<Boolean> set) {
        return Button.builder(Component.literal(name + ": " + (get.get() ? "On" : "Off")), b -> {
            set.accept(!get.get());
            b.setMessage(Component.literal(name + ": " + (get.get() ? "On" : "Off")));
        }).bounds(x, y, w, 20).build();
    }

    private Button cycle(int x, int y, int w, Supplier<String> label, Runnable next) {
        return Button.builder(Component.literal(label.get()), b -> {
            next.run();
            b.setMessage(Component.literal(label.get()));
        }).bounds(x, y, w, 20).build();
    }

    // ------------------------------------------------------------------ preview

    private final Glow.Spring px = new Glow.Spring(), py = new Glow.Spring();
    private long lastMove;
    private int spot;
    private static final String[] SAMPLE = {"Click Create Buy Order", "Custom Amount: 64", "Claim Hallowed Skull", "Confirm"};

    @Override
    public void extractRenderState(GuiGraphicsExtractor g, int mx, int my, float delta) {
        super.extractRenderState(g, mx, my, delta);
        Theme t = Theme.current();
        g.centeredText(font, title, colX + W / 2, top, 0xFFFFFFFF);

        int current = Store.prefs.highlightFromTheme || Store.prefs.highlightRainbow ? -1 : Store.prefs.highlight & 0xFFFFFF;
        for (Swatch s : swatches) {
            Button b = s.button();
            g.fill(b.getX() + 3, b.getY() + 3, b.getX() + b.getWidth() - 3, b.getY() + b.getHeight() - 3, 0xFF000000 | s.rgb());
            if (s.rgb() == current) g.outline(b.getX() - 1, b.getY() - 1, b.getWidth() + 2, b.getHeight() + 2, 0xFFFFFFFF);
        }
        if (TABS[tab].equals("Look") || TABS[tab].equals("HUD") || TABS[tab].equals("Flair") || TABS[tab].equals("Motion")) {
            String note = TABS[tab].equals("Look") ? "Detail: how much the panel shows. Themes also change the layout."
                    : TABS[tab].equals("Flair") ? "Extras, each can be turned off. Rich themes are in Look."
                    : TABS[tab].equals("Motion") ? "Blur uses Minecraft's menu blur strength."
                    : "Move HUD: drag the on-screen prompt and popups.";
            Theme.txt(g, font, note, colX, top + 210, t.grey(), false);
        }
        String key = "Next step key: " + dev.bazaaredge.BazaarEdge.flipKeyName() + " (Options > Controls)";
        Theme.txt(g, font, key, colX, top + 222, t.dim(), false);

        // live preview: a 3x3 menu whose highlight moves every 1.2 s with your motion style and slot style
        int gx = colX + W + 14, gy = contentY;
        if (gx + 110 > width) return;
        long now = System.currentTimeMillis();
        if (now - lastMove > 1200) { lastMove = now; spot = (spot + 1) % 4; }
        int[][] path = {{0, 0}, {2, 0}, {2, 2}, {1, 1}};
        g.fill(gx, gy, gx + 58, gy + 58, 0xFFC6C6C6);
        for (int r = 0; r < 3; r++) for (int c = 0; c < 3; c++) {
            int sx = gx + 2 + c * 18, sy = gy + 2 + r * 18;
            g.fill(sx, sy, sx + 18, sy + 18, 0xFF8B8B8B);
            g.fill(sx + 1, sy + 1, sx + 17, sy + 17, 0xFF9B9B9B);
        }
        double hx = px.update(gx + 3 + path[spot][0] * 18, now, false), hy = py.update(gy + 3 + path[spot][1] * 18, now, false);
        SlotStyle.draw(g, SlotStyle.current(), hx, hy, SlotStyle.color(), gx, gy, 58, 58);

        // the instruction appearing with your transition
        Glow.Reveal rv = Glow.Reveal.of(now - lastMove);
        String text = SAMPLE[spot];
        if (rv.chars() < 1) text = text.substring(0, Math.round(text.length() * rv.chars()));
        int cy = gy + 64;
        Hd.roundRect(g, gx, cy, 120, 16, t.radius(), t.bgTop(), t.bgBottom());
        Hd.roundRect(g, gx + 2, cy + 3, 2, 10, 1, SlotStyle.color() | 0xFF000000);
        int ta = Math.max(5, (int) (255 * rv.alpha()));
        Theme.txt(g, font, text, gx + 8 + Math.round(rv.dx()), cy + 4, (ta << 24) | (t.white() & 0xFFFFFF), false);

        // the theme
        int ty = cy + 22, tw = 120, th = 42;
        Hd.roundRect(g, gx, ty, tw, th, t.radius(), t.bgTop(), t.bgBottom());
        Hd.roundBorder(g, gx, ty, tw, th, t.radius(), t.edge());
        Hd.roundRect(g, gx + 2, ty + 3, 2, th - 6, 1, t.accent());
        Theme.txt(g, font, "SESSION", gx + 8, ty + 5, t.dim(), false);
        Theme.grad(g, font, "+1.24m", gx + 8, ty + 16, Theme.realised(), 3600, 1f, true, 0);
        Theme.grad(g, font, "+3.4m pending", gx + 8, ty + 28, Theme.pending(), 7000, 1f, false, 0);
    }

    @Override
    public void onClose() {
        Store.saveSettings();
        super.onClose();
    }

    @Override
    public boolean isPauseScreen() { return false; }
}
