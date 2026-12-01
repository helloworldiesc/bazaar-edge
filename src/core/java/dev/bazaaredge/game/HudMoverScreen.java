package dev.bazaaredge.game;

import dev.bazaaredge.Store;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;

/**
 * Drag everything Bazaar Edge draws to where you want it: the prompt and popups while playing, the panel beside the
 * bazaar, the card beside your inventory and the sign helper. Saved when you press Done or Esc.
 */
public final class HudMoverScreen extends Screen {
    private static final String[] VIEWS = {"Playing", "Bazaar menu", "Inventory", "Sign"};
    private static int view;

    private final Screen parent;
    private String dragging;
    private double offX, offY;
    private int[] popupBox = {0, 0, 0, 0};

    public HudMoverScreen(Screen parent) {
        super(Component.literal("Move HUD"));
        this.parent = parent;
    }

    @Override
    protected void init() {
        int bw = Math.min(110, (width - 24) / 3), x = (width - bw * 3 - 8) / 2, y = height - 26;
        addRenderableWidget(Button.builder(Component.literal(VIEWS[view]), b -> {
            view = (view + 1) % VIEWS.length;
            dragging = null;
            b.setMessage(Component.literal(VIEWS[view]));
        }).bounds(x, y, bw, 20).build());
        addRenderableWidget(Button.builder(Component.literal("Reset this one"), b -> {
            Store.Prefs p = Store.prefs;
            switch (view) {
                case 0 -> { p.promptX = 0.5; p.promptY = 0.01; p.popupX = 0.5; p.popupY = 0.2; }
                case 1 -> p.panelX = p.panelY = -1;
                case 2 -> p.cardX = p.cardY = -1;
                default -> p.signX = p.signY = -1;
            }
        }).bounds(x + bw + 4, y, bw, 20).build());
        addRenderableWidget(Button.builder(Component.literal("Done"), b -> onClose()).bounds(x + (bw + 4) * 2, y, bw, 20).build());
    }

    @Override
    public void tick() { Guide.update(null); }

    private int menuH() { return view == 2 ? 166 : 222; }
    private int menuX() { return (width - 176) / 2; }
    private int menuY() { return (height - menuH()) / 2; }

    @Override
    public void extractRenderState(GuiGraphicsExtractor g, int mx, int my, float delta) {
        super.extractRenderState(g, mx, my, delta);
        Overlay.applyTheme();
        Theme t = Theme.current();
        switch (view) {
            case 0 -> {
                Overlay.sessionPrompt(g, width, height, "[" + dev.bazaaredge.BazaarEdge.flipKeyName() + "] or /flip:");
                frame(g, t, Overlay.promptBox, "prompt", mx, my);
                // a sample popup where popups will appear
                String label = "+1.24m  popups appear here";
                int w = Theme.w(font, label) + 16, h = 16;
                int x = (int) Math.round(Store.prefs.popupX * width - w / 2.0), y = (int) Math.round(Store.prefs.popupY * height);
                x = Math.max(2, Math.min(width - w - 2, x));
                y = Math.max(2, Math.min(height - h - 2, y));
                popupBox = new int[]{x, y, w, h};
                Hd.roundRect(g, x, y, w, h, 4, 0xC01C1C26, 0xC00E0E14);
                Theme.txt(g, font, label, x + 8, y + 4, t.good(), false);
                frame(g, t, popupBox, "popup", mx, my);
            }
            case 1 -> {
                ghost(g, t, "Bazaar menu");
                if (Store.prefs.panel) Overlay.previewPanel(g, menuX(), menuY(), 176, menuH(), width, height);
                if (Store.prefs.panel && Overlay.panelRect[2] > 0) frame(g, t, Overlay.panelRect, "panel", mx, my);
                else {
                    String no = Store.prefs.panel ? "No room beside the menu at this GUI scale" : "The panel is off (settings, HUD tab)";
                    Theme.ctxt(g, font, no, width / 2, menuY() + menuH() / 2 + 14, t.grey());
                }
            }
            case 2 -> {
                ghost(g, t, "Inventory");
                Overlay.card(g, this, menuX(), menuY(), 176, -1, -1);
                Overlay.begin(null); // only a picture here: its button doesn't work
                if (Overlay.cardRect[2] > 0) frame(g, t, Overlay.cardRect, "card", mx, my);
                else Theme.ctxt(g, font, "No room beside the inventory at this GUI scale", width / 2, menuY() + menuH() / 2 + 14, t.grey());
            }
            default -> {
                Overlay.signBox(g, font, width, height, "1234567.8", "price per unit", "Copied. Ctrl+V, then Done", t.good());
                frame(g, t, Overlay.signRect, "sign", mx, my);
            }
        }
        g.nextStratum();
        String help = switch (view) {
            case 0 -> "Drag the prompt and the popup marker. The first button switches to the menus";
            case 1 -> "Drag the panel. It always stays beside the menu";
            case 2 -> "Drag the card. It always stays beside the inventory";
            default -> "Drag the box shown while you type on a sign";
        };
        int hw = Theme.w(font, help) + 12, hy = height - 42;
        Hd.roundRect(g, (width - hw) / 2, hy - 3, hw, font.lineHeight + 5, 3, 0xC0101014, 0xC0101014);
        Theme.ctxt(g, font, help, width / 2, hy, 0xFFE0E0E0);
    }

