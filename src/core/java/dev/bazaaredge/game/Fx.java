package dev.bazaaredge.game;

import dev.bazaaredge.Store;
import dev.bazaaredge.engine.Text;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.sounds.SoundEvents;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * Popups and sounds: profit when a flip sells (bigger profit, bigger and louder popup; rainbow past your threshold),
 * plus small notices for fills, streaks and personal bests.
 */
public final class Fx {

    /** ax/ay: where it rises from (screen coords), NaN for the default spot near the top of the screen. */
    private record Popup(String main, String sub, int tier, long start, long life, float[] sparkAngles, float ax, float ay) {}

    // where you last clicked in a bazaar menu: a sale you just claimed pops up from that slot
    private static float clickX = Float.NaN, clickY = Float.NaN;
    private static long clickAt = 0;

    public static void clicked(double x, double y) {
        clickX = (float) x;
        clickY = (float) y;
        clickAt = System.currentTimeMillis();
    }

    private static boolean anchorFresh() {
        return System.currentTimeMillis() - clickAt < 4000 && Minecraft.getInstance().gui.screen() != null;
    }

    private static final List<Popup> active = new ArrayList<>();
    private static final Random RNG = new Random();
    private static int streak = 0;

    // tier colours: loss, small, medium, big (rainbow is drawn per letter)
    private static final int LOSS = 0xFF6B6B, SMALL = 0x9BE8A6, MEDIUM = 0x5CF07A, BIG = 0xFFD24A, INFO = 0x9FD0FF;

    public static int streak() { return streak; }

    /** A flip sold. */
    public static void profit(String item, long units, double profit, boolean newBest) {
        if (profit > 0) streak++; else streak = 0;
        if (!Store.prefs.popups) return;
        int tier = profit < 0 ? 0 : profit < 100_000 ? 1 : profit < 1_000_000 ? 2 : profit < Store.prefs.rainbowFrom ? 3 : 4;
        String main = (profit >= 0 ? "+" : "") + Text.coins(profit);
        StringBuilder sub = new StringBuilder(item).append(" x").append(units);
        if (streak >= 2) sub.append("  streak ").append(streak);
        if (newBest) sub.append("  NEW BEST");
        long life = tier >= 4 ? 4800 : tier == 3 ? 3800 : 3000;
        float[] sparks = new float[tier >= 3 ? 18 : 0];
        for (int i = 0; i < sparks.length; i++) sparks[i] = (float) (RNG.nextFloat() * Math.PI * 2);
        boolean anchored = anchorFresh();
        Flair.rain(tier, Minecraft.getInstance().getWindow().getGuiScaledWidth());
        add(new Popup(main, sub.toString(), tier, System.currentTimeMillis(), life, sparks,
                anchored ? clickX : Float.NaN, anchored ? clickY : Float.NaN));
        sound(tier);
    }

    private record Burst(float x, float y, long start, int color) {}
    private static final List<Burst> bursts = new ArrayList<>();

    /** A claim bubble popping: a ring and a spray of coins where you clicked. */
    public static synchronized void burst(int color) {
        if (!Store.prefs.popups || Float.isNaN(clickX) || System.currentTimeMillis() - clickAt > 4000) return;
        bursts.add(new Burst(clickX, clickY, System.currentTimeMillis(), color));
    }

    private static void drawBursts(GuiGraphicsExtractor g, long now) {
        bursts.removeIf(b -> now - b.start() > 700);
        for (Burst b : bursts) {
            float t = (now - b.start()) / 700f, e = easeOut(t);
            int a = (int) (255 * (1 - t));
            double r = 4 + e * 16;
            Hd.roundBorder(g, b.x() - r, b.y() - r, r * 2, r * 2, r, (a << 24) | (b.color() & 0xFFFFFF));
            for (int i = 0; i < 10; i++) {
                double ang = i * Math.PI * 2 / 10 + 0.3;
                double d = e * 20, cx = b.x() + Math.cos(ang) * d, cy = b.y() + Math.sin(ang) * d - e * 6;
                Hd.roundRect(g, cx - 1.25, cy - 1.25, 2.5, 2.5, 1.25, (a << 24) | 0xFFD24A);
            }
        }
    }

