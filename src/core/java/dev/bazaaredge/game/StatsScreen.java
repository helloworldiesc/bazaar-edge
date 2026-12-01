package dev.bazaaredge.game;

import dev.bazaaredge.Poller;
import dev.bazaaredge.Store;
import dev.bazaaredge.Tracker;
import dev.bazaaredge.engine.Text;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Stats: your biggest earners, what lost money, where your coins are and where they went, and a history of every
 * buy and sale. Opened from the Stats button on the inventory card, the dashboard, or /bzedge stats.
 */
public final class StatsScreen extends Screen {
    private static final String[] TABS = {"Overview", "Earners", "Losses", "Money", "History", "Live"};
    private static final int BUY_COL = 0xFF5B93F0, SELL_COL = 0xFFC77B30, HELD_COL = 0xFFB07CF0;
    private static int tab = 0;                    // remembered between openings
    private static boolean earnersSession = false; // earners: this session, or all time
    private final Screen parent;
    private double scroll, shownScroll;
    private int maxScroll;
    private final Map<String, String> names = new HashMap<>(); // saved item key -> in-game name

    /** One line of a tab. kind: 0 row, 1 heading, 2 big number, 3 note, 4 the choice of how you show to others, 5 the leaderboard switch. */
    private record Row(int kind, String left, String mid, String right, int color, double bar, int barColor, Tracker.Entry sale) {
        Row(int kind, String left, String mid, String right, int color, double bar, int barColor) { this(kind, left, mid, right, color, bar, barColor, null); }
        /** A sale you can share: pointing at it shows a Share button. */
        static Row sold(String l, String m, String r, int c, Tracker.Entry e) { return new Row(0, l, m, r, c, 0, 0, e); }
        static Row head(String s) { return new Row(1, s, "", "", 0, 0, 0); }
        static Row board() { return new Row(5, "", "", "", 0, 0, 0); }
        static Row choice() { return new Row(4, "", "", "", 0, 0, 0); }
        static Row note(String s) { return new Row(3, s, "", "", 0, 0, 0); }
        static Row big(String label, String sub, String value, boolean negative) { return new Row(2, label, sub, value, negative ? -1 : 1, 0, 0); }
        static Row of(String l, String m, String r, int c) { return new Row(0, l, m, r, c, 0, 0); }
        static Row bar(String l, String m, String r, int c, double bar, int barColor) { return new Row(0, l, m, r, c, bar, barColor); }
    }

    public StatsScreen(Screen parent) {
        super(Component.literal("Bazaar Edge stats"));
        this.parent = parent;
    }

    /** Straight to the live flippers tab. */
    public static StatsScreen live(Screen parent) {
        tab = TABS.length - 1;
        return new StatsScreen(parent);
    }

    @Override
    protected void init() {
        if (tab == TABS.length - 1 && !Flippers.available()) tab = 0;
        names.clear();
        Poller.Snapshot s = Poller.snapshot();
        if (s != null) {
            for (String id : s.market().products.keySet()) {
                String n = s.finder().name(id);
                names.put("N:" + Poller.nameKey(n), n);
                names.put(id, n);
            }
        }
    }

    @Override
    public boolean isPauseScreen() { return false; }

    @Override
    public void onClose() { minecraft.gui.setScreen(parent); }

