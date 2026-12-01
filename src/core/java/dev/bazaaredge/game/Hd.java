package dev.bazaaredge.game;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;

/**
 * Drawing at the screen's real resolution instead of Minecraft's GUI grid. At GUI scale 2 or 3 every GUI pixel is a
 * 2x2 or 3x3 block, so shapes drawn on that grid look chunky. These helpers take GUI coordinates (so layout code stays
 * the same) but draw in physical pixels: rounded corners with soft edges, smooth gradients, 1px borders, smooth
 * lines and many-step glows.
 */
public final class Hd {
    private Hd() {}

    /**
     * Opacity for everything drawn through these helpers and Theme's text (1 = normal). Panel fades set it for a moment
     * and put it back; at 1 nothing changes.
     */
    public static float fade = 1f;

    /** {@code color} with the current fade applied. */
    public static int f(int color) {
        if (fade >= 1f) return color;
        return (Math.round((color >>> 24) * Math.max(0f, fade)) << 24) | (color & 0xFFFFFF);
    }

    /** A strength (0..255) with the current fade applied. */
    public static int f255(int strength) { return fade >= 1f ? strength : Math.round(strength * Math.max(0f, fade)); }

    public static int scale() { return Math.max(1, Minecraft.getInstance().getWindow().getGuiScale()); }

    private static void begin(GuiGraphicsExtractor g, int s) {
        g.pose().pushMatrix();
        g.pose().scale(1f / s, 1f / s);
    }

    private static void end(GuiGraphicsExtractor g) { g.pose().popMatrix(); }

    private static int a(int color, float k) {
        int alpha = Math.round((color >>> 24) * Math.max(0, Math.min(1, k)));
        return (alpha << 24) | (color & 0xFFFFFF);
    }

    /** How far row {@code dy} (from the top or bottom edge) is pushed in by a corner of radius {@code r}, in pixels. */
    private static double inset(int dy, int r) {
        if (r <= 0 || dy >= r) return 0;
        double yy = r - dy - 0.5;
        return r - Math.sqrt(Math.max(0, (double) r * r - yy * yy));
    }

    /** A filled box with rounded, smoothed corners and a top-to-bottom gradient. Radius in GUI units. */
    public static void roundRect(GuiGraphicsExtractor g, double x, double y, double w, double h, double radius, int top, int bottom) {
        int s = scale();
        int X = (int) Math.round(x * s), Y = (int) Math.round(y * s), W = (int) Math.round(w * s), H = (int) Math.round(h * s);
        int R = (int) Math.min(Math.round(radius * s), Math.min(W, H) / 2);
        if (W <= 0 || H <= 0) return;
        top = f(top); bottom = f(bottom);
        begin(g, s);
        if (R <= 0) g.fillGradient(X, Y, X + W, Y + H, top, bottom);
        else {
            // middle band in one gradient, corner rows one by one with a soft edge pixel
            g.fillGradient(X, Y + R, X + W, Y + H - R, Glow.mix(top, bottom, R / (float) H), Glow.mix(top, bottom, (H - R) / (float) H));
            for (int i = 0; i < R; i++) {
                double in = inset(i, R);
                int full = (int) Math.ceil(in);
                float edge = (float) (full - in);
                int ct = Glow.mix(top, bottom, (i + 0.5f) / H), cb = Glow.mix(top, bottom, (H - i - 0.5f) / H);
                g.fill(X + full, Y + i, X + W - full, Y + i + 1, ct);
                g.fill(X + full, Y + H - 1 - i, X + W - full, Y + H - i, cb);
                if (full > 0 && edge > 0.05f) {
                    g.fill(X + full - 1, Y + i, X + full, Y + i + 1, a(ct, edge));
                    g.fill(X + W - full, Y + i, X + W - full + 1, Y + i + 1, a(ct, edge));
                    g.fill(X + full - 1, Y + H - 1 - i, X + full, Y + H - i, a(cb, edge));
                    g.fill(X + W - full, Y + H - 1 - i, X + W - full + 1, Y + H - i, a(cb, edge));
                }
            }
        }
        end(g);
    }

    public static void roundRect(GuiGraphicsExtractor g, double x, double y, double w, double h, double radius, int color) {
        roundRect(g, x, y, w, h, radius, color, color);
    }

