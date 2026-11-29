package dev.bazaaredge.game;

import com.mojang.blaze3d.platform.NativeImage;
import dev.bazaaredge.Poller;
import dev.bazaaredge.Store;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.RenderPipelines;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

/**
 * Optional extras, all off unless turned on in Settings > Flair: money rain on profits, gold popups with a spinning
 * coin, soap-bubble claim bubbles that pop into coins, and a gentleman with a monocle who tells you the next step.
 * Every sprite here is drawn by this code (no outside art) once per size, at the screen's real pixel size, and reused.
 */
public final class Flair {
    private Flair() {}

    private static final Random RNG = new Random();

    // ------------------------------------------------------------------ settings

    public static boolean rainOn(int tier) {
        String r = Store.prefs.moneyRain;
        if (r == null || r.equals("off")) return false;
        return r.equals("all") ? tier >= 1 : tier >= 3;
    }
    public static boolean goldPopups() { return "gold".equals(Store.prefs.popupStyle); }
    public static boolean soapBubbles() { return "soap".equals(Store.prefs.bubbleStyle); }
    public static boolean gentleman() { return Store.prefs.gentleman; }

    // ------------------------------------------------------------------ sprites

    private static final Map<String, Tex.Img> SPRITES = new LinkedHashMap<>(16, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Tex.Img> e) {
            if (size() > 72) { e.getValue().release(); return true; }
            return false;
        }
    };

    private interface Shader { int at(double x, double y); } // x, y in 0..1 across the sprite; returns ARGB

    private static Tex.Img sprite(String key, int w, int h, Shader sh) {
        Tex.Img img = SPRITES.get(key);
        if (img != null) return img;
        img = Tex.create(Math.max(1, w), Math.max(1, h));
        NativeImage px = img.pixels();
        for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) px.setPixel(x, y, sh.at((x + 0.5) / w, (y + 0.5) / h));
        img.upload();
        SPRITES.put(key, img);
        return img;
    }

    private static int mix(int a, int b, double t) {
        t = Math.max(0, Math.min(1, t));
        int ar = (a >> 16) & 255, ag = (a >> 8) & 255, ab = a & 255, br = (b >> 16) & 255, bg = (b >> 8) & 255, bb = b & 255;
        return ((int) (ar + (br - ar) * t) << 16) | ((int) (ag + (bg - ag) * t) << 8) | (int) (ab + (bb - ab) * t);
    }

    private static int argb(double alpha, int rgb) {
        int a = (int) Math.round(255 * Math.max(0, Math.min(1, alpha)));
        return (a << 24) | (rgb & 0xFFFFFF);
    }

    /** A gold coin, {@code d} physical pixels across: rim, inner ring, a struck mark and a shine. */
    private static Tex.Img coin(int d) {
        return sprite("coin" + d, d, d, (x, y) -> {
            double dx = x * 2 - 1, dy = y * 2 - 1, r = Math.hypot(dx, dy);
            double cover = Math.max(0, Math.min(1, (1 - r) * d / 2 + 0.5));
            if (cover <= 0) return 0;
            int c = mix(0xFFE58A, 0xC98F1C, (dy + 1) / 2 * 0.9);
            if (r > 0.80) c = mix(0xE7B03A, 0x9A6510, (dy + 1) / 2);                    // the rim
            else if (r > 0.56 && r < 0.66) c = mix(c, 0xA8721A, 0.55);                   // inner ring
            if (Math.abs(dx) < 0.09 && Math.abs(dy) < 0.36) c = mix(c, 0xA8721A, 0.6);   // struck mark
            double sp = Math.pow(dx + 0.38, 2) + Math.pow(dy + 0.42, 2);
            if (sp < 0.05) c = mix(c, 0xFFFFFF, 0.55 * (1 - sp / 0.05));                  // shine
            return argb(cover, c);
        });
    }

    /** A banknote, w x h physical pixels: border, darker inner panel, a portrait oval. */
    private static Tex.Img bill(int w, int h) {
        return sprite("bill" + w + "x" + h, w, h, (x, y) -> {
            double ex = Math.min(x, 1 - x) * w, ey = Math.min(y, 1 - y) * h;
            double edge = Math.min(ex, ey);
            double cover = Math.max(0, Math.min(1, edge + 0.3));
            int c = 0x7CC57F;
            if (edge < Math.max(1, h * 0.14)) c = 0xA7DCA5;                              // pale border
            else if (Math.abs(x - 0.5) < 0.36 && Math.abs(y - 0.5) < 0.30) c = 0x5FAA65; // inner panel
            double ox = (x - 0.5) / 0.17, oy = (y - 0.5) / 0.30;
            double o = ox * ox + oy * oy;
            if (o < 1) c = o > 0.6 ? 0xA7DCA5 : 0x3F8146;                                // portrait oval
            return argb(cover, c);
        });
    }

    /** A soap-film capsule w x h physical pixels: {@code part} 0 = film, 1 = rim lit from the top, 2 = rim from below. */
    private static Tex.Img bubble(int w, int h, int part) {
        return sprite("bub" + w + "x" + h + "p" + part, w, h, (x, y) -> {
            double px = (x - 0.5) * w, py = (y - 0.5) * h, r = h / 2.0;
            double qx = Math.abs(px) - (w / 2.0 - r);
            double dist = (qx > 0 ? Math.hypot(qx, py) : Math.abs(py)) - r; // signed distance to the capsule edge
            double cover = Math.max(0, Math.min(1, -dist + 0.5));
            if (cover <= 0) return 0;
            double in = -dist; // pixels inside the edge
            double band = Math.max(0, 1 - in / Math.max(1.5, h * 0.22));
            return switch (part) {
                case 0 -> argb(cover * (0.10 + 0.25 * band), 0xFFFFFF);
                case 1 -> argb(cover * band * Math.max(0, 0.95 - y), 0xFFFFFF);
                default -> argb(cover * band * Math.max(0, y - 0.05), 0xFFFFFF);
            };
        });
    }

    // the gentleman, as pixel art (20 x 24): K hat, B band, H hair, S skin, s shade, E eye, W white, G gold, g chain,
    // M moustache, N suit, n lapel, w shirt, R bow tie, Y button, D mouth
    private static final String[] GENT = {
            "......KKKKKKKK......",
            "......KKKKKKKK......",
            "......KKKKKKKK......",
            "......KKKKKKKK......",
            "......BBBBBBBB......",
            "....KKKKKKKKKKKK....",
            "......HSSSSSSH......",
            ".....HSSSSSSSSH.....",
            ".....SWESSSGGGS.....",
            ".....SSSSSSGEGS.....",
            "....MSSSSsSGGGSM....",
            "....MMMMMMMMMMMM....",
            "......SSSSSSSSg.....",
            ".......SSSSSS.g.....",
            "........ssss..g.....",
            ".....NNwwRRwwNg.....",
            "....NNNNwRRwNNgN....",
            "...NNnNNwwwwNNgnN...",
            "...NNnnNNwwNNNgnN...",
            "...NNNnNNYNNNgnNN...",
            "...NNNnNNNNNNNnNN...",
            "...NNNNnNYNNNnNNN...",
            "...NNNNNNNNNNNNNN...",
            "....NNNNNNNNNNNN....",
    };
    private static final Map<Character, Integer> GENT_COL = new HashMap<>();
    static {
        GENT_COL.put('K', 0xFF1A1A22); GENT_COL.put('B', 0xFF8E2A2A); GENT_COL.put('H', 0xFF9A9A9A);
        GENT_COL.put('S', 0xFFF2C9A0); GENT_COL.put('s', 0xFFD9A982); GENT_COL.put('E', 0xFF2A2030);
        GENT_COL.put('W', 0xFFFFFFFF); GENT_COL.put('G', 0xFFE2B23C); GENT_COL.put('g', 0xFFC9982E);
        GENT_COL.put('M', 0xFF5A3A24); GENT_COL.put('N', 0xFF1E2B4A); GENT_COL.put('n', 0xFF2E3F68);
        GENT_COL.put('w', 0xFFF4F4F4); GENT_COL.put('R', 0xFFC0392B); GENT_COL.put('Y', 0xFFE2B23C);
        GENT_COL.put('D', 0xFF5A2020);
    }
    private static final int GENT_W = 20, GENT_H = 24, HAT_ROWS = 6;

    /** frame: 0 normal, 1 blink, 2 talking. part: hat rows or the rest. Each art pixel is s x s screen pixels. */
    private static Tex.Img gent(int s, int frame, boolean hat) {
        int rows = hat ? HAT_ROWS : GENT_H - HAT_ROWS;
        int off = hat ? 0 : HAT_ROWS;
        return sprite("gent" + s + "f" + frame + (hat ? "h" : "b"), GENT_W * s, rows * s, (x, y) -> {
            int col = Math.min(GENT_W - 1, (int) (x * GENT_W)), row = off + Math.min(rows - 1, (int) (y * rows));
            char ch = GENT[row].charAt(col);
            if (frame == 1 && row == 8 && (ch == 'W' || ch == 'E')) ch = 's';                 // blink (the monocle eye stays)
            if (frame == 2 && row == 12 && (col == 9 || col == 10)) ch = 'D';                 // mouth open
            if (frame == 2 && row == 13 && (col == 9 || col == 10)) ch = 'D';
            Integer c = GENT_COL.get(ch);
            return c == null ? 0 : c;
        });
    }

    // ------------------------------------------------------------------ drawing helpers

    /** Draws a sprite centred at gui (cx, cy), scaled (sx, sy) and turned by {@code angle}, tinted ARGB. */
    private static void draw(GuiGraphicsExtractor g, Tex.Img img, double cx, double cy, float sx, float sy, float angle, int tint) {
        Hd.physical(g, s -> {
            g.pose().pushMatrix();
            g.pose().translate((float) (cx * s), (float) (cy * s));
            if (angle != 0) g.pose().rotate(angle);
            g.pose().scale(sx, sy);
            g.blit(RenderPipelines.GUI_TEXTURED, img.id, -img.w / 2, -img.h / 2, 0f, 0f, img.w, img.h, img.w, img.h, tint);
            g.pose().popMatrix();
        });
    }

    /** Draws a sprite with its top-left at gui (x, y), 1:1 in screen pixels (crisp). */
    private static void drawAt(GuiGraphicsExtractor g, Tex.Img img, double x, double y, int tint) {
        Hd.physical(g, s -> g.blit(RenderPipelines.GUI_TEXTURED, img.id, (int) Math.round(x * s), (int) Math.round(y * s),
                0f, 0f, img.w, img.h, img.w, img.h, tint));
    }

    /** A spinning coin, d gui pixels across. */
    public static void coin(GuiGraphicsExtractor g, double cx, double cy, double d, double spin, int alpha) {
        int s = Hd.scale();
        Tex.Img c = coin(Math.max(4, (int) Math.round(d * s)));
        float sx = (float) Math.cos(spin);
        boolean back = sx < 0;
        float w = Math.max(0.12f, Math.abs(sx));
        int a = Math.max(0, Math.min(255, alpha));
        draw(g, c, cx, cy, w, 1f, 0, (a << 24) | (back ? 0xC8B090 : 0xFFFFFF));
    }

    // ------------------------------------------------------------------ money rain

    private record Drop(boolean bill, double x, double vx, double vy, double phase, double spin, double size, long start) {}
    private static final List<Drop> rain = new ArrayList<>();
    private static long lastRainFrame;

    /** Coins and notes fall from the top of the screen; more for bigger profits. */
    public static synchronized void rain(int tier, int screenW) {
        if (!rainOn(tier) || screenW <= 0) return;
        int n = switch (tier) { case 1 -> 10; case 2 -> 22; case 3 -> 40; default -> 70; };
        long now = System.currentTimeMillis();
        for (int i = 0; i < n && rain.size() < 150; i++) {
            boolean bill = RNG.nextFloat() < (tier >= 3 ? 0.4f : 0.25f);
            rain.add(new Drop(bill, RNG.nextDouble() * screenW, (RNG.nextDouble() - 0.5) * 12, 40 + RNG.nextDouble() * 50,
                    RNG.nextDouble() * Math.PI * 2, 3 + RNG.nextDouble() * 5, bill ? 1 : new double[]{0.85, 1.0, 1.15}[RNG.nextInt(3)], // 3 sizes: few images
                    now + (long) (RNG.nextDouble() * 900)));
        }
    }

    /** Draws the falling money (called before the popups, so they stay on top). */
    public static synchronized void drawRain(GuiGraphicsExtractor g, int sw, int sh) {
        if (rain.isEmpty()) return;
        long now = System.currentTimeMillis();
        lastRainFrame = now;
        int s = Hd.scale();
        Iterator<Drop> it = rain.iterator();
        while (it.hasNext()) {
            Drop d = it.next();
            double t = (now - d.start()) / 1000.0;
            if (t < 0) continue;
            double y = -10 + d.vy() * t + 18 * t * t;           // falls, speeding up a little
            if (y > sh + 12) { it.remove(); continue; }
            double sway = Math.sin(t * 2.2 + d.phase()) * 9;
            double x = d.x() + d.vx() * t + sway;
            int alpha = (int) (255 * Math.min(1, Math.min(t * 4, (sh + 12 - y) / 40)));
            if (d.bill()) {
                Tex.Img b = bill(Math.max(6, (int) Math.round(12 * s)), Math.max(3, (int) Math.round(6 * s)));
                float flip = (float) Math.cos(t * d.spin() + d.phase());
                float tilt = (float) (Math.sin(t * 1.7 + d.phase()) * 0.5);
                draw(g, b, x, y, 1f, Math.max(0.15f, Math.abs(flip)), tilt, (alpha << 24) | (flip < 0 ? 0xC8D8C8 : 0xFFFFFF));
            } else {
                coin(g, x, y, 7 * d.size(), t * d.spin() + d.phase(), alpha);
            }
        }
    }

    // ------------------------------------------------------------------ soap bubbles and pops

    private record Seen(double x, double y, double w, double h, long at) {}
    private static final Map<String, Seen> bubblesSeen = new HashMap<>();

    /** A claim bubble as a soap film: iridescent rim shifting colour, a wobble, and a shine. Returns nothing. */
    public static void soapBubble(GuiGraphicsExtractor g, String name, double x, double y, double w, double h, int seed) {
        long now = System.currentTimeMillis();
        bubblesSeen.put(Poller.nameKey(name), new Seen(x, y, w, h, now));
        int s = Hd.scale();
        int pw = Math.max(4, (int) Math.round(w * s)), ph = Math.max(4, (int) Math.round(h * s));
        double t = now / 1000.0 + seed * 0.37;
        float wob = Glow.animations() ? (float) Math.sin(t * 4.1) * 0.035f : 0;
        double cx = x + w / 2, cy = y + h / 2;
        int hueA = java.awt.Color.HSBtoRGB((float) ((t * 0.12) % 1), 0.55f, 1f) & 0xFFFFFF;
        int hueB = java.awt.Color.HSBtoRGB((float) ((t * 0.12 + 0.45) % 1), 0.55f, 1f) & 0xFFFFFF;
        draw(g, bubble(pw, ph, 0), cx, cy, 1 + wob, 1 - wob, 0, 0xFF000000 | mix(hueA, hueB, 0.5));
        draw(g, bubble(pw, ph, 1), cx, cy, 1 + wob, 1 - wob, 0, 0xE6000000 | hueA);
        draw(g, bubble(pw, ph, 2), cx, cy, 1 + wob, 1 - wob, 0, 0xE6000000 | hueB);
        // the shine: a small bright arc near the top left
        Hd.roundRect(g, x + Math.max(2, h * 0.35), y + h * 0.18, Math.max(2, w * 0.18), Math.max(1, h * 0.14), Math.max(0.5, h * 0.07), 0xB0FFFFFF);
    }

    private record Pop(double x, double y, double w, double h, long start, boolean coins, double[] vx, double[] vy, double[] spin) {}
    private static final List<Pop> pops = new ArrayList<>();

    /**
     * A claim just happened for this item: if its bubble was on screen a moment ago, pop it (coins fly out for a sale).
     * Returns true when it popped, so the plain burst isn't drawn as well.
     */
    public static synchronized boolean pop(String name, boolean coins) {
        if (!Store.prefs.bubblePop) return false;
        Seen b = bubblesSeen.get(Poller.nameKey(name));
        if (b == null || System.currentTimeMillis() - b.at() > 3000) return false;
        int n = coins ? 12 : 0;
        double[] vx = new double[n], vy = new double[n], sp = new double[n];
        for (int i = 0; i < n; i++) {
            double ang = -Math.PI / 2 + (RNG.nextDouble() - 0.5) * 2.4;
            double v = 50 + RNG.nextDouble() * 60;
            vx[i] = Math.cos(ang) * v;
            vy[i] = Math.sin(ang) * v;
            sp[i] = 6 + RNG.nextDouble() * 8;
        }
        pops.add(new Pop(b.x(), b.y(), b.w(), b.h(), System.currentTimeMillis(), coins, vx, vy, sp));
        return true;
    }

    /** Where a claim bubble was drawn this frame (plain ones too, so they can pop). */
    public static void noteBubble(String name, double x, double y, double w, double h) {
        bubblesSeen.put(Poller.nameKey(name), new Seen(x, y, w, h, System.currentTimeMillis()));
    }

    public static synchronized void drawPops(GuiGraphicsExtractor g) {
        if (pops.isEmpty()) return;
        long now = System.currentTimeMillis();
        pops.removeIf(p -> now - p.start() > 1300);
        for (Pop p : pops) {
            double t = (now - p.start()) / 1000.0;
            double cx = p.x() + p.w() / 2, cy = p.y() + p.h() / 2;
            if (t < 0.32) {
                // the film bursts: the rim swells and fades, droplets fly off
                double k = t / 0.32, grow = 1 + k * 0.6;
                int a = (int) (220 * (1 - k));
                double w = p.w() * grow, h = p.h() * grow;
                Hd.roundBorder(g, cx - w / 2, cy - h / 2, w, h, h / 2, (a << 24) | 0xE8F4FF);
                for (int i = 0; i < 8; i++) {
                    double ang = i * Math.PI / 4 + 0.4, d = (p.w() / 2 + 4) * (0.6 + k);
                    Hd.roundRect(g, cx + Math.cos(ang) * d - 1, cy + Math.sin(ang) * d * 0.6 - 1, 2, 2, 1, (a << 24) | 0xDDEEFF);
                }
            }
            for (int i = 0; i < p.vx().length; i++) {
                double x = cx + p.vx()[i] * t, y = cy + p.vy()[i] * t + 160 * t * t;
                int a = (int) (255 * Math.max(0, Math.min(1, (1.3 - t) / 0.4)));
                coin(g, x, y, 6, t * p.spin()[i], a);
            }
        }
    }

    // ------------------------------------------------------------------ the gentleman

    private static final Map<String, String> gentHead = new HashMap<>();
    private static final Map<String, Long> gentChanged = new HashMap<>();

    /** Gui width and height of the gentleman. */
    public static final int GW = GENT_W, GH = GENT_H;

    /**
     * Draws the gentleman with his top-left at (x, y). {@code where} keeps separate timing for each place he appears;
     * {@code line} is what he's saying (he tips his hat and talks when it changes).
     */
    public static void gentleman(GuiGraphicsExtractor g, String where, double x, double y, String line) {
        long now = System.currentTimeMillis();
        if (!line.equals(gentHead.get(where))) { gentHead.put(where, line); gentChanged.put(where, now); }
        long since = now - gentChanged.getOrDefault(where, 0L);
        boolean anim = Glow.animations();
        int s = Hd.scale();
        boolean talking = anim && since < 900 && (since / 110) % 2 == 0;
        boolean blink = anim && (now % 3900) < 130;
        int frame = talking ? 2 : blink ? 1 : 0;
        // breathing: one screen pixel up and down
        double bob = anim ? Math.round(Math.sin(now / 700.0) * 0.5 * s) / (double) s : 0;
        // tipping his hat when there's something new to say
        double tip = anim && since < 700 ? Math.sin(Math.PI * since / 700.0) * 3 : 0;
        Fx.avoid(x, y - 3, GW, GH + 3);
        drawAt(g, gent(s, frame, false), x, y + HAT_ROWS + bob, 0xFFFFFFFF);
        drawAt(g, gent(s, frame, true), x, y + bob - Math.round(tip * s) / (double) s, 0xFFFFFFFF);
        // a glint off the monocle now and then
        long gl = now % 2800;
        if (anim && gl < 320) {
            double k = Math.sin(Math.PI * gl / 320.0);
            double mx = x + 13, my = y + 8.5 + bob;
            int a = (int) (230 * k);
            Hd.roundRect(g, mx - 2.5 * k, my - 0.5, 5 * k, 1, 0.5, (a << 24) | 0xFFFFFF);
            Hd.roundRect(g, mx - 0.5, my - 2.5 * k, 1, 5 * k, 0.5, (a << 24) | 0xFFFFFF);
        }
    }

    /** A little speech-bubble tail from a box edge towards the gentleman (pointing left or right). */
    public static void tail(GuiGraphicsExtractor g, double x, double y, boolean pointRight, int fill, int edge) {
        for (int i = 0; i < 4; i++) {
            double len = 4 - i;
            double px = pointRight ? x + i : x - i - 1;
            Hd.roundRect(g, px, y - len / 2, 1, len, 0, fill);
        }
        Hd.roundRect(g, pointRight ? x + 3 : x - 4, y - 0.5, 1, 1, 0, edge);
    }
}