    @Override
    public boolean mouseScrolled(double mx, double my, double sx, double sy) {
        scroll = Math.max(0, Math.min(maxScroll, scroll - sy * 14));
        return true;
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor g, int mx, int my, float delta) {
        super.extractRenderState(g, mx, my, delta);
        Overlay.applyTheme();
        Theme t = Theme.current();
        Overlay.begin(this);
        int lh = font.lineHeight + 1;
        int w = Math.min(width - 16, 340), h = Math.min(height - 16, 260);
        int x = (width - w) / 2, y = (height - h) / 2;
        int r = t.radius();
        Overlay.panelBox(g, x, y, w, h);
        Glow.aura(g, x, y, w, h, t.accent(), 3, r);
        Hd.hairline(g, x + r, x + w - r, y + 0.5, (t.accent() & 0xFFFFFF) | 0xB0000000);

        int cx = x + 8, inner = w - 16, ty = y + 7;
        Theme.grad(g, font, "BAZAAR EDGE  STATS", cx, ty, Theme.titleStops(), 5200, 1f, true, 0);
        int bw = Theme.w(font, "Close") + 8;
        Overlay.button(g, font, x + w - 8 - bw, ty - 2, bw, lh + 2, "Close", t.grey(), mx, my, this::onClose);
        if (tab == 1) {
            String lbl = earnersSession ? "This session" : "All time";
            int lw = Theme.w(font, lbl) + 8;
            Overlay.button(g, font, x + w - 8 - bw - 4 - lw, ty - 2, lw, lh + 2, lbl, t.accent(), mx, my,
                    () -> { earnersSession = !earnersSession; scroll = shownScroll = 0; });
        }
        ty += lh + 6;

        // tabs
        int tabs = Flippers.available() ? TABS.length : TABS.length - 1, textW = 0;
        for (int i = 0; i < tabs; i++) textW += Theme.w(font, TABS[i]);
        int tabPad = Math.max(2, Math.min(10, (inner - textW - 3 * (tabs - 1)) / tabs)); // wide fonts still fit in one line
        int tx = cx;
        for (int i = 0; i < tabs; i++) {
            int tw = Theme.w(font, TABS[i]) + tabPad;
            final int idx = i;
            if (i == tab) {
                Hd.roundRect(g, tx, ty, tw, lh + 3, 3, (t.accent() & 0xFFFFFF) | 0x50000000);
                Hd.roundBorder(g, tx, ty, tw, lh + 3, 3, t.accent());
                Theme.txt(g, font, TABS[i], tx + tabPad / 2, ty + 2, t.white(), false);
            } else {
                Overlay.button(g, font, tx, ty, tw, lh + 3, TABS[i], t.grey(), mx, my, () -> { tab = idx; scroll = shownScroll = 0; });
            }
            tx += tw + 3;
        }
        ty += lh + 3 + 7;

        // the tab's rows, scrollable
        int top = ty, bottom = y + h - 7;
        List<Row> rows = switch (tab) {
            case 1 -> earners(t);
            case 2 -> losses(t);
            case 3 -> money(t);
            case 4 -> history(t);
            case 5 -> flippers(t);
            default -> overview(t);
        };
        int total = 0;
        for (Row row : rows) total += rowH(row, lh);
        maxScroll = Math.max(0, total - (bottom - top));
        scroll = Math.max(0, Math.min(maxScroll, scroll));
        shownScroll += (scroll - shownScroll) * 0.35;
        if (Math.abs(scroll - shownScroll) < 0.5) shownScroll = scroll;

        g.enableScissor(x + 2, top, x + w - 2, bottom);
        int ry = top - (int) Math.round(shownScroll);
        for (Row row : rows) {
            int rh = rowH(row, lh);
            if (ry + rh >= top && ry <= bottom) drawRow(g, t, row, cx, inner, ry, rh, lh, mx, my, top, bottom);
            ry += rh;
        }
        g.disableScissor();

        if (maxScroll > 0) {
            int trackH = bottom - top;
            double thumbH = Math.max(14, trackH * (double) trackH / (trackH + maxScroll));
            double thumbY = top + (trackH - thumbH) * (shownScroll / maxScroll);
            Hd.roundRect(g, x + w - 5, top, 2, trackH, 1, 0x18FFFFFF);
            Hd.roundRect(g, x + w - 5, thumbY, 2, thumbH, 1, (t.accent() & 0xFFFFFF) | 0xA0000000);
        }
    }