    /** A filled box with the same smoothed corners whose colour goes from left to right: {@code color} gets 0..1 across it. */
    public static void roundRectAcross(GuiGraphicsExtractor g, double x, double y, double w, double h, double radius,
                                       java.util.function.DoubleToIntFunction color) {
        int s = scale();
        int X = (int) Math.round(x * s), Y = (int) Math.round(y * s), W = (int) Math.round(w * s), H = (int) Math.round(h * s);
        int R = (int) Math.min(Math.round(radius * s), Math.min(W, H) / 2);
        if (W <= 0 || H <= 0) return;
        begin(g, s);
        for (int i = 0; i < W; i++) {
            int c = f(color.applyAsInt((i + 0.5) / W));
            double in = inset(Math.min(i, W - 1 - i), R);
            int full = (int) Math.ceil(in);
            float edge = (float) (full - in);
            g.fill(X + i, Y + full, X + i + 1, Y + H - full, c);
            if (full > 0 && edge > 0.05f) {
                g.fill(X + i, Y + full - 1, X + i + 1, Y + full, a(c, edge));
                g.fill(X + i, Y + H - full, X + i + 1, Y + H - full + 1, a(c, edge));
            }
        }
        end(g);
    }

    /** A 1-physical-pixel rounded outline. */
    public static void roundBorder(GuiGraphicsExtractor g, double x, double y, double w, double h, double radius, int color) {
        int s = scale();
        int X = (int) Math.round(x * s), Y = (int) Math.round(y * s), W = (int) Math.round(w * s), H = (int) Math.round(h * s);
        int R = (int) Math.min(Math.round(radius * s), Math.min(W, H) / 2);
        color = f(color);
        begin(g, s);
        g.fill(X + R, Y, X + W - R, Y + 1, color);
        g.fill(X + R, Y + H - 1, X + W - R, Y + H, color);
        g.fill(X, Y + R, X + 1, Y + H - R, color);
        g.fill(X + W - 1, Y + R, X + W, Y + H - R, color);
        // corner arcs: for each row, from this row's inset to the previous row's
        int prev = R;
        for (int i = 0; i < R; i++) {
            int in = (int) Math.round(inset(i, R));
            int from = Math.min(in, prev), to = Math.max(in, prev);
            if (i == 0) { from = in; to = R; }
            g.fill(X + from, Y + i, X + Math.max(from + 1, to), Y + i + 1, color);
            g.fill(X + W - Math.max(from + 1, to), Y + i, X + W - from, Y + i + 1, color);
            g.fill(X + from, Y + H - 1 - i, X + Math.max(from + 1, to), Y + H - i, color);
            g.fill(X + W - Math.max(from + 1, to), Y + H - 1 - i, X + W - from, Y + H - i, color);
            prev = in;
        }
        end(g);
    }

    /**
     * Darkens an area except for a rounded hole (radius in GUI units), at screen pixels: the hole's corners are cut
     * round, with the edge pixels partly darkened so the curve is smooth. Used by the Spotlight highlight so the
     * dimming meets the rounded selection box exactly.
     */
    public static void dimAround(GuiGraphicsExtractor g, double ax, double ay, double aw, double ah,
                                 double hx, double hy, double hw, double hh, double radius, int color) {
        int s = scale();
        int AX = (int) Math.round(ax * s), AY = (int) Math.round(ay * s), AW = (int) Math.round(aw * s), AH = (int) Math.round(ah * s);
        int HX = (int) Math.round(hx * s), HY = (int) Math.round(hy * s), HW = (int) Math.round(hw * s), HH = (int) Math.round(hh * s);
        int R = (int) Math.min(Math.round(radius * s), Math.min(HW, HH) / 2);
        color = f(color);
        begin(g, s);
        // around the hole's box
        g.fill(AX, AY, AX + AW, Math.max(AY, HY), color);
        g.fill(AX, Math.min(AY + AH, HY + HH), AX + AW, AY + AH, color);
        g.fill(AX, HY, Math.max(AX, HX), HY + HH, color);
        g.fill(Math.min(AX + AW, HX + HW), HY, AX + AW, HY + HH, color);
        // the four corners of the box that lie outside the rounded hole
        for (int i = 0; i < R; i++) {
            double in = inset(i, R);
            int full = (int) Math.floor(in);
            float part = (float) (in - full);
            int[] rows = {HY + i, HY + HH - 1 - i};
            for (int row : rows) {
                if (full > 0) {
                    g.fill(HX, row, HX + full, row + 1, color);
                    g.fill(HX + HW - full, row, HX + HW, row + 1, color);
                }
                if (part > 0.02f) {
                    g.fill(HX + full, row, HX + full + 1, row + 1, a(color, part));
                    g.fill(HX + HW - full - 1, row, HX + HW - full, row + 1, a(color, part));
                }
            }
        }
        end(g);
    }

