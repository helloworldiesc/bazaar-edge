import dev.bazaaredge.engine.Finder;
import dev.bazaaredge.engine.Flip;
import dev.bazaaredge.engine.History;
import dev.bazaaredge.engine.Market;
import dev.bazaaredge.engine.Planner;
import dev.bazaaredge.engine.Settings;
import dev.bazaaredge.engine.Text;

import java.util.HashSet;
import java.util.List;
import java.util.Map;

/**
 * Runs the flip engine on live bazaar data and prints what it would suggest.
 *   gradlew engine                        one snapshot, plans for 10m / 100m / 1b purses
 *   gradlew engine -Pargs="watch 10"      polls for 10 minutes first, so undercut counts come from real watching
 */
public class EngineCheck {
    public static void main(String[] args) throws Exception {
        int watchMinutes = args.length >= 2 && args[0].equals("watch") ? Integer.parseInt(args[1]) : 0;
        Map<String, Market.ItemInfo> items = Market.fetchItems();
        History history = new History();
        Market m = Market.fetch();
        history.add(m);
        System.out.printf("%d bazaar products, %d items with names; data from %ds ago%n",
                m.products.size(), items.size(), (System.currentTimeMillis() - m.lastUpdated) / 1000);
        long end = System.currentTimeMillis() + watchMinutes * 60_000L;
        while (System.currentTimeMillis() < end) {
            Thread.sleep(20_000);
            m = Market.fetch();
            history.add(m);
            System.out.printf("  watching: %d min of history%n", history.coveredMinutes());
        }

        // sanity: the API's naming is easy to get backwards; the top bid must be below the top ask
        int crossed = 0;
        for (Market.Product p : m.products.values())
            if (p.topBid() > 0 && p.topAsk() > 0 && p.topBid() > p.topAsk()) crossed++;
        System.out.println("products with top buy order above top sell offer (should be ~0): " + crossed);
        Market.Product d = m.products.get("ENCHANTED_DIAMOND");
        if (d != null) System.out.printf("ENCHANTED_DIAMOND: top buy order %s, top sell offer %s, %s insta-sold/week%n",
                Text.price(d.topBid()), Text.price(d.topAsk()), Text.coins(d.instaSellsWeek()));

        for (double pp : new double[]{50e6, 150e6, 350e6, 1e9}) for (boolean npc : new boolean[]{false, true}) {
            Settings s = new Settings();
            s.purse = pp;
            s.npcFlips = npc;
            Finder f = new Finder(s, m, history, items, null);
            Planner.Plan plan = Planner.plan(f, s, 14, s.purse, new HashSet<>());
            System.out.printf("%n=== NPC flips %s: %s/h expected with %s and 14 slots, %d of %d picks go to a shop%n", npc ? "on" : "off",
                    Text.coins(plan.profitPerHour()), Text.coins(pp), plan.picks().stream().filter(x -> x.kind() == Flip.Kind.NPC_ORDER).count(), plan.picks().size());
            if (npc && pp == 350e6) for (Flip x : f.all(s.purse)) if (x.kind() == Flip.Kind.NPC_ORDER && x.profitPerHour() > 1.2e6)
                System.out.printf("  %-28s x%-6d buy %-10s shop %-10s profit %-8s %s/h, busy %.1f min%n", x.name(), x.qty(), Text.price(x.buyPrice()), Text.price(x.sellPrice()),
                        Text.coins(x.profit()), Text.coins(x.profitPerHour()), x.busyMinutes());
        }
        for (double purse : new double[]{10e6, 100e6, 1e9}) {
            Settings s = new Settings();
            s.purse = purse;
            Finder f = new Finder(s, m, history, items, null);
            Planner.Plan plan = Planner.plan(f, s, s.orderSlots, purse, new HashSet<>());
            System.out.printf("%n=== purse %s: %s/h expected, %s in use, %.0f%% of your time clicking, limited by %s%n",
                    Text.coins(purse), Text.coins(plan.profitPerHour()), Text.coins(plan.capitalUsed()),
                    plan.busyShare() * 100, plan.limitedBy());
            print(plan.picks());
            if (plan.riskyOffer() != null) { System.out.println("  risky offer:"); print(java.util.List.of(plan.riskyOffer())); }
            if (!plan.quickWins().isEmpty()) {
                System.out.println("  quick wins (buy now, sell to NPC):");
                print(plan.quickWins());
            }
        }
    }

    static void print(List<Flip> flips) {
        for (Flip f : flips) {
            System.out.printf("  %-8s %-32s buy %-10s sell %-10s x%-7d cost %-7s +%-7s fill %s + %s  -> %s/h%n",
                    f.kind().tag, f.name(), Text.price(f.buyPrice()), Text.price(f.sellPrice()), f.qty(),
                    Text.coins(f.cost()), Text.coins(f.profit()), Text.minutes(f.buyHours()), Text.minutes(f.sellHours()),
                    Text.coins(f.profitPerHour()));
            for (String w : f.why()) System.out.println("           - " + w);
            for (String w : f.warnings()) System.out.println("           ! " + w);
        }
    }
}
