package dev.bazaaredge.engine;

import java.util.List;

/**
 * One suggested flip, with the numbers behind it.
 *
 * @param buyHours      expected time for the buy side to fill (0 for instant buys)
 * @param sellHours     expected time for the sell side to fill (0 when selling to an NPC)
 * @param busyMinutes   your clicking time for the whole flip, relisting included
 * @param profit        expected coins after tax and after the risk allowance, for the whole order
 * @param profitPerHour profit divided by how long the order slot is tied up
 */
public record Flip(Kind kind, String id, String name, double buyPrice, double sellPrice, long qty, double cost,
                   double profitPerUnit, double profit, double buyHours, double sellHours, double busyMinutes,
                   double profitPerHour, double riskCoins, List<String> why, List<String> warnings) {

    public enum Kind {
        ORDER_FLIP("Flip", "Buy order, then sell offer"),
        NPC_ORDER("NPC", "Buy order, then sell to an NPC"),
        NPC_INSTANT("NPC now", "Buy instantly, then sell to an NPC");

        public final String tag, plain;
        Kind(String tag, String plain) { this.tag = tag; this.plain = plain; }
    }

    public double hours() { return buyHours + sellHours + busyMinutes / 60.0; }

    /** Share of your time this flip keeps you busy, if you keep repeating it. */
    public double busyShare() { return hours() <= 0 ? 1 : (busyMinutes / 60.0) / hours(); }

    /** Coins per hour per coin invested. */
    public double returnRate() { return cost <= 0 ? 0 : profitPerHour / cost; }
}
