package dev.bazaaredge.engine;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

/**
 * Turns a market snapshot (plus history and what we learned from your own orders) into ranked flips.
 *
 * The model, in plain words:
 *   1. Your buy order fills from people selling instantly; your sell offer fills from people buying instantly.
 *      The API tells us how much of that happens per week.
 *   2. You only get those fills while your order is first in line. Every time someone outbids you, you're out until
 *      you come back and fix it. So: share of fills you get = 1 / (1 + undercuts per hour x half your check interval).
 *      Undercuts per hour come from watching the bazaar (History); before there's enough history, from how many
 *      orders are competing.
 *   3. Order size is picked so each side fills in about your target time, within your coins.
 *   4. Profit = what the sell brings after tax - what the buy costs - a risk allowance for the price moving while
 *      you hold the items (bigger for swingy items and long waits).
 *   5. Ranking is coins per hour the order slot is tied up, and each flip also reports how much of your clicking time
 *      it eats, so the plan never asks for more clicking than you have.
 */
public final class Finder {

    /** Your own track record per item: actual fill time / predicted fill time (1 = the model is right). */
    public interface Learned {
        double buyFactor(String id);
        double sellFactor(String id);
        Learned NONE = new Learned() {
            public double buyFactor(String id) { return 1; }
            public double sellFactor(String id) { return 1; }
        };
    }

    private static final double HOURS_PER_WEEK = 168;
    private static final double DEFAULT_VOLATILITY = 0.01;   // 1% per sqrt(hour) until history says otherwise
    private static final int STATS_WINDOW = 120;               // minutes of history used for undercuts and volatility

    private final Settings s;
    private final Market market;
    private final History history;
    private final Map<String, Market.ItemInfo> items;
    private final Learned learned;

    public Finder(Settings s, Market market, History history, Map<String, Market.ItemInfo> items, Learned learned) {
        this.s = s;
        this.market = market;
        this.history = history;
        this.items = items;
        this.learned = learned == null ? Learned.NONE : learned;
    }

    /** What an NPC pays for one, or 0 when NPC flips are off or it has no NPC price. */
    public double npcPrice(String id) {
        Market.ItemInfo i = !s.npcFlips || items == null || id == null ? null : items.get(id);
        return i == null ? 0 : i.npcSellPrice();
    }

    /** The better of selling it on the bazaar and selling it to an NPC (when those are on), or null. */
    public Flip bestFlip(Market.Product p, double capital) {
        Flip a = orderFlip(p, capital), b = s.npcFlips ? npcOrder(p, capital) : null;
        return a == null ? b : b == null || a.profitPerHour() >= b.profitPerHour() ? a : b;
    }

    public String name(String id) {
        String seen = Names.seen(id);
        if (seen != null) return seen;
        Market.ItemInfo i = items == null ? null : items.get(id);
        if (i != null) return i.name();
        return Names.display(id); // shards, enchantment books and essences aren't in the item list
    }

    /** All flips worth showing, best first by coins per hour. */
    public List<Flip> all(double capital) {
        List<Flip> out = new ArrayList<>();
        risky.clear();
        for (Market.Product p : market.products.values()) {
            if (s.skip.contains(p.id())) continue;
            Flip f = orderFlip(p, capital);
            if (f != null) out.add(f);
            if (s.riskyOffers && (f == null || f.warnings().stream().anyMatch(w -> w.startsWith("Gap not verified")))) {
                Flip r = riskyFlip(p, capital);
                if (r != null && (f == null || r.profitPerHour() > f.profitPerHour() * 1.5)) risky.add(r);
            }
            if (s.npcFlips) {
                Flip n = npcOrder(p, capital);
                if (n != null) out.add(n);
                Flip i = npcInstant(p, capital);
                if (i != null) out.add(i);
            }
        }
        out.sort(Comparator.comparingDouble(Flip::profitPerHour).reversed());
        return out;
    }

    // ------------------------------------------------------------------ the model

    /** Share of incoming fills you get, from undercuts per hour and how often you check. */
    double shareOnTop(double undercutsPerHour) {
        double offHoursPerUndercut = (s.checkEveryMinutes / 2.0) / 60.0;
        return 1.0 / (1.0 + undercutsPerHour * offHoursPerUndercut);
    }

