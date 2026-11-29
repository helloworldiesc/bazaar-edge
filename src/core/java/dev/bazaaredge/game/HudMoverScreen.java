package dev.bazaaredge.game;

import dev.bazaaredge.Store;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;

/** Drag the on-screen prompt and the popups to where you want them. Saved when you press Done or Esc. */
public final class HudMoverScreen extends Screen {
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
        addRenderableWidget(Button.builder(Component.literal("Reset"), b -> {
            Store.prefs.promptX = 0.5; Store.prefs.promptY = 0.01;
            Store.prefs.popupX = 0.5; Store.prefs.popupY = 0.2;
        }).bounds(width / 2 - 104, height - 28, 100, 20).build());
        addRenderableWidget(Button.builder(Component.literal("Done"), b -> onClose()).bounds(width / 2 + 4, height - 28, 100, 20).build());
    }

    @Override
    public void tick() { Guide.update(null); }

    @Override
    public void extractRenderState(GuiGraphicsExtractor g, int mx, int my, float delta) {
        super.extractRenderState(g, mx, my, delta);
        Theme t = Theme.current();
        String help = "Drag the prompt and the popup marker where you want them";
        Theme.txt(g, font, help, (width - Theme.w(font, help)) / 2, height - 44, t.grey(), false);

        // the real prompt, wherever it's set
        Overlay.sessionPrompt(g, width, height, "[" + dev.bazaaredge.BazaarEdge.flipKeyName() + "] or /flip:");
        int[] pb = Overlay.promptBox;
        boolean hp = "prompt".equals(dragging) || inside(pb, mx, my);
        Hd.roundBorder(g, pb[0] - 2, pb[1] - 2, pb[2] + 4, pb[3] + 4, 5, (t.accent() & 0xFFFFFF) | (hp ? 0xFF000000 : 0x70000000));

        // a sample popup where popups will appear
        String label = "+1.24m  popups appear here";
        int w = Theme.w(font, label) + 16, h = 16;
        int x = (int) Math.round(Store.prefs.popupX * width - w / 2.0), y = (int) Math.round(Store.prefs.popupY * height);
        popupBox = new int[]{x, y, w, h};
        boolean hv = "popup".equals(dragging) || inside(popupBox, mx, my);
        Hd.roundRect(g, x, y, w, h, 4, 0xC01C1C26, 0xC00E0E14);
        Hd.roundBorder(g, x, y, w, h, 4, (t.good() & 0xFFFFFF) | (hv ? 0xFF000000 : 0x80000000));
        Theme.txt(g, font, label, x + 8, y + 4, t.good(), false);
    }

    private static boolean inside(int[] b, double mx, double my) {
        return mx >= b[0] && mx < b[0] + b[2] && my >= b[1] && my < b[1] + b[3];
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent e, boolean doubled) {
        if (inside(Overlay.promptBox, e.x(), e.y())) {
            dragging = "prompt"; offX = e.x() - Overlay.promptBox[0]; offY = e.y() - Overlay.promptBox[1];
            return true;
        }
        if (inside(popupBox, e.x(), e.y())) {
            dragging = "popup"; offX = e.x() - (popupBox[0] + popupBox[2] / 2.0); offY = e.y() - popupBox[1];
            return true;
        }
        return super.mouseClicked(e, doubled);
    }

    @Override
    public boolean mouseDragged(MouseButtonEvent e, double dx, double dy) {
        if ("prompt".equals(dragging)) {
            int[] b = Overlay.promptBox;
            Store.prefs.promptX = clamp((e.x() - offX + b[2] / 2.0) / width);
            Store.prefs.promptY = clamp((e.y() - offY) / height);
            return true;
        }
        if ("popup".equals(dragging)) {
            Store.prefs.popupX = clamp((e.x() - offX) / width);
            Store.prefs.popupY = clamp((e.y() - offY) / height);
            return true;
        }
        return super.mouseDragged(e, dx, dy);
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
