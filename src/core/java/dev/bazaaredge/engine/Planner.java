package dev.bazaaredge.engine;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Picks which flips to run at the same time, within three limits: your coins, your free order slots, and your
 * clicking time.
 *
 * Each flip uses some of each limit. A flip is worth picking when it earns a lot for the limits it uses up, so flips
 * are ranked by coins per hour divided by their share of those limits (a share of your purse + one slot of your
 * free slots + its share of your clicking time). The best one is picked, sized down to the coins left if needed,
 * and so on until a limit runs out.
 */
public final class Planner {

    public record Plan(List<Flip> picks, List<Flip> quickWins, double profitPerHour, double capitalUsed,
                       double busyShare, String limitedBy, Flip riskyOffer) {
        public Plan(List<Flip> picks, List<Flip> quickWins, double profitPerHour, double capitalUsed, double busyShare, String limitedBy) {
            this(picks, quickWins, profitPerHour, capitalUsed, busyShare, limitedBy, null);
        }
    }

    public static Plan plan(Finder finder, Settings s, int slotsFree, double purse, Set<String> alreadyOrdered) {
        List<Flip> quick = new ArrayList<>();
        List<Flip> picks = new ArrayList<>();
        if (slotsFree <= 0 || purse <= 0) return new Plan(picks, quick, 0, 0, 0, slotsFree <= 0 ? "order slots" : "coins");

        List<Flip> slotted = new ArrayList<>();
        for (Flip f : finder.all(purse)) {
            if (alreadyOrdered.contains(f.id())) continue;
            if (f.kind() == Flip.Kind.NPC_INSTANT) quick.add(f); else slotted.add(f);
        }
        quick.sort(Comparator.comparingDouble(Flip::profit).reversed());

        Set<String> used = new HashSet<>();
        double coins = purse, busy = 0, perHour = 0;
        String limit = "good flips (nothing else is worth it)";
        while (true) {
            if (picks.size() >= slotsFree) { limit = "order slots"; break; }
            if (coins < purse * 0.01) { limit = "coins"; break; }
            if (busy >= s.maxBusy - 0.02) { limit = "your clicking time"; break; }
            Flip best = null;
            double bestScore = 0;
            for (Flip f : slotted) {
                if (used.contains(f.id())) continue;
                Flip sized = f.cost() > coins ? resize(finder, f, coins) : f;
                if (sized == null || busy + sized.busyShare() > s.maxBusy) continue;
                double use = sized.cost() / purse + 1.0 / slotsFree + sized.busyShare() / s.maxBusy;
                double score = sized.profitPerHour() / use;
                if (score > bestScore) { bestScore = score; best = sized; }
            }
            if (best == null) break;
            picks.add(best);
            used.add(best.id());
            coins -= best.cost();
            busy += best.busyShare();
            perHour += best.profitPerHour();
        }
        picks.sort(Comparator.comparingDouble(Flip::profitPerHour).reversed()); // place the best earner first
        // a risky flip worth asking about: clearly better than the best safe pick, affordable, not already ordered
        double bar = Math.max(1_000_000, picks.isEmpty() ? 0 : picks.get(0).profitPerHour() * 1.5);
        Flip offer = null;
        for (Flip r : finder.risky()) {
            if (alreadyOrdered.contains(r.id()) || r.cost() > purse || r.profitPerHour() < bar) continue;
            if (offer == null || r.profitPerHour() > offer.profitPerHour()) offer = r;
        }
        return new Plan(picks, quick.subList(0, Math.min(5, quick.size())), perHour, purse - coins, busy, limit, offer);
    }

    private static Flip resize(Finder finder, Flip f, double coins) {
        Market.Product p = finder.market().products.get(f.id());
        if (p == null) return null;
        return switch (f.kind()) {
            case ORDER_FLIP -> finder.orderFlip(p, coins);
            case NPC_ORDER -> finder.npcOrder(p, coins);
            case NPC_INSTANT -> finder.npcInstant(p, coins);
        };
    }
}
