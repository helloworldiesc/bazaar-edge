package dev.bazaaredge.game;

import dev.bazaaredge.Store;
import net.minecraft.client.gui.GuiGraphicsExtractor;

/** Glow and motion helpers for the panel. Everything here respects the Animations and Text effects settings. */
public final class Glow {
    private Glow() {}

    public static boolean animations() { return Store.prefs.animations; }

    /** 0..1 breathing value with the given period. */
    public static float pulse(long periodMs) {
        if (!animations()) return 0.5f;
        return (float) (0.5 + 0.5 * Math.sin(System.currentTimeMillis() * 2 * Math.PI / periodMs));
    }

    /**
     * A soft halo around a box: a few outlines stepping outwards, each fainter, gently breathing. {@code rings} is how
     * far it reaches (2 for a slot, 3 for a panel).
     */
    public static void aura(GuiGraphicsExtractor g, int x, int y, int w, int h, int color, int rings) {
        aura(g, (double) x, y, w, h, color, rings, Theme.current().radius());
    }

    /** Same, at fractional positions (for things that glide). */
    public static void aura(GuiGraphicsExtractor g, double x, double y, double w, double h, int color, int rings) {
        aura(g, x, y, w, h, color, rings, Theme.current().radius());
    }

    /**
     * The halo around a box whose corners have {@code radius}: it must use that same radius, or its corners pinch or
     * gap against the box's edge.
     */
    public static void aura(GuiGraphicsExtractor g, double x, double y, double w, double h, int color, int rings, double radius) {
        String fx = Theme.effects();
        if (fx.equals("off") || Theme.current().flat()) return;
        float strength = fx.equals("full") ? 1.7f : 1f;
        float breathe = 0.7f + 0.3f * pulse(2400);
        Hd.glow(g, x, y, w, h, rings * 1.6, radius, color, Math.min(255, (int) (0x38 * breathe * strength)));
    }

    /**
     * A springy value: moves towards its target with a little overshoot, then settles. Time-based, so it looks the
     * same at any frame rate.
     */
    public static final class Spring {
        private double pos, vel;
        private long last;
        private boolean init;

        public double update(double target, long now, boolean snap) {
            String style = Store.prefs.motion == null ? "glide" : Store.prefs.motion;
            if (!init || snap || !animations() || style.equals("snap")) { pos = target; vel = 0; last = now; init = true; return pos; }
            double dt = Math.min(0.05, Math.max(0, (now - last) / 1000.0));
            last = now;
            if (style.equals("swift")) {
                // eases straight in: fast at first, slowing to a stop, never past the target
                pos += (target - pos) * (1 - Math.exp(-dt / 0.045));
                vel = 0;
            } else {
                // glide and float are critically damped (no overshoot); bounce and elastic overshoot on purpose
                double stiff, damp;
                switch (style) {
                    case "bounce" -> { stiff = 260; damp = 18; }
                    case "elastic" -> { stiff = 320; damp = 10; }
                    case "float" -> { stiff = 80; damp = 2 * Math.sqrt(80); }
                    default -> { stiff = 520; damp = 2 * Math.sqrt(520); }
                }
                for (int i = 0; i < 6; i++) {
                    double h = dt / 6, acc = (target - pos) * stiff - vel * damp;
                    vel += acc * h;
                    pos += vel * h;
                }
            }
            if (Math.abs(target - pos) < 0.02 && Math.abs(vel) < 0.05) { pos = target; vel = 0; }
            return pos;
        }
    }

    /** How far an appearing instruction is through its entrance, shaped by the chosen transition. */
    public record Reveal(float alpha, float dx, float scale, float chars) {
        public static Reveal of(long since) {
            String st = Store.prefs.transition == null ? "slide" : Store.prefs.transition;
            if (!animations() || st.equals("none")) return new Reveal(1, 0, 1, 1);
            float t = Math.min(1f, since / (st.equals("type") ? 420f : 260f));
            float e = 1 - (1 - t) * (1 - t) * (1 - t); // ease out
            return switch (st) {
                case "fade" -> new Reveal(e, 0, 1, 1);
                case "type" -> new Reveal(1, 0, 1, t);
                case "pop" -> new Reveal(e, 0, 0.88f + 0.12f * e, 1);
                default -> new Reveal(e, (1 - e) * 8, 1, 1);
            };
        }
    }

    /** Blend two ARGB colours (k = 0 gives a, 1 gives b). */
    public static int mix(int a, int b, float k) {
        k = Math.max(0, Math.min(1, k));
        int aa = a >>> 24, ar = (a >> 16) & 255, ag = (a >> 8) & 255, ab = a & 255;
        int ba = b >>> 24, br = (b >> 16) & 255, bg = (b >> 8) & 255, bb = b & 255;
        return ((int) (aa + (ba - aa) * k) << 24) | ((int) (ar + (br - ar) * k) << 16) | ((int) (ag + (bg - ag) * k) << 8) | (int) (ab + (bb - ab) * k);
    }
}
