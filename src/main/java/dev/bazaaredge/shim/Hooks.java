package dev.bazaaredge.shim;

import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;

import java.util.Map;

/**
 * What the reloadable core does. The loader (installed once) owns every hook into the game and forwards to whichever
 * core is loaded right now, so the core can be swapped while the game runs.
 */
public interface Hooks {

    /** The key bindings, owned by the loader (Minecraft only accepts them at startup). */
    record Keys(KeyMapping flip, KeyMapping panel, KeyMapping settings) {}

    /** Called once after loading. {@code carried} is what the previous core handed over (empty on first start). */
    void start(Keys keys, Map<String, String> carried);

    /** Called before unloading: save everything, stop threads, hand over what the next core should continue with. */
    Map<String, String> stop();

    void tick(Minecraft mc);

    void screenTick(Screen screen);

    void screenExtract(Screen screen, GuiGraphicsExtractor g, int mouseX, int mouseY, float delta);

    /** Return false to keep the click from reaching the menu. */
    boolean screenClick(Screen screen, MouseButtonEvent event);

    /** Return false to keep the key press from reaching the menu. */
    boolean screenKey(Screen screen, KeyEvent event);

    void chat(Component message);

    void hud(GuiGraphicsExtractor g);

    /** /bzedge and /flip. {@code args} is everything after the command name, possibly empty. */
    int command(String root, String args, FabricClientCommandSource source);
}