    private static int rowH(Row row, int lh) {
        return switch (row.kind()) {
            case 1 -> lh + 8;
            case 2 -> lh * 2 + 6;
            case 3 -> lh + 1;
            case 4, 5, 6 -> lh + 9;
            default -> lh + 3;
        };
    }

    private void drawRow(GuiGraphicsExtractor g, Theme t, Row row, int cx, int inner, int ry, int rh, int lh, int mx, int my, int top, int bottom) {
        switch (row.kind()) {
            case 1 -> {
                String s = row.left().toUpperCase(java.util.Locale.ROOT);
                Theme.txt(g, font, s, cx, ry + 5, t.dim(), false);
                Hd.hairline(g, cx + Theme.w(font, s) + 5, cx + inner, ry + 5 + lh / 2.0 - 0.5, (t.dim() & 0xFFFFFF) | 0x40000000);
            }
            case 2 -> {
                int[] stops = row.color() < 0 ? Theme.loss() : Theme.realised();
                Theme.grad(g, font, row.right(), cx, ry + 2, stops, 3600, 2f, true, 0);
                int vw = Theme.w(font, row.right()) * 2;
                Theme.txt(g, font, row.left(), cx + vw + 10, ry + 3, t.dim(), false);
                Theme.txt(g, font, Theme.fit(font, row.mid(), inner - vw - 10), cx + vw + 10, ry + 3 + lh, t.grey(), false);
            }
            case 3 -> Theme.txt(g, font, Theme.fit(font, row.left(), inner), cx, ry, t.grey(), false);
            case 6 -> {
                if (ry < top || ry + rh > bottom) return;
                boolean session = FlexScreen.sessionWorthIt(), all = FlexScreen.allTimeWorthIt();
                int bw = session && all ? (inner - 4) / 2 : inner, bx = cx;
                if (session) {
                    Overlay.button(g, font, bx, ry + 3, bw, lh + 3, "Share session", t.accent(), mx, my, () -> share(FlexScreen.session(this)));
                    bx += bw + 4;
                }
                if (all) Overlay.button(g, font, bx, ry + 3, bw, lh + 3, "Share all time", t.accent(), mx, my, () -> share(FlexScreen.allTime(this)));
            }
            case 5 -> {
                if (ry < top || ry + rh > bottom) return;
                boolean on = Store.prefs.leaderboard;
                int bw = (inner - 8) / 3;
                Overlay.button(g, font, cx, ry + 3, bw, lh + 3, on ? "Leave" : "Join", on ? t.grey() : t.good(), mx, my, () -> Flippers.setLeaderboard(!on));
            }
            case 4 -> {
                if (ry < top || ry + rh > bottom) return; // only when all of it shows, so no half-hidden button is clickable
                String[] modes = {"name", "anonymous", "off"}, labels = {"My name", "Anonymous", "Off"};
                int bw = (inner - 8) / 3;
                for (int i = 0; i < 3; i++) {
                    String mode = modes[i];
                    boolean chosen = Flippers.mode().equals(mode);
                    int bx = cx + i * (bw + 4);
                    if (chosen) Hd.roundRect(g, bx, ry + 3, bw, lh + 3, 3, (t.accent() & 0xFFFFFF) | 0x50000000);
                    Overlay.button(g, font, bx, ry + 3, bw, lh + 3, labels[i], chosen ? t.white() : t.grey(), mx, my, () -> Flippers.choose(mode));
                }
            }
            default -> {
                boolean hover = my >= ry && my < ry + rh && my >= top && my < bottom && mx >= cx - 3 && mx < cx + inner + 3;
                if (row.bar() > 0)
                    Hd.roundRect(g, cx - 3, ry - 1, Math.max(4, (inner + 6) * Math.min(1, row.bar())), rh - 1, 2, (row.barColor() & 0xFFFFFF) | 0x30000000);
                if (hover) Hd.roundRect(g, cx - 3, ry - 1, inner + 6, rh - 1, 2, 0x12FFFFFF);
                int rw = Theme.w(font, row.right());
                Theme.txt(g, font, row.right(), cx + inner - rw, ry + 1, row.color(), true);
                int midRight = cx + inner - Math.max(rw, 54) - 8;
                boolean share = row.sale() != null && hover && Flippers.available() && ry - 1 >= top && ry + rh <= bottom;
                int mw = share ? Theme.w(font, "Share") + 8 : row.mid().isEmpty() ? 0 : Theme.w(font, row.mid());
                if (share) Overlay.button(g, font, midRight - mw, ry - 1, mw, lh + 1, "Share", t.accent(), mx, my, () -> {
                    FlexScreen f = FlexScreen.sale(this, row.sale());
                    if (f != null) minecraft.gui.setScreen(f);
                });
                else if (mw > 0) Theme.txt(g, font, row.mid(), midRight - mw, ry + 1, t.grey(), false);
                int leftMax = (mw > 0 ? midRight - mw - 6 : cx + inner - rw - 8) - cx;
                Theme.txt(g, font, Theme.fit(font, row.left(), Math.max(20, leftMax)), cx, ry + 1, t.white(), false);
            }
        }
    }