    /** A thin horizontal line, one physical pixel tall. */
    public static void hairline(GuiGraphicsExtractor g, double x1, double x2, double y, int color) {
        int s = scale();
        color = f(color);
        begin(g, s);
        g.fill((int) Math.round(x1 * s), (int) Math.round(y * s), (int) Math.round(x2 * s), (int) Math.round(y * s) + 1, color);
        end(g);
    }

    /**
     * A soft glow around a box: many 1-pixel rounded rings stepping outwards, fading smoothly, each ring's corners
     * following the box's own rounding (radius grows with the ring, so the halo hugs the shape). {@code size} is how far
     * it reaches and {@code radius} the box's corner radius, both in GUI units; {@code strength} is the innermost
     * ring's alpha (0..255).
     */
    public static void glow(GuiGraphicsExtractor g, double x, double y, double w, double h, double size, int color, int strength) {
        glow(g, x, y, w, h, size, Math.min(4, Math.min(w, h) / 4), color, strength);
    }

    public static void glow(GuiGraphicsExtractor g, double x, double y, double w, double h, double size, double radius, int color, int strength) {
        // one draw of a cached soft image (per-pixel falloff from the rounded edge), tinted with the colour
        int s = scale();
        int X = (int) Math.round(x * s), Y = (int) Math.round(y * s), W = (int) Math.round(w * s), H = (int) Math.round(h * s);
        int R = (int) Math.round(radius * s);
        int n = Math.max(2, (int) Math.round(size * s));
        strength = f255(strength);
        if (strength < 2 || W <= 0 || H <= 0) return;
        Tex.Img img = Tex.glow(W, H, R, n);
        begin(g, s);
        g.blit(net.minecraft.client.renderer.RenderPipelines.GUI_TEXTURED, img.id, X - n, Y - n, 0f, 0f, img.w, img.h, img.w, img.h,
                (Math.min(255, strength) << 24) | (color & 0xFFFFFF));
        end(g);
    }

    /** A soft pill of colour behind something (e.g. text): solid in the middle, fading out past its edges. */
    public static void haze(GuiGraphicsExtractor g, double x, double y, double w, double h, double reach, int color, int strength) {
        int s = scale();
        int X = (int) Math.round(x * s), Y = (int) Math.round(y * s), W = (int) Math.round(w * s), H = (int) Math.round(h * s);
        int n = Math.max(2, (int) Math.round(reach * s));
        strength = f255(strength);
        if (strength < 2 || W <= 0 || H <= 0) return;
        Tex.Img img = Tex.haze(W, H, H / 2, n);
        begin(g, s);
        g.blit(net.minecraft.client.renderer.RenderPipelines.GUI_TEXTURED, img.id, X - n, Y - n, 0f, 0f, img.w, img.h, img.w, img.h,
                (Math.min(255, strength) << 24) | (color & 0xFFFFFF));
        end(g);
    }

    /** A 1-pixel rounded outline, in physical pixels (call inside begin/end). */
    private static void ringPx(GuiGraphicsExtractor g, int X, int Y, int W, int H, int R, int color) {
        R = Math.min(R, Math.min(W, H) / 2);
        g.fill(X + R, Y, X + W - R, Y + 1, color);
        g.fill(X + R, Y + H - 1, X + W - R, Y + H, color);
        g.fill(X, Y + R, X + 1, Y + H - R, color);
        g.fill(X + W - 1, Y + R, X + W, Y + H - R, color);
        int prev = R;
        for (int i = 0; i < R; i++) {
            int in = (int) Math.round(inset(i, R));
            int from = Math.min(in, prev), to = Math.max(in, prev);
            if (i == 0) { from = in; to = R; }
            int span = Math.max(from + 1, to);
            g.fill(X + from, Y + i, X + span, Y + i + 1, color);
            g.fill(X + W - span, Y + i, X + W - from, Y + i + 1, color);
            g.fill(X + from, Y + H - 1 - i, X + span, Y + H - i, color);
            g.fill(X + W - span, Y + H - 1 - i, X + W - from, Y + H - i, color);
            prev = in;
        }
    }

    /** Runs drawing code in physical pixels: inside, 1 unit = 1 screen pixel. Returns the scale used. */
    public static int physical(GuiGraphicsExtractor g, java.util.function.IntConsumer draw) {
        int s = scale();
        begin(g, s);
        try { draw.accept(s); } finally { end(g); }
        return s;
    }
}