    /** A sample sale for the settings screen: shows the popup (and rain) without touching your streak. */
    public static void sample() {
        int s = streak;
        profit("Sample Item", 64, 2_345_678, false);
        streak = s;
    }

    /** A small notice: order filled, fastest order, and so on. */
    public static void info(String text) {
        if (!Store.prefs.popups) return;
        add(new Popup(text, null, -1, System.currentTimeMillis(), 2200, new float[0], Float.NaN, Float.NaN));
        if (Store.prefs.sounds) play(SoundEvents.EXPERIENCE_ORB_PICKUP, 1.8f, 0.25f);
    }

    private static synchronized void add(Popup p) {
        active.add(0, p);
        while (active.size() > 4) active.remove(active.size() - 1);
    }

    private static void sound(int tier) {
        if (!Store.prefs.sounds) return;
        switch (tier) {
            case 1 -> play(SoundEvents.EXPERIENCE_ORB_PICKUP, 1.2f, 0.5f);
            case 2 -> { play(SoundEvents.EXPERIENCE_ORB_PICKUP, 1.5f, 0.6f); play(SoundEvents.AMETHYST_BLOCK_CHIME, 1.2f, 0.8f); }
            case 3 -> { play(SoundEvents.PLAYER_LEVELUP, 1.3f, 0.5f); play(SoundEvents.AMETHYST_BLOCK_CHIME, 1.5f, 0.8f); }
            case 4 -> { play(SoundEvents.PLAYER_LEVELUP, 0.9f, 0.7f); play(SoundEvents.AMETHYST_BLOCK_CHIME, 2.0f, 1.0f); }
            default -> {}
        }
    }

    private static void play(net.minecraft.sounds.SoundEvent e, float pitch, float volume) {
        Minecraft.getInstance().getSoundManager().play(SimpleSoundInstance.forUI(e, pitch, volume));
    }

    // ------------------------------------------------------------------ drawing

    // boxes drawn this frame (panel, cards, claim bubbles, callout) that popups must not cover
    private static final List<float[]> keepOut = new ArrayList<>();

    /** Marks a box popups should stay clear of this frame. */
    public static synchronized void avoid(double x, double y, double w, double h) {
        if (keepOut.size() < 64) keepOut.add(new float[]{(float) x, (float) y, (float) (x + w), (float) (y + h)});
    }

    /**
     * Where a popup box goes so it covers none of this frame's boxes: the smallest move (down, up, right or left)
     * that clears each one in its way, staying on screen. Returns {left, top}.
     */
    private static float[] clear(float l, float t, float w, float h, List<float[]> boxes, int sw, int sh) {
        final float gap = 4;
        for (int iter = 0; iter < 8; iter++) {
            float[] hit = null;
            for (float[] r : boxes)
                if (l < r[2] + gap && l + w > r[0] - gap && t < r[3] + gap && t + h > r[1] - gap) { hit = r; break; }
            if (hit == null) break;
            float[][] options = {{l, hit[3] + gap}, {l, hit[1] - gap - h}, {hit[2] + gap, t}, {hit[0] - gap - w, t}};
            float[] best = null;
            float bestD = Float.MAX_VALUE;
            for (float[] o : options) {
                if (o[0] < 2 || o[1] < 2 || o[0] + w > sw - 2 || o[1] + h > sh - 2) continue;
                float d = Math.abs(o[0] - l) + Math.abs(o[1] - t);
                if (d < bestD) { bestD = d; best = o; }
            }
            if (best == null) break; // nowhere clear on screen: leave it where it was
            l = best[0];
            t = best[1];
        }
        return new float[]{l, t};
    }