    /** Undercuts per hour on one side: measured if we've watched long enough, estimated from order count otherwise. */
    double undercuts(History.Stats st, boolean bidSide, int competingOrders) {
        double prior = Math.min(180, 1 + 0.35 * competingOrders);
        if (st == null) return prior;
        double measured = bidSide ? st.bidUndercutsPerHour() : st.askUndercutsPerHour();
        double w = Math.min(1.0, st.minutes() / 60.0);
        return w * measured + (1 - w) * prior;
    }

    private static double round1(double v) { return Math.round(v * 10) / 10.0; }

    /** True while working out a risky alternative: the unwatched-gap cap and part of the risk allowance are lifted. */
    private boolean uncapped = false;
    private final List<Flip> risky = new ArrayList<>();

    /** Flips held back for risk that could pay far more (filled in by {@link #all}). */
    public List<Flip> risky() { return risky; }

    /**
     * The same item, planned without the caution: selling at the real current offer even though the gap hasn't been
     * watched long enough to trust, and with half the risk allowance. Warnings say what makes it risky.
     */
    public Flip riskyFlip(Market.Product p, double capital) {
        uncapped = true;
        try {
            Flip f = orderFlip(p, capital);
            if (f == null) return null;
            List<String> warn = new ArrayList<>(f.warnings());
            History.Stats st = history == null ? null : history.stats(p.id(), STATS_WINDOW);
            if (st == null || st.minutes() < 30)
                warn.add(0, "Gap of " + Math.round((p.topAsk() / Math.max(1e-9, p.topBid()) - 1) * 100) + "% not watched long enough to trust");
            if (st != null && !Double.isNaN(st.volatilityPerSqrtHour()) && st.volatilityPerSqrtHour() > 0.03)
                warn.add("Swingy: about " + Math.round(st.volatilityPerSqrtHour() * 100) + "% per hour");
            return new Flip(f.kind(), f.id(), f.name(), f.buyPrice(), f.sellPrice(), f.qty(), f.cost(), f.profitPerUnit(),
                    f.profit(), f.buyHours(), f.sellHours(), f.busyMinutes(), f.profitPerHour(), f.riskCoins(), f.why(), warn);
        } finally {
            uncapped = false;
        }
    }

    /** Both prices this far down from 1-2 hours ago: losing 5% or more on a flip is far more likely than usual. */
    private static final double FALLING = -0.05;

    /** {buy, sell} change when both have been dropping, else null. */
    public double[] falling(Market.Product p) {
        if (!s.skipFalling || history == null || p == null) return null;
        double[] t = history.trend(p.id(), p.topBid(), p.topAsk());
        return t != null && t[0] < FALLING && t[1] < FALLING ? t : null;
    }

