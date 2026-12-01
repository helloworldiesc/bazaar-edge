package dev.bazaaredge.game;

import com.google.gson.JsonObject;
import dev.bazaaredge.Tracker;
import dev.bazaaredge.engine.Live;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;

import java.util.ArrayList;
import java.util.List;

/** Shows exactly what would be posted to the Discord, and posts it only when you press the button. */
public final class FlexScreen extends Screen {
    private final Screen parent;
    private final String headline, detail;
    private final JsonObject win;
    private volatile String status = "";
    private volatile int state; // 0 ready, 1 posting, 2 posted, 3 failed

    private FlexScreen(Screen parent, String headline, String detail, JsonObject win) {
        super(Component.literal("Share a win"));
        this.parent = parent;
        this.headline = headline;
        this.detail = detail;
        this.win = win;
    }

    /** One sale worth sharing, or null. */
    public static FlexScreen sale(Screen parent, Tracker.Entry e) {
        String item = e.name == null ? "" : e.name.replaceAll("[^A-Za-z0-9 '+.:\\-]", "").trim();
        if (!"S".equals(e.kind) || e.profit < 1 || e.qty < 1 || item.length() < 2 || item.length() > 48) return null;
        JsonObject o = new JsonObject();
        o.addProperty("kind", "sale");
        o.addProperty("item", item);
        o.addProperty("qty", e.qty);
        o.addProperty("profit", e.profit);
        return new FlexScreen(parent, Overlay.signed(e.profit) + " on one flip", "Sold " + e.qty + "x " + item, o);
    }

    /** This session so far, or null when there's nothing to share. */
    public static FlexScreen session(Screen parent) {
        double profit = Tracker.sessionProfit(), rate = Tracker.recentPerHour();
        int flips = Tracker.sessionFlips(), minutes = Math.max(1, (int) (Tracker.sessionHours() * 60));
        if (profit < 1 || flips < 1) return null;
        JsonObject o = new JsonObject();
        o.addProperty("kind", "session");
        o.addProperty("profit", profit);
        o.addProperty("flips", flips);
        o.addProperty("minutes", minutes);
        if (!Double.isNaN(rate)) o.addProperty("perHour", rate);
        String time = minutes < 60 ? minutes + "m" : minutes / 60 + "h " + minutes % 60 + "m";
        return new FlexScreen(parent, Overlay.signed(profit) + " this session",
                flips + (flips == 1 ? " flip in " : " flips in ") + time + (Double.isNaN(rate) ? "" : ", " + Overlay.signed(rate) + "/h"), o);
    }

    /** Everything since you started, or null when there's nothing to share. */
    public static FlexScreen allTime(Screen parent) {
        Tracker.Book b = Tracker.book();
        if (!allTimeWorthIt()) return null;
        JsonObject o = new JsonObject();
        o.addProperty("kind", "alltime");
        o.addProperty("profit", b.allTimeProfit);
        o.addProperty("flips", b.flips);
        String detail = b.flips + (b.flips == 1 ? " flip" : " flips");
        String item = b.bestFlipName == null ? "" : b.bestFlipName.replaceAll("[^A-Za-z0-9 '+.:\\-]", "").trim();
        if (b.bestFlip >= 1 && item.length() >= 2 && item.length() <= 48) {
            o.addProperty("best", b.bestFlip);
            o.addProperty("bestItem", item);
            detail += ", best " + Overlay.signed(b.bestFlip) + " (" + item + ")";
        }
        // the item that made the most
        Tracker.ItemBook top = null;
        for (Tracker.ItemBook i : b.items.values()) if (i.name != null && (top == null || i.profit > top.profit)) top = i;
        String topItem = top == null ? "" : top.name.replaceAll("[^A-Za-z0-9 '+.:\\-]", "").trim();
        if (top != null && top.profit >= 1 && topItem.length() >= 2 && topItem.length() <= 48) {
            o.addProperty("top", top.profit);
            o.addProperty("topItem", topItem);
            detail += ", top earner " + topItem + " (" + Overlay.signed(top.profit) + ")";
        }
        return new FlexScreen(parent, Overlay.signed(b.allTimeProfit) + " all time", detail, o);
    }

    public static boolean allTimeWorthIt() { return Flippers.available() && Tracker.allTimeProfit() >= 1 && Tracker.book().flips >= 1; }