    // ------------------------------------------------------------------ tabs

    private void share(FlexScreen f) { if (f != null) minecraft.gui.setScreen(f); }

    private List<Row> overview(Theme t) {
        List<Row> rows = new ArrayList<>();
        Tracker.Book b = Tracker.book();
        double sp = Tracker.sessionProfit(), hrs = Tracker.sessionHours(), all = Tracker.allTimeProfit();
        int flips = Tracker.sessionFlips();
        double[] f = Tracker.sessionFlow();
        rows.add(Row.big("FLIP PROFIT THIS SESSION", "Sold for, minus what those items cost, after tax", Overlay.signed(sp), sp < 0));
        if (FlexScreen.sessionWorthIt() || FlexScreen.allTimeWorthIt()) rows.add(new Row(6, "", "", "", 0, 0, 0, null));
        rows.add(Row.of("All time", b.flips + " flips", Overlay.signed(all), money(t, all)));
        double recent = Tracker.recentPerHour();
        rows.add(Row.of("Per hour", "last hour of sales", Double.isNaN(recent) ? "-" : Overlay.signed(recent) + "/h", Double.isNaN(recent) ? t.grey() : money(t, recent)));
        if (hrs >= 1) rows.add(Row.of("Session average", "per hour", Overlay.signed(sp / hrs) + "/h", money(t, sp)));
        rows.add(Row.of("Flips sold", "this session", String.valueOf(flips), t.white()));
        rows.add(Row.of("Average per flip", "this session", flips > 0 ? Overlay.signed(sp / flips) : "-", flips > 0 ? money(t, sp) : t.grey()));
        int wins = (int) f[4], lost = (int) f[5];
        if (wins + lost > 0) {
            int pct = (int) Math.round(100.0 * wins / (wins + lost));
            rows.add(Row.of("Flips that made money", wins + " of " + (wins + lost), pct + "%", pct >= 80 ? t.good() : pct >= 50 ? t.warn() : t.bad()));
        }
        Tracker.Entry bestS = null;
        Map<String, Double> byItem = new HashMap<>();
        for (Tracker.Entry e : Tracker.log()) {
            if (e.t < Tracker.sessionStart() || !"S".equals(e.kind)) continue;
            if (bestS == null || e.profit > bestS.profit) bestS = e;
            byItem.merge(e.name, e.profit, Double::sum);
        }
        if (bestS != null) rows.add(Row.of("Best flip this session", bestS.qty + "x " + bestS.name, Overlay.signed(bestS.profit), money(t, bestS.profit)));
        String topName = null;
        double topP = 0;
        for (Map.Entry<String, Double> e : byItem.entrySet()) if (topName == null || e.getValue() > topP) { topName = e.getKey(); topP = e.getValue(); }
        if (topName != null) rows.add(Row.of("Top earner this session", topName, Overlay.signed(topP), money(t, topP)));
        if (b.bestFlip > 0) rows.add(Row.of("Best flip ever", b.bestFlipName == null ? "" : b.bestFlipName, Overlay.signed(b.bestFlip), t.good()));
        double pend = Profit.pending();
        rows.add(Row.of("Pending", "if your open orders finished now", (Profit.pendingPartial() ? ">" : "") + Overlay.signed(pend),
                pend < 0 ? t.bad() : Theme.pending()[0]));
        double avg = Tracker.avgPlaceSeconds();
        rows.add(Row.of("Time to place an order", Tracker.bestPlaceSeconds() > 0 ? String.format("best %.1fs", Tracker.bestPlaceSeconds()) : "",
                Double.isNaN(avg) ? "-" : String.format("%.1fs", avg), t.white()));
        rows.add(Row.note("Profit only counts once items sell. Open orders are Pending until then."));
        return rows;
    }