    public Flip orderFlip(Market.Product p, double capital) {
        capital = Math.min(capital, s.itemCapCoins);
        double bid = p.topBid(), ask = p.topAsk();
        if (bid <= 0 || ask <= 0) return null;
        double buy = round1(bid + 0.1), sell = round1(ask - 0.1);
        if (sell <= buy) return null;
        if (p.instaSellsWeek() * buy < s.effMinWeekly() || p.instaBuysWeek() * sell < s.effMinWeekly()) return null;

        List<String> why = new ArrayList<>(), warn = new ArrayList<>();
        History.Stats st = history == null ? null : history.stats(p.id(), STATS_WINDOW);
        if (!guard(st, bid, ask, why, warn)) return null;
        // never plan to sell above what the item normally goes for
        if (st != null && st.minutes() >= 30 && !Double.isNaN(st.medianAsk()) && sell > st.medianAsk() * 1.15) {
            sell = round1(st.medianAsk());
            warn.add("Sell capped at usual price");
            if (sell <= buy) return null;
        }
        // a wide gap we haven't watched yet may be a moment (someone just bought out the cheap offers); plan the sell
        // at no more than 30% over the buy until history shows the gap is normal
        if ((st == null || st.minutes() < 30) && sell > buy * s.gapCap() && !uncapped) {
            sell = round1(buy * s.gapCap());
            warn.add("Gap not verified yet, sell capped");
        }

        double perUnit = sell * (1 - s.tax()) - buy;
        if (perUnit <= 0) return null;
        if (falling(p) != null) return null;

        double uBid = undercuts(st, true, p.bidOrders()), uAsk = undercuts(st, false, p.askOrders());
        double inFlow = p.instaSellsWeek() / HOURS_PER_WEEK * shareOnTop(uBid) / learned.buyFactor(p.id());
        double outFlow = p.instaBuysWeek() / HOURS_PER_WEEK * shareOnTop(uAsk) / learned.sellFactor(p.id());
        if (inFlow <= 0 || outFlow <= 0) return null;

        double target = s.effFillMinutes() / 60.0;
        long qty = (long) Math.floor(Math.min(Math.min(inFlow, outFlow) * target,
                Math.min(s.maxUnitsPerOrder, capital / buy)));
        if (qty < 1) return null;

        double buyH = qty / inFlow, sellH = qty / outFlow;
        // you only relist when you notice, at most about once per check, so roughly half the undercuts cost a relist
        double busy = s.clickMinutesPerFlip + s.relistMinutes * (uBid * buyH + uAsk * sellH) * 0.5;
        double cost = qty * buy;
        double vol = vol(st);
        double risk = (uncapped ? s.effRisk() * 0.5 : s.effRisk()) * 0.4 * vol * Math.sqrt(buyH + sellH) * cost;
        double profit = qty * perUnit - risk;
        double hours = buyH + sellH + busy / 60.0;
        double perHour = profit / hours;
        if (perHour < s.minProfitPerHour) return null;
        if (cost < s.effMinOrder() || profit < s.minFlipProfit) return null; // too small to be worth an order slot

        why.add(String.format("%s/unit after %.2f%% tax", Text.coins(perUnit), s.taxPercent));
        why.add(String.format("~%s sold instantly per hour, ~%s bought instantly",
                Text.coins(p.instaSellsWeek() / HOURS_PER_WEEK), Text.coins(p.instaBuysWeek() / HOURS_PER_WEEK)));
        why.add(String.format("Outbid ~%.0f/h, undercut ~%.0f/h%s", uBid, uAsk,
                st != null && st.minutes() >= 20 ? " (watched " + st.minutes() + " min)" : " (estimate, still watching)"));
        if (learned.buyFactor(p.id()) != 1 || learned.sellFactor(p.id()) != 1)
            why.add(String.format("Adjusted from your own fills (x%.2f buy, x%.2f sell)",
                    learned.buyFactor(p.id()), learned.sellFactor(p.id())));
        if (risk > 0.25 * qty * perUnit) warn.add("Swingy price (-" + Text.coins(risk) + " risk)");
        return new Flip(Flip.Kind.ORDER_FLIP, p.id(), name(p.id()), buy, sell, qty, cost, perUnit, profit, buyH, sellH,
                busy, perHour, risk, why, warn);
    }

    private static final int MAX_LOADS = 4;