    /** Where a menu would be, faintly. */
    private void ghost(GuiGraphicsExtractor g, Theme t, String name) {
        Hd.roundRect(g, menuX(), menuY(), 176, menuH(), 4, 0x50909090, 0x50707070);
        Hd.roundBorder(g, menuX(), menuY(), 176, menuH(), 4, 0x90C0C0C0);
        Theme.ctxt(g, font, name, width / 2, menuY() + menuH() / 2 - 4, 0xFFE0E0E0);
    }

    private void frame(GuiGraphicsExtractor g, Theme t, int[] b, String what, int mx, int my) {
        boolean hot = what.equals(dragging) || dragging == null && inside(b, mx, my);
        Hd.roundBorder(g, b[0] - 2, b[1] - 2, b[2] + 4, b[3] + 4, t.radius() + 2, (t.accent() & 0xFFFFFF) | (hot ? 0xFF000000 : 0x70000000));
    }

    private static boolean inside(int[] b, double mx, double my) {
        return mx >= b[0] && mx < b[0] + b[2] && my >= b[1] && my < b[1] + b[3];
    }

    private boolean grab(String what, int[] b, MouseButtonEvent e) {
        if (b[2] <= 0 || !inside(b, e.x(), e.y())) return false;
        dragging = what;
        offX = e.x() - b[0];
        offY = e.y() - b[1];
        return true;
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent e, boolean doubled) {
        // the buttons first, so nothing dragged over them can block them
        if (super.mouseClicked(e, doubled)) return true;
        return switch (view) {
            case 0 -> grab("popup", popupBox, e) || grab("prompt", Overlay.promptBox, e);
            case 1 -> grab("panel", Overlay.panelRect, e);
            case 2 -> grab("card", Overlay.cardRect, e);
            default -> grab("sign", Overlay.signRect, e);
        };
    }

    @Override
    public boolean mouseDragged(MouseButtonEvent e, double dx, double dy) {
        if (dragging == null) return super.mouseDragged(e, dx, dy);
        double x = e.x() - offX, y = e.y() - offY;
        Store.Prefs p = Store.prefs;
        switch (dragging) {
            case "prompt" -> { p.promptX = clamp((x + Overlay.promptBox[2] / 2.0) / width); p.promptY = clamp(y / height); }
            case "popup" -> { p.popupX = clamp((x + popupBox[2] / 2.0) / width); p.popupY = clamp(y / height); }
            case "panel" -> { p.panelX = clamp(x / Math.max(1, width - Overlay.panelRect[2])); p.panelY = clamp((y - 4) / Math.max(1, height - 8 - Overlay.panelRect[3])); }
            case "card" -> { p.cardX = clamp(x / Math.max(1, width - Overlay.cardRect[2])); p.cardY = clamp((y - 4) / Math.max(1, height - 8 - Overlay.cardRect[3])); }
            case "sign" -> { p.signX = clamp((x + Overlay.signRect[2] / 2.0) / width); p.signY = clamp(y / Math.max(1, height - Overlay.signRect[3])); }
            default -> {}
        }
        return true;
    }

    @Override
    public boolean mouseReleased(MouseButtonEvent e) {
        if (dragging != null) { dragging = null; Store.saveSettings(); return true; }
        return super.mouseReleased(e);
    }

    private static double clamp(double v) { return Math.max(0, Math.min(1, v)); }

    @Override
    public void onClose() {
        Store.saveSettings();
        minecraft.gui.setScreen(parent);
    }

    @Override
    public boolean isPauseScreen() { return false; }
}