    private List<Row> earners(Theme t) {
        List<Row> rows = new ArrayList<>();
        // name -> {profit, flips, units}
        Map<String, double[]> agg = new HashMap<>();
        if (earnersSession) {
            for (Tracker.Entry e : Tracker.log()) {
                if (e.t < Tracker.sessionStart() || !"S".equals(e.kind)) continue;
                double[] a = agg.computeIfAbsent(e.name, k -> new double[3]);
                a[0] += e.profit; a[1]++; a[2] += e.qty;
            }
        } else {
            for (Map.Entry<String, Tracker.ItemBook> e : Tracker.book().items.entrySet()) {
                Tracker.ItemBook ib = e.getValue();
                if (ib.flips == 0 && ib.profit == 0) continue;
                agg.put(nameFor(e.getKey(), ib), new double[]{ib.profit, ib.flips, ib.unitsSold});
            }
        }
        List<Map.Entry<String, double[]>> list = new ArrayList<>(agg.entrySet());
        list.sort((a, b) -> Double.compare(b.getValue()[0], a.getValue()[0]));
        double max = 0, sum = 0;
        for (Map.Entry<String, double[]> e : list) { max = Math.max(max, e.getValue()[0]); sum += e.getValue()[0]; }
        rows.add(Row.head((earnersSession ? "This session" : "All time") + ": " + list.size() + " items, " + Overlay.signed(sum)));
        if (list.isEmpty()) { rows.add(Row.note("No sold flips yet. They show up here as you claim the coins.")); return rows; }
        int rank = 1;
        for (Map.Entry<String, double[]> e : list) {
            double[] a = e.getValue();
            String each = a[1] > 0 ? "  " + Overlay.signed(a[0] / a[1]) + " each" : "";
            rows.add(Row.bar(rank++ + ". " + e.getKey(), "x" + (long) a[1] + each, Overlay.signed(a[0]), money(t, a[0]),
                    max > 0 && a[0] > 0 ? a[0] / max : 0, t.good()));
        }
        return rows;
    }