    public Flip npcOrder(Market.Product p, double capital) {
        capital = Math.min(capital, s.itemCapCoins);
        Market.ItemInfo info = items == null ? null : items.get(p.id());
        if (info == null || info.npcSellPrice() <= 0) return null;
        double bid = p.topBid();
        if (bid <= 0) return null;
        double buy = round1(bid + 0.1);
        double perUnit = info.npcSellPrice() - buy;
        if (perUnit <= 0) return null;
        if (p.instaSellsWeek() * buy < s.minWeeklyCoins / 5) return null;

        List<String> why = new ArrayList<>(), warn = new ArrayList<>();
        History.Stats st = history == null ? null : history.stats(p.id(), STATS_WINDOW);
        double uBid = undercuts(st, true, p.bidOrders());
        double inFlow = p.instaSellsWeek() / HOURS_PER_WEEK * shareOnTop(uBid) / learned.buyFactor(p.id());
        if (inFlow <= 0) return null;
        double npcCap = s.npcCoinsLeftToday / info.npcSellPrice();
        // carrying it is the real cost: one inventory (27 slots) at a time
        long load = 27L * Math.max(1, info.stack());
        long qty = (long) Math.floor(Math.min(Math.min(inFlow * s.effFillMinutes() / 60.0, npcCap),
                Math.min(Math.min(s.maxUnitsPerOrder, load * MAX_LOADS), capital / buy)));
        if (qty < 1) return null;
        long loads = (qty + load - 1) / load;
        double buyH = qty / inFlow;
        double busy = s.clickMinutesPerFlip + s.npcTripMinutes * loads + s.relistMinutes * uBid * buyH * 0.5;
        double profit = qty * perUnit;
        double perHour = profit / (buyH + busy / 60.0);
        if (perHour < s.minProfitPerHour || profit < s.minProfitPerHour) return null;
        why.add(loads == 1 ? "One inventory to carry" : loads + " inventories to carry");
        why.add("NPC pays " + Text.price(info.npcSellPrice()) + ", buy order at " + Text.price(buy));
        why.add(String.format("Outbid ~%.0f/h", uBid));
        warn.add("Counts toward your daily NPC sell limit");
        return new Flip(Flip.Kind.NPC_ORDER, p.id(), name(p.id()), buy, info.npcSellPrice(), qty, qty * buy, perUnit,
                profit, buyH, 0, busy, perHour, 0, why, warn);
    }

    public Flip npcInstant(Market.Product p, double capital) {
        Market.ItemInfo info = items == null ? null : items.get(p.id());
        if (info == null || info.npcSellPrice() <= 0) return null;
        double npc = info.npcSellPrice();
        long qty = 0;
        double cost = 0;
        double coinsLeft = Math.min(capital, Double.MAX_VALUE);
        double npcLeft = s.npcCoinsLeftToday;
        for (Market.Level l : p.asks()) {
            if (l.price() >= npc) break;
            long take = l.amount();
            take = Math.min(take, (long) Math.floor(coinsLeft / l.price()));
            take = Math.min(take, (long) Math.floor(npcLeft / npc));
            take = Math.min(take, s.maxUnitsPerOrder - qty);
            if (take <= 0) break;
            qty += take;
            cost += take * l.price();
            coinsLeft -= take * l.price();
            npcLeft -= take * npc;
        }
        if (qty < 1) return null;
        double profit = qty * npc - cost;
        double busy = s.clickMinutesPerFlip;
        double perHour = profit / (busy / 60.0);
        if (profit < s.minProfitPerHour / 20) return null; // too small to bother
        List<String> why = new ArrayList<>(List.of("On sale below the NPC price right now: " + qty + " units"));
        return new Flip(Flip.Kind.NPC_INSTANT, p.id(), name(p.id()), cost / qty, npc, qty, cost, profit / qty, profit,
                0, 0, busy, perHour, 0, why, new ArrayList<>(List.of("Counts toward your daily NPC sell limit",
                "Gone as soon as someone else buys it")));
    }

    private static double vol(History.Stats st) {
        if (st == null || Double.isNaN(st.volatilityPerSqrtHour())) return DEFAULT_VOLATILITY;
        return Math.max(0.002, st.volatilityPerSqrtHour());
    }

    /** Pump / crash / manipulation checks. Returns false to drop the item entirely. */
    private boolean guard(History.Stats st, double bid, double ask, List<String> why, List<String> warn) {
        if (ask / bid > (uncapped ? s.spreadLimit() * 2 : s.spreadLimit())) return false; // dead or manipulated
        if (st == null || st.minutes() < 30) {
            if (ask / bid > 2) warn.add("Very wide gap, no history");
            return true;
        }
        if (!Double.isNaN(st.medianBid()) && bid > st.medianBid() * 1.25) return false;   // buy price pumped
        if (!Double.isNaN(st.medianAsk()) && ask < st.medianAsk() * 0.75) return false;   // crashing
        if (!Double.isNaN(st.medianBid()) && bid < st.medianBid() * 0.8) warn.add("Buy side falling");
        return true;
    }

    public Market market() { return market; }
}