    public static boolean sessionWorthIt() { return Flippers.available() && Tracker.sessionProfit() >= 1 && Tracker.sessionFlips() >= 1; }

    private void post() {
        if (state == 1 || state == 2) return;
        state = 1;
        status = "Posting";
        send(true);
    }

    private void send(boolean mayRetry) {
        Account.pass().thenCompose(pass -> {
            JsonObject o = win.deepCopy();
            o.addProperty("pass", pass);
            return Live.post(Flippers.server("/flex"), o);
        }).whenComplete((ok, err) -> {
            if (err == null) { status = "Posted to the Discord"; state = 2; return; }
            Live.Refused r = Live.refused(err);
            if (r != null && r.status == 401 && mayRetry) { Account.expired(); send(false); return; } // the pass ran out: sign in once more
            status = r != null ? r.getMessage() : "Can't reach the server right now.";
            state = 3;
        });
    }

    @Override
    public boolean isPauseScreen() { return false; }

    @Override
    public void onClose() { minecraft.gui.setScreen(parent); }

    @Override
    public void extractRenderState(GuiGraphicsExtractor g, int mx, int my, float delta) {
        super.extractRenderState(g, mx, my, delta);
        Overlay.applyTheme();
        Theme t = Theme.current();
        Overlay.begin(this);
        int lh = font.lineHeight + 1, pad = 8;
        int w = Math.min(width - 16, 260), inner = w - pad * 2;
        String name = Minecraft.getInstance().getUser().getName();
        List<FormattedCharSequence> head = font.split(Theme.c(headline), inner - 16), det = font.split(Theme.c(detail), inner - 16);
        List<FormattedCharSequence> note = font.split(Theme.c("Posts to the Bazaar Edge Discord under your Minecraft name. The server checks the account is yours."), inner);
        List<FormattedCharSequence> stat = font.split(Theme.c(status), inner);
        int box = 6 + lh + head.size() * lh + det.size() * lh + 5;
        int h = pad + lh + 6 + box + 6 + note.size() * lh + 4 + Math.max(1, stat.size()) * lh + 5 + lh + 4 + pad;
        int x = (width - w) / 2, y = Math.max(4, (height - h) / 2), r = t.radius();
        Overlay.panelBox(g, x, y, w, h);
        Glow.aura(g, x, y, w, h, t.accent(), 3, r);
        Hd.hairline(g, x + r, x + w - r, y + 0.5, (t.accent() & 0xFFFFFF) | 0xB0000000);
        int cx = x + pad, ty = y + pad;
        Theme.grad(g, font, "SHARE A WIN", cx, ty, Theme.titleStops(), 5200, 1f, true, 0);
        ty += lh + 6;
        int ir = Math.max(1, r - 1);
        Hd.roundRect(g, cx, ty, inner, box, ir, t.light() ? 0x14000000 : 0x18FFFFFF);
        Hd.roundRect(g, cx, ty + 1, 2, box - 2, 1, t.good());
        int by = ty + 6;
        Theme.txt(g, font, Theme.fit(font, name, inner - 16), cx + 9, by, t.grey(), false);
        by += lh;
        for (FormattedCharSequence s : head) { Theme.txt(g, font, s, cx + 9, by, t.good(), true); by += lh; }
        for (FormattedCharSequence s : det) { Theme.txt(g, font, s, cx + 9, by, t.white(), false); by += lh; }
        ty += box + 6;
        for (FormattedCharSequence s : note) { Theme.txt(g, font, s, cx, ty, t.dim(), false); ty += lh; }
        ty += 4;
        int sy = ty;
        for (FormattedCharSequence s : stat) { Theme.txt(g, font, s, cx, sy, state == 3 ? t.bad() : state == 2 ? t.good() : t.grey(), false); sy += lh; }
        ty += Math.max(1, stat.size()) * lh + 5;
        if (state == 0 || state == 3) {
            int bw = (inner - 6) / 2;
            Overlay.button(g, font, cx, ty, bw, lh + 4, state == 3 ? "Try again" : "Post it", t.good(), mx, my, this::post);
            Overlay.button(g, font, cx + bw + 6, ty, bw, lh + 4, "Cancel", t.grey(), mx, my, this::onClose);
        } else Overlay.button(g, font, cx, ty, inner, lh + 4, "Close", t.grey(), mx, my, this::onClose);
    }
}