    private List<Row> losses(Theme t) {
        List<Row> rows = new ArrayList<>();
        double[] f = Tracker.sessionFlow();
        rows.add(Row.head("This session"));
        rows.add(Row.of("Flips sold at a loss", "", String.valueOf((int) f[5]), f[5] > 0 ? t.bad() : t.white()));
        rows.add(Row.of("Coins lost on them", "", f[6] > 0 ? "-" + Text.coins(f[6]) : "0", f[6] > 0 ? t.bad() : t.white()));
        rows.add(Row.of("Tax paid", "Hypixel's cut of each sale", "-" + Text.coins(f[2]), t.warn()));

        rows.add(Row.head("Losing flips"));
        List<Tracker.Entry> bad = new ArrayList<>();
        double worst = 0;
        for (Tracker.Entry e : Tracker.log()) if ("S".equals(e.kind) && e.profit < 0) { bad.add(e); worst = Math.max(worst, -e.profit); }
        if (bad.isEmpty()) rows.add(Row.note("None yet: every sold flip made money."));
        for (int i = bad.size() - 1, n = 0; i >= 0 && n < 100; i--, n++) {
            Tracker.Entry e = bad.get(i);
            rows.add(Row.bar(e.qty + "x " + e.name, ago(e.t), Overlay.signed(e.profit), t.bad(), worst > 0 ? -e.profit / worst : 0, t.bad()));
        }

        rows.add(Row.head("Open orders losing value now"));
        int under = 0;
        for (String[] p : Profit.breakdown()) {
            if (!p[1].startsWith("-")) continue;
            rows.add(Row.of(p[0], "at today's prices", p[1], t.bad()));
            under++;
        }
        if (under == 0) rows.add(Row.note("None: all open orders are in profit at today's prices."));

        rows.add(Row.head("Items that lost overall (all time)"));
        List<Map.Entry<String, Tracker.ItemBook>> neg = new ArrayList<>();
        for (Map.Entry<String, Tracker.ItemBook> e : Tracker.book().items.entrySet()) if (e.getValue().profit < 0) neg.add(e);
        neg.sort((a, b) -> Double.compare(a.getValue().profit, b.getValue().profit));
        if (neg.isEmpty()) rows.add(Row.note("None."));
        for (Map.Entry<String, Tracker.ItemBook> e : neg)
            rows.add(Row.of(nameFor(e.getKey(), e.getValue()), "x" + e.getValue().flips, Overlay.signed(e.getValue().profit), t.bad()));
        rows.add(Row.note("Cancelled orders refund in full, so cancelling never loses coins."));
        return rows;
    }

    private List<Row> money(Theme t) {
        List<Row> rows = new ArrayList<>();
        double tax = Store.settings.tax();
        double purse = Store.settings.purse, inBuys = 0, inSells = 0, held = 0;
        int nb = 0, ns = 0;
        Map<String, Long> listed = new HashMap<>();
        for (Orders.Order o : Orders.mine()) {
            if (Double.isNaN(o.price)) continue;
            if (o.side == Orders.Side.BUY) { inBuys += o.amount * o.price; nb++; }
            else { inSells += o.amount * o.price * (1 - tax); ns++; listed.merge(Poller.nameKey(o.name), o.amount, Long::sum); }
        }
        // bazaar items in your inventory, however you got them, at the best you could sell them for
        List<Stock.Item> stock = Stock.scan();
        for (Stock.Item it : stock) held += Math.max(it.instantValue(), it.offerValue());
        double worth = purse + inBuys + inSells + held;
        rows.add(Row.head("Your coins right now"));
        rows.add(Row.bar("Purse", "free to spend", Text.coins(purse), t.white(), worth > 0 ? purse / worth : 0, t.accent()));
        rows.add(Row.bar("In buy orders", nb + (nb == 1 ? " order" : " orders"), Text.coins(inBuys), t.white(), worth > 0 ? inBuys / worth : 0, BUY_COL));
        rows.add(Row.bar("In sell offers", ns + (ns == 1 ? " offer" : " offers") + ", after tax", Text.coins(inSells), t.white(),
                worth > 0 ? inSells / worth : 0, SELL_COL));
        rows.add(Row.bar("Items in inventory", "bazaar value", Text.coins(held), t.white(), worth > 0 ? held / worth : 0, HELD_COL));
        rows.add(Row.of("Total", "", Text.coins(worth), t.white()));
        if (!stock.isEmpty()) {
            rows.add(Row.head("Bazaar items in your inventory"));
            for (Stock.Item it : stock) {
                boolean offer = it.offerValue() > it.instantValue();
                String how = it.action() == Stock.Action.JUNK ? "junk" : offer
                        ? "offer, instantly " + Text.coins(it.instantValue()) : "sell instantly";
                rows.add(Row.bar(it.units() + "x " + it.name(), how, Text.coins(Math.max(it.instantValue(), it.offerValue())), t.white(),
                        held > 0 ? Math.max(it.instantValue(), it.offerValue()) / held : 0, HELD_COL));
            }
        }

        double[] f = Tracker.sessionFlow();
        rows.add(Row.head("This session: coins in and out"));
        rows.add(Row.of("Spent buying", "", "-" + Text.coins(f[3]), t.white()));
        rows.add(Row.of("Earned selling", "after tax", "+" + Text.coins(f[0] + f[7]), t.good()));
        rows.add(Row.of("Tax paid", "", "-" + Text.coins(f[2]), t.warn()));
        rows.add(Row.of("Flip profit", "sold minus what that cost", Overlay.signed(f[0] - f[1]), money(t, f[0] - f[1])));
        rows.add(Row.note("Spent minus earned isn't profit: what you bought is still to sell."));

        Tracker.Book b = Tracker.book();
        String since = b.statsSince > 0 ? " since " + DateTimeFormatter.ofPattern("d MMM").format(Instant.ofEpochMilli(b.statsSince).atZone(ZoneId.systemDefault())) : "";
        rows.add(Row.head("All time" + since));
        rows.add(Row.of("Sold for", "after tax", Text.coins(b.revenue), t.white()));
        rows.add(Row.of("What those items cost", "", "-" + Text.coins(b.spent), t.white()));
        rows.add(Row.of("Tax paid", "", "-" + Text.coins(b.taxPaid), t.warn()));
        rows.add(Row.of("Lost on bad flips", b.losses + " flips", b.lost > 0 ? "-" + Text.coins(b.lost) : "0", b.lost > 0 ? t.bad() : t.white()));
        if (b.untracked > 0) rows.add(Row.of("Sold, cost unknown", "bought before tracking: no profit counted", Text.coins(b.untracked), t.grey()));
        rows.add(Row.of("Flip profit", "every flip ever tracked", Overlay.signed(b.allTimeProfit), money(t, b.allTimeProfit)));
        return rows;
    }

