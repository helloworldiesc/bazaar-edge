package dev.bazaaredge.engine;

import java.util.HashSet;
import java.util.Set;

/** Everything the engine needs to know about you. Saved as JSON by the mod; every field has a plain meaning. */
public final class Settings {
    /** Bazaar tax on sell offers, in percent. Lower with the Bazaar Flipper account upgrade; check yours in /bz. */
    public double taxPercent = 1.25;
    /** Coins you can spend. The mod fills this in from the scoreboard; set it by hand with /bzedge purse. */
    public double purse = 10_000_000;
    /** How many bazaar orders you can have open at once. */
    public int orderSlots = 14;
    /** Size orders so each side fills in about this long. Longer = more coins per order but more risk. */
    public double targetFillMinutes = 30;
    /** How often you come back to fix undercut orders. Shorter = you stay first in line more of the time. */
    public double checkEveryMinutes = 5;
    /** Your clicking time to place one order and later sell it (both sides). */
    public double clickMinutesPerFlip = 1.0;
    /** Your clicking time to fix one undercut order (cancel and place again). */
    public double relistMinutes = 0.4;
    /** Skip items that trade less than this many coins per week, on either side. */
    public double minWeeklyCoins = 25_000_000;
    /** Most units Hypixel allows in one order. */
    public long maxUnitsPerOrder = 71_680;
    /** Skip orders smaller than this many coins: tiny orders fill fast but waste an order slot. */
    public double minOrderCoins = 50_000;
    /** Set while order slots are nearly all used: each remaining slot should hold a worthwhile share of your coins. */
    public transient double slotMinOrder = 0;
    public double effMinOrder() { return minOrderCoins <= 0 ? 0 : Math.max(minOrderCoins, slotMinOrder); }
    /** Skip flips that would make less than this in total. */
    public double minFlipProfit = 5_000;
    /** Skip flips that make less than this per hour. */
    public double minProfitPerHour = 50_000;
    /** How much you dislike price swings while holding items. 0 ignores risk, 1 is normal, 2 is careful. */
    public double riskAversion = 1.0;
    /** Fraction of your time the plan may fill with clicking (1.0 = clicking non-stop). */
    public double maxBusy = 0.8;
    /**
     * Include "buy order, then sell to an NPC" flips. Off by default: they mean carrying items to a shop by the
     * inventory-load. The listed NPC prices are real (they matched every one of 53 items sold in game); the gaps stay
     * open because of the daily NPC limit and the carrying.
     */
    public boolean npcFlips = false;
    /** Minutes one inventory of items takes: claiming them, opening a shop and clicking each stack. */
    public double npcTripMinutes = 0.75;
    /** Coins you can still get from NPC sales today. Hypixel caps this per day; set it to what your game shows. */
    public double npcCoinsLeftToday = 500_000_000;
    /** "safe", "balanced" or "aggressive": how much risk the planner takes for profit. */
    public String riskMode = "balanced";
    /** Offer risky high-reward flips as a yes/no card instead of hiding them. */
    public boolean riskyOffers = true;

    /** Don't buy an item whose buy and sell prices have both been dropping (and cancel buy orders for it). */
    public boolean skipFalling = true;
    /** Most of your coins (purse and open orders) to put in one item, in percent. 0 = no cap. */
    public double itemCapPercent = 0;
    /** The same in coins, worked out before each plan. */
    public transient double itemCapCoins = Double.MAX_VALUE;

    private double modeMul(double safe, double balanced, double aggressive) {
        return switch (riskMode == null ? "balanced" : riskMode) {
            case "safe" -> safe;
            case "aggressive" -> aggressive;
            default -> balanced;
        };
    }

    /** Effective values after the mode is applied. */
    public double effRisk() { return riskAversion * modeMul(1.7, 1, 0.5); }
    public double effMinWeekly() { return minWeeklyCoins * modeMul(2, 1, 0.5); }
    public double effFillMinutes() { return targetFillMinutes * modeMul(0.7, 1, 1.5); }
    /** How far above the buy price an unwatched gap may be trusted for the plan. */
    public double gapCap() { return modeMul(1.2, 1.3, 1.6); }
    /** Spreads wider than this (sell / buy) are treated as dead or manipulated. */
    public double spreadLimit() { return modeMul(3, 4, 6); }

    /** Settings file version, for one-time fixes to old saved values. */
    public int configVersion = 0;
    /** Why an item was locked out (e.g. "Catacombs Skill 20"), by item ID; these are also in {@link #skip}. */
    public java.util.Map<String, String> lockedReasons = new java.util.HashMap<>();
    /** Item IDs never to suggest. */
    public Set<String> skip = new HashSet<>();

    public double tax() { return taxPercent / 100.0; }
}