    public static synchronized void draw(GuiGraphicsExtractor g, int sw, int sh) {
        long now = System.currentTimeMillis();
        List<float[]> avoidBoxes = new ArrayList<>(keepOut);
        keepOut.clear();
        if (!bursts.isEmpty()) drawBursts(g, now);
        Flair.drawRain(g, sw, sh);
        Flair.drawPops(g);
        if (active.isEmpty()) return;
        active.removeIf(p -> now - p.start() > p.life());
        Font font = Minecraft.getInstance().font;
        g.nextStratum();
        float y = sh * (float) Store.prefs.popupY;
        for (Popup p : active) {
            boolean anchored = !Float.isNaN(p.ax());
            float a = now - p.start();
            float t = a / p.life();
            float fade = a > p.life() - 600 ? Math.max(0, (p.life() - a) / 600f) : 1f;
            float pop = easeOutBack(Math.min(1f, a / 240f));
            float base = (switch (p.tier()) { case -1 -> 1.0f; case 0, 1 -> 1.25f; case 2 -> 1.5f; case 3 -> 1.9f; default -> 2.4f; })
                    * (float) Store.prefs.popupScale;
            if (Theme.fontId().equals("minecraft")) {
                // the pixel font only stays sharp at whole screen-pixel sizes: round to one
                int gsc = Math.max(1, Minecraft.getInstance().getWindow().getGuiScale());
                base = Math.max(1, Math.round(base * gsc)) / (float) gsc;
            }
            float scale = base * pop;
            float rise = t * (anchored ? 26f : 12f);
            float shake = p.tier() >= 4 && a < 600 ? (float) Math.sin(a / 18.0) * (1 - a / 600f) * 2f : 0;
            int textW = Theme.w(font, p.main());
            int subW = p.sub() == null ? 0 : Theme.w(font, p.sub());
            boolean gold = Flair.goldPopups() && p.tier() >= 1;
            float coinW = gold ? font.lineHeight * scale : 0, coinGap = gold ? 3 : 0;
            float bw = Math.max(textW * scale + coinW + coinGap, subW) + 12, bh = font.lineHeight * scale + 6 + (p.sub() != null ? font.lineHeight + 2 : 0);
            float cx, cy;
            if (anchored) {
                cx = Math.max(bw / 2 + 2, Math.min(sw - bw / 2 - 2, p.ax())) + shake;
                cy = Math.max(4, p.ay() - bh - 6 - rise);
            } else {
                cx = sw * (float) Store.prefs.popupX + shake;
                cy = y - rise;
            }
            // never on top of the panel, a card, a claim bubble or the next-step label
            float[] at = clear(cx - bw / 2, cy - 3, bw, bh, avoidBoxes, sw, sh);
            cx = at[0] + bw / 2;
            cy = at[1] + 3;
            int alpha = Math.max(5, (int) (fade * 255));
            int bgA = (int) (fade * (p.tier() >= 3 ? 0xB0 : 0x90));
            Hd.roundRect(g, cx - bw / 2, cy - 3, bw, bh, 4, (bgA << 24) | 0x1C1C26, (bgA << 24) | 0x0E0E14);
            int edgeC = p.tier() >= 4 ? rainbow(now, 0) : p.tier() == 3 ? BIG : p.tier() == 2 ? MEDIUM : p.tier() < 0 ? INFO : SMALL;
            if (gold) edgeC = p.tier() >= 4 ? rainbow(now, 0) : 0xE2B23C;
            Hd.roundBorder(g, cx - bw / 2, cy - 3, bw, bh, 4, ((int) (fade * 0x70) << 24) | edgeC);
            if (!Theme.effects().equals("off") && p.tier() >= 2)
                Hd.glow(g, cx - bw / 2, cy - 3, bw, bh, 3 + p.tier(), 4, edgeC, (int) (fade * 0x40));

            // sparks for big ones
            if (p.sparkAngles().length > 0 && a < 1400) {
                float d = easeOut(Math.min(1f, a / 1400f)) * (22 + 14 * (p.tier() - 3)) * (float) Store.prefs.popupScale;
                int sparkA = (int) (255 * (1 - a / 1400f));
                for (int i = 0; i < p.sparkAngles().length; i++) {
                    float ang = p.sparkAngles()[i];
                    int sx = (int) (cx + Math.cos(ang) * d * 1.6f), sy = (int) (cy + font.lineHeight * scale / 2 + Math.sin(ang) * d);
                    int c = p.tier() >= 4 ? rainbow(now, i * 0.11f) : BIG;
                    g.fill(sx, sy, sx + 2, sy + 2, (sparkA << 24) | c);
                }
            }

            // the number, with a haze of its colour behind it
            if (!Theme.effects().equals("off") && p.tier() >= 1) {
                int hz = p.tier() >= 4 ? rainbow(now, 0) : (switch (p.tier()) { case 1 -> SMALL; case 2 -> MEDIUM; default -> BIG; });
                float hh = font.lineHeight * scale;
                Hd.haze(g, cx - (textW * scale - coinW - coinGap) / 2f + hh * 0.15, cy + hh * 0.2, Math.max(1, textW * scale - hh * 0.3), hh * 0.55,
                        3 + 2 * scale, hz, (int) (fade * (Theme.effects().equals("full") ? 0x60 : 0x3C)));
            }
            float textX = cx - (textW * scale + coinW + coinGap) / 2f + coinW + coinGap;
            if (gold) {
                double cd = font.lineHeight * scale;
                Flair.coin(g, textX - coinGap - cd / 2, cy + cd / 2 - 0.5, cd, Glow.animations() ? a / 140.0 : 0, alpha);
                // a few twinkles around the box
                if (Glow.animations() && p.tier() >= 2) for (int i = 0; i < 4; i++) {
                    double ph = ((now + i * 370) % 1500) / 1500.0, k = Math.sin(Math.PI * ph);
                    double tx = cx - bw / 2 + ((i * 0.31 + 0.12) % 1) * bw, ty = cy - 3 + (i % 2 == 0 ? -2 : bh + 1);
                    int ta = (int) (fade * 220 * k);
                    Hd.roundRect(g, tx - 2 * k, ty - 0.5, 4 * k, 1, 0.5, (ta << 24) | 0xFFF3B0);
                    Hd.roundRect(g, tx - 0.5, ty - 2 * k, 1, 4 * k, 0.5, (ta << 24) | 0xFFF3B0);
                }
            }
            g.pose().pushMatrix();
            g.pose().translate(textX, cy);
            g.pose().scale(scale, scale);
            int tierColor = switch (p.tier()) { case -1 -> INFO; case 0 -> LOSS; case 1 -> SMALL; case 2 -> MEDIUM; case 3 -> BIG; default -> rainbow(now, 0); };
            if (gold && p.tier() < 4) tierColor = 0xF2C14E;
            // one crisp piece of text, a colour per letter (a sheen, or rainbow for the biggest)
            int n = Math.max(1, p.main().length());
            int[] cols = new int[p.main().length()];
            int[] stops = gold && p.tier() < 4 ? new int[]{0xFFE2A82C, 0xFFFFF0B0, 0xFFE2A82C}
                    : new int[]{0xFF000000 | tierColor, Glow.mix(0xFF000000 | tierColor, 0xFFFFFFFF, 0.45f), 0xFF000000 | tierColor};
            double ph = Theme.phase(1800);
            for (int i = 0; i < p.main().length(); i++) {
                if (p.tier() >= 4) cols[i] = rainbow(now, i * 0.09f);
                else cols[i] = Theme.effects().equals("off") ? tierColor : Theme.sample(stops, (i + 0.5) / n * 0.6 - ph) & 0xFFFFFF;
            }
            g.text(font, Theme.colored(p.main(), cols, scale), 0, 0, (alpha << 24) | 0xFFFFFF, false);
            g.pose().popMatrix();

            if (p.sub() != null) {
                Theme.txt(g, font, p.sub(), (int) (cx - subW / 2f), (int) (cy + font.lineHeight * scale + 1), (alpha << 24) | 0xC8C8D4, true);
            }
            if (!anchored) y = cy + rise + bh + 4; // the next one stacks under this one, wherever it ended up
        }
    }

    private static int rainbow(long now, float offset) {
        float h = ((now % 2400) / 2400f + offset) % 1f;
        return java.awt.Color.HSBtoRGB(h, 0.65f, 1f) & 0xFFFFFF;
    }

    private static float easeOutBack(float x) {
        float c1 = 1.70158f, c3 = c1 + 1;
        return 1 + c3 * (float) Math.pow(x - 1, 3) + c1 * (float) Math.pow(x - 1, 2);
    }

    private static float easeOut(float x) { return 1 - (1 - x) * (1 - x); }

    public static void setStreak(int s) { streak = s; }
}
