package dev.bazaaredge.game;

import dev.bazaaredge.Store;
import dev.bazaaredge.engine.Text;
import dev.bazaaredge.mixin.SignEditScreenAccessor;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.inventory.AbstractSignEditScreen;

import java.util.Locale;

/**
 * Works out what a bazaar sign wants and puts it on your clipboard, so you only press Ctrl+V and Done.
 *
 * Two sources, best first:
 *   1. The sign's own prompt lines (Hypixel writes what it wants under the line you type on).
 *   2. The bazaar menu you came from (amount menu -> amount, price menu -> price, search -> item name).
 * The copy is retried every tick until the clipboard really holds the value, since another mod or a slow clipboard
 * can swallow the first try.
 */
public final class SignHelper {
    private static AbstractSignEditScreen current;
    private static String value, label;
    private static boolean copied;
    private static int tries;
    private static String promptLines = "";

    public static String value() { return value; }
    public static String label() { return label; }
    public static boolean copied() { return copied; }
    public static String promptLines() { return promptLines; }

    /** Called every tick while a sign screen is open. */
    public static void tick(AbstractSignEditScreen screen) {
        if (screen != current) {
            current = screen;
            copied = false;
            tries = 0;
            resolve(screen);
        }
        if (value == null || copied || !Store.prefs.copyToClipboard || tries++ > 40) return;
        Minecraft mc = Minecraft.getInstance();
        mc.keyboardHandler.setClipboard(value);
        copied = value.equals(mc.keyboardHandler.getClipboard());
    }

    private static void resolve(AbstractSignEditScreen screen) {
        String[] msgs = ((SignEditScreenAccessor) screen).bazaaredge$messages();
        StringBuilder b = new StringBuilder();
        if (msgs != null) for (int i = 1; i < msgs.length; i++) b.append(Text.strip(msgs[i])).append(' ');
        promptLines = b.toString().trim();
        String p = promptLines.toLowerCase(Locale.ROOT);

        String kind = null;
        if (p.contains("amount") || p.contains("quantity") || p.contains("how many")) kind = "amount";
        else if (p.contains("price") || p.contains("coins") || p.contains("per unit")) kind = "price";
        else if (p.contains("search") || p.contains("query") || p.contains("item name")) kind = "name";
        if (kind == null) kind = Guide.expectedSignKind();

        // the step that was showing when the sign opened, if it agrees on the kind, is the most precise value
        Guide.Step step = Guide.last();
        if ("price".equals(kind)) {
            String live = Guide.liveMenuPrice(); // the live price read from this very menu beats any plan number
            if (live != null) { value = live; label = "price per unit"; return; }
        }
        if (step != null && step.signValue() != null && (kind == null || kindOf(step.signLabel()).equals(kind))) {
            value = step.signValue();
            label = step.signLabel();
            return;
        }
        value = kind == null ? null : Guide.guess(kind);
        label = kind == null ? null : switch (kind) { case "amount" -> "amount"; case "name" -> "item name"; default -> "price per unit"; };
    }

    private static String kindOf(String signLabel) {
        if (signLabel == null) return "";
        String l = signLabel.toLowerCase(Locale.ROOT);
        return l.contains("amount") ? "amount" : l.contains("name") ? "name" : "price";
    }
}
