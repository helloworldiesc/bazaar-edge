package dev.bazaaredge.game;

import dev.bazaaredge.Store;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;

import java.util.Collections;
import java.util.Set;
import java.util.WeakHashMap;

/**
 * Optional blur of the world behind bazaar menus: Minecraft's own menu blur, applied before the menu draws
 * anything (so the menu, its dark backdrop and the panel stay sharp). Strength comes from Minecraft's
 * Accessibility > Menu Background Blur.
 *
 * The listener is added to each bazaar menu as it opens. A core swapped in while a menu is open would add a second
 * one; only the newest core's listener blurs (Minecraft allows one blur per frame), checked through a token.
 */
public final class Blur {
    private Blur() {}

    private static final String KEY = "bazaaredge.blurOwner";
    private static final String TOKEN = Long.toHexString(System.nanoTime());
    static { System.setProperty(KEY, TOKEN); }

    private static final Set<Screen> hooked = Collections.newSetFromMap(new WeakHashMap<>());
    private static boolean logged;

    /** Called for each bazaar menu (every tick; adds the listener once per menu). */
    public static void hook(Screen screen) {
        if (!hooked.add(screen)) return;
        ScreenEvents.beforeExtract(screen).register((s, g, mx, my, d) -> {
            try {
                if (TOKEN.equals(System.getProperty(KEY))) apply(g);
            } catch (Throwable ignored) {
                // another mod already blurred this frame, or this core was swapped out: draw unblurred
            }
        });
    }

    private static void apply(GuiGraphicsExtractor g) {
        if (!Store.prefs.blurMenus) return;
        if (Minecraft.getInstance().options.getMenuBackgroundBlurriness() < 1) return;
        g.nextStratum();           // the world and HUD end here...
        g.blurBeforeThisStratum(); // ...and get blurred; the dark backdrop, menu and panel draw sharp on top
        if (!logged) { logged = true; dev.bazaaredge.BazaarEdge.LOG.info("[blur] behind bazaar menus"); }
    }
}
