package dev.bazaaredge.game;

import dev.bazaaredge.BazaarEdge;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/**
 * The Bazaar Edge dashboard, opened from the button above your inventory: the full panel (numbers, graph, next step,
 * plan) plus session controls.
 */
public final class DashboardScreen extends Screen {
    private static final int PANEL_W = 220, BUTTON_W = 110;
    private Button sessionButton;

    public DashboardScreen() { super(Component.literal("Bazaar Edge")); }

    @Override
    protected void init() {
        int total = PANEL_W + 10 + BUTTON_W;
        int bx = (width - total) / 2 + PANEL_W + 10;
        int y = 20;
        sessionButton = addRenderableWidget(Button.builder(Component.literal(sessionLabel()), b -> {
            if (Session.active()) Session.stop(); else Session.start();
            b.setMessage(Component.literal(sessionLabel()));
        }).bounds(bx, y, BUTTON_W, 20).build());
        addRenderableWidget(Button.builder(Component.literal("Flip next"), b -> {
            onClose();
            BazaarEdge.flipFromButton();
        }).bounds(bx, y + 24, BUTTON_W, 20).build());
        addRenderableWidget(Button.builder(Component.literal("Stats"), b -> minecraft.gui.setScreen(new StatsScreen(this)))
                .bounds(bx, y + 48, BUTTON_W, 20).build());
        addRenderableWidget(Button.builder(Component.literal("Settings"), b -> minecraft.gui.setScreen(new SettingsScreen()))
                .bounds(bx, y + 72, BUTTON_W, 20).build());
        boolean live = Flippers.available();
        if (live) addRenderableWidget(Button.builder(Component.literal("Live flippers"), b -> minecraft.gui.setScreen(StatsScreen.live(this)))
                .bounds(bx, y + 96, BUTTON_W, 20).build());
        addRenderableWidget(Button.builder(Component.literal("Close"), b -> onClose()).bounds(bx, y + (live ? 120 : 96), BUTTON_W, 20).build());
    }

    private static String sessionLabel() { return Session.active() ? "Stop session" : "Start session"; }

    @Override
    public void tick() {
        Guide.update(null);
        if (sessionButton != null) sessionButton.setMessage(Component.literal(sessionLabel()));
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor g, int mx, int my, float delta) {
        super.extractRenderState(g, mx, my, delta);
        int total = PANEL_W + 10 + BUTTON_W;
        int px = (width - total) / 2;
        Overlay.buttons.clear();
        Overlay.panel(g, font, px, PANEL_W, 20, height, Guide.last(), mx, my);
    }

    @Override
    public boolean isPauseScreen() { return false; }
}
