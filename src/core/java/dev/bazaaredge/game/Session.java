package dev.bazaaredge.game;

import dev.bazaaredge.Tracker;
import dev.bazaaredge.engine.Text;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;

/**
 * An active flipping session: started by /flip, ended by /flip stop. While it's on, the on-screen prompt always shows
 * the next step, and the session numbers (profit, time, flips) count from its start.
 */
public final class Session {
    private static boolean active;

    public static boolean active() { return active; }

    public static void start() {
        if (active) return;
        active = true;
        Tracker.resetSession();
        Profit.resetSession();
        Fx.info("Flipping session started");
    }

    public static void stop() {
        if (!active) return;
        active = false;
        CashOut.stop();
        double profit = Tracker.sessionProfit(), hours = Tracker.sessionHours();
        String summary = "Session over: " + (profit >= 0 ? "+" : "") + Text.coins(profit) + " in " + Text.minutes(hours)
                + (hours > 0.05 ? " (" + Text.coins(profit / hours) + "/h)" : "") + ", " + Tracker.sessionFlips() + " flips"
                + (Double.isNaN(Tracker.avgPlaceSeconds()) ? "" : String.format(", %.1fs per order", Tracker.avgPlaceSeconds()));
        Fx.info("Session over: " + (profit >= 0 ? "+" : "") + Text.coins(profit));
        if (Minecraft.getInstance().player != null)
            Minecraft.getInstance().player.sendSystemMessage(Component.literal("[Bazaar Edge] ").withStyle(ChatFormatting.AQUA)
                    .append(Component.literal(summary).withStyle(ChatFormatting.WHITE)));
        double[] open = CashOut.openBuys();
        if (open[0] > 0 && Minecraft.getInstance().player != null)
            Minecraft.getInstance().player.sendSystemMessage(Component.literal("[Bazaar Edge] ").withStyle(ChatFormatting.AQUA)
                    .append(Component.literal((int) open[0] + (open[0] == 1 ? " buy order is" : " buy orders are") + " still up with " + Text.coins(open[1])
                            + " in " + (open[0] == 1 ? "it" : "them") + ". They can fill while you're away, even if the price drops. Cash out closes them.")
                            .withStyle(ChatFormatting.YELLOW)));
    }

    /** After a live update: continue the session that was running, without resetting its numbers. */
    public static void restore(boolean wasActive) { active = wasActive; }
}