    private List<Row> history(Theme t) {
        List<Row> rows = new ArrayList<>();
        List<Tracker.Entry> log = Tracker.log();
        rows.add(Row.head("Latest first: " + log.size() + " entries"));
        if (log.isEmpty()) { rows.add(Row.note("Nothing yet: buys and sales show up here as you claim them.")); return rows; }
        for (int i = log.size() - 1, n = 0; i >= 0 && n < 400; i--, n++) {
            Tracker.Entry e = log.get(i);
            switch (e.kind == null ? "" : e.kind) {
                case "S" -> rows.add(Row.sold("Sold " + e.qty + "x " + e.name, ago(e.t), Overlay.signed(e.profit), money(t, e.profit), e.profit >= 1 ? e : null));
                case "B" -> rows.add(Row.of("Bought " + e.qty + "x " + e.name, ago(e.t), "-" + Text.coins(e.coins), t.grey()));
                case "U" -> rows.add(Row.of("Sold " + e.qty + "x " + e.name, ago(e.t) + ", cost unknown", "+" + Text.coins(e.coins), t.grey()));
                default -> {}
            }
        }
        return rows;
    }

    private List<Row> flippers(Theme t) {
        List<Row> rows = new ArrayList<>();
        if (!Flippers.on()) {
            rows.add(Row.head("Live flippers"));
            notes(rows, "See who else is flipping with Bazaar Edge right now.");
            notes(rows, Flippers.explain());
            rows.add(Row.head("Show me to others as"));
            rows.add(Row.choice());
            notes(rows, "Shared while you flip: session profit, coins per hour, flips, pending and minutes. Never your items or orders.");
            return rows;
        }
        Flippers.wanted();
        dev.bazaaredge.engine.Live.Board b = Flippers.board();
        if (b == null) notes(rows, Flippers.failed() ? "Can't reach the server right now. It keeps trying." : "Loading");
        else {
            rows.add(Row.big(b.live() + (b.live() == 1 ? " FLIPPER LIVE" : " FLIPPERS LIVE"), "Coins per hour, all together",
                    b.live() == 0 ? "0" : Overlay.signed(b.perHour()) + "/h", b.perHour() < 0));
            if (b.flippers().isEmpty()) notes(rows, Session.active() ? "Nobody yet. You show up within 15 seconds." : "Nobody right now. /flip puts you on the list.");
            double max = 0;
            for (dev.bazaaredge.engine.Live.Flipper f : b.flippers()) if (!Double.isNaN(f.perHour())) max = Math.max(max, f.perHour());
            int rank = 1;
            for (dev.bazaaredge.engine.Live.Flipper f : b.flippers()) {
                boolean rated = !Double.isNaN(f.perHour());
                rows.add(Row.bar(rank++ + ". " + f.shownName(), f.minutes() < 60 ? f.minutes() + "m in" : f.minutes() / 60 + "h " + f.minutes() % 60 + "m in",
                        rated ? Overlay.signed(f.perHour()) + "/h" : "just started", rated ? money(t, f.perHour()) : t.grey(),
                        rated && max > 0 && f.perHour() > 0 ? f.perHour() / max : 0, f.you() ? t.accent() : t.good()));
                notes(rows, Overlay.signed(f.profit()) + " profit, " + f.flips() + (f.flips() == 1 ? " flip, " : " flips, ")
                        + Overlay.signed(f.pending()) + " pending");
            }
            if (b.live() > 1) {
                rows.add(Row.head("All together"));
                rows.add(Row.of("Session profit", "", Overlay.signed(b.profit()), money(t, b.profit())));
                rows.add(Row.of("Pending", "if open orders finished now", Overlay.signed(b.pending()), b.pending() < 0 ? t.bad() : Theme.pending()[0]));
                rows.add(Row.of("Flips sold", "", String.valueOf(b.flips()), t.white()));
            }
        }
        rows.add(Row.head("Show me to others as"));
        rows.add(Row.choice());
        notes(rows, Flippers.explain());
        rows.add(Row.head("Discord leaderboard"));
        rows.add(Row.board());
        notes(rows, !Store.prefs.leaderboard ? "Join to have your name, profit and flips added up each week and shown on the Discord."
                : Flippers.onLeaderboard() ? "You're on it while you flip. Leaving deletes your totals."
                : "Joined, but it only counts while others see your name. Choose My name above.");
        return rows;
    }

    /** A note over as many lines as it needs. */
    private void notes(List<Row> rows, String text) {
        int max = Math.min(width - 16, 340) - 16;
        StringBuilder line = new StringBuilder();
        for (String word : text.split(" ")) {
            if (line.length() > 0 && Theme.w(font, line + " " + word) > max) { rows.add(Row.note(line.toString())); line.setLength(0); }
            if (line.length() > 0) line.append(' ');
            line.append(word);
        }
        if (line.length() > 0) rows.add(Row.note(line.toString()));
    }

    // ------------------------------------------------------------------ helpers

    private String nameFor(String key, Tracker.ItemBook ib) {
        if (ib.name != null && !ib.name.isBlank()) return ib.name;
        String n = names.get(key);
        if (n != null) return n;
        return key.startsWith("N:") ? key.substring(2) : key;
    }

    private static int money(Theme t, double v) { return v < 0 ? t.bad() : v > 0 ? t.good() : t.white(); }

    private static String ago(long at) {
        long s = Math.max(0, (System.currentTimeMillis() - at) / 1000);
        if (s < 60) return "just now";
        if (s < 3600) return s / 60 + "m ago";
        if (s < 86400) return s / 3600 + "h ago";
        return s / 86400 + "d ago";
    }
}
