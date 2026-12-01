package dev.bazaaredge;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import dev.bazaaredge.engine.History;
import dev.bazaaredge.engine.Settings;
import net.fabricmc.loader.api.FabricLoader;

import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

/** Everything saved to disk, under config/bazaaredge/. */
public final class Store {
    public static final Path DIR = FabricLoader.getInstance().getConfigDir().resolve("bazaaredge");
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().serializeSpecialFloatingPointValues().create();

    /** Mod-side preferences (the engine's own settings live in {@link Settings}). */
    public static final class Prefs {
        /** Highlight colour for the slot to click, as 0xAARRGGBB. */
        public int highlight = 0x803C8CFF;
        /** Show the side panel in bazaar menus. */
        public boolean panel = true;
        /** Read the purse from the scoreboard (turn off to always use the purse you set). */
        public boolean autoPurse = true;
        /** Copy the number to type into your clipboard when a bazaar sign opens, so you can paste it (Ctrl+V). */
        public boolean copyToClipboard = true;
        /** Highlight look: classic, brackets, ring, spotlight, ripple or neon. */
        public String highlightStyle = "classic";
        /** Take the highlight colour from the theme's accent instead of your swatch. */
        public boolean highlightFromTheme = false;
        /** Gently pulse the highlight so your eye finds it. */
        public boolean pulse = true;
        /** Show a short label next to the menu pointing at the slot to click. */
        public boolean callout = true;
        /** Where the panel sits: "auto" (left of the menu, else right), "left" or "right". */
        public String dock = "auto";
        /** Look: "classic", "clean", "pastel" or "terminal". */
        public String theme = "classic";
        /** How the highlight and callout move: glide, swift, float, bounce, elastic or snap. */
        public String motion = "glide";
        /** How new instructions appear: slide, fade, type, pop or none. */
        public String transition = "slide";
        /** Motion: panel slide-in, counting numbers, bar fills, graph reveal, pulses. */
        public boolean animations = true;
        /** Glow and shimmer on big numbers and titles: "off", "subtle" or "full". */
        public String textEffects = "subtle";
        /** Font: "theme" (the theme's own), "minecraft", "clean" or "mono". */
        public String font = "theme";
        /** What /flip sends to open your orders: "managebazaarorders" (straight to them) or "bz" (bazaar first). */
        public String ordersCommand = "managebazaarorders";
        // Flair (all optional, off by default)
        /** Coins and notes falling on profits: "off", "big" (1m+) or "all". */
        public String moneyRain = "big";
        /** Profit popups: "classic" or "gold" (gold text and a spinning coin). */
        public String popupStyle = "classic";
        /** Claim bubbles: "classic" or "soap" (an iridescent soap film). */
        public String bubbleStyle = "soap";
        /** Claim bubbles pop (into coins for a sale) when you claim. */
        public boolean bubblePop = true;
        /** A gentleman with a monocle tells you the next step. */
        public boolean gentleman = true;
        /** Bumped when defaults change, so existing settings pick up the new ones once. */
        public int flairVersion = 0;
        /** Claim and relist co-op members' orders too (they never count towards your order slots). */
        public boolean manageCoop = true;
        /**
         * With nothing else to do, relist undercut orders normally left alone: small ones and undercut wars (your
         * clicks are free while you wait, and a relist only moves the price by 0.1).
         */
        public boolean idleFixes = true;
        /** Product ID to the name the game showed for it, for names that couldn't be worked out. */
        public java.util.Map<String, String> namesSeen = new java.util.HashMap<>();
        /** How much the panel shows: "super" (just the next step), "minimal", "informative" or "elaborate". */
        public String detail = "informative";
        /** Highlight colour slowly cycles through the rainbow. */
        public boolean highlightRainbow = false;
        /** Where the on-screen prompt sits (centre x, top y), as fractions of the screen. */
        public double promptX = 0.5, promptY = 0.01;
        /** Where popups appear (centre x, y), as fractions of the screen. */
        public double popupX = 0.5, popupY = 0.2;
        /** Profit popups when a flip sells. */
        public boolean popups = true;
        /** Sounds with the popups. */
        public boolean sounds = true;
        /** Popups at or above this profit go rainbow. */
        public double rainbowFrom = 5_000_000;
        /** Popup size: 0.75 small, 1 normal, 1.35 big. */
        public double popupScale = 1.0;
        // Panel layout and motion (defaults keep the original look)
        /** Panel layout: "stacked" (one box), "cards" (each section its own card) or "divided" (lines between sections). */
        public String layout = "stacked";
        /** Panel width beside a menu: "narrow", "normal" or "wide". */
        public String panelWidth = "normal";
        /** Panel height beside a menu: "top" (lined up with its top), "middle" or "bottom". */
        public String panelAlign = "top";
        /** A soft shadow under the panel: "off", "soft" or "deep". */
        public String panelShadow = "off";
        /** How the panel appears when the bazaar opens: slide, fade, rise, zoom, cascade, unroll or none. */
        public String entrance = "slide";
        /** Blur the world behind bazaar menus (strength from Minecraft's Menu Background Blur setting). */
        public boolean blurMenus = false;
        /** Live flippers: "ask" (not chosen: nothing sent), "name", "anonymous" or "off". */
        public String flippers = "ask";
        /** The chat question about it was shown. */
        public boolean flippersAsked = false;
        /** Limit saver: smaller buy orders for items that barely fill, so relisting them uses less of the daily limit. */
        public boolean limitSaver = false;
        /** Ask before listing anything at a real loss. */
        public boolean lossGuard = true;
        /** Items being held until they're back near what they cost: name key -> name. */
        public java.util.Map<String, String> holding = new java.util.LinkedHashMap<>();
        /** Where the panel, the inventory card and the sign helper sit, as fractions of the room they have. -1 = automatic. */
        public double panelX = -1, panelY = -1, cardX = -1, cardY = -1, signX = -1, signY = -1;
        /** On the Discord leaderboard (only with your name shown). */
        public boolean leaderboard = false;
        /** The live flippers line in the panel. */
        public boolean flippersPanel = true;
        /** Download signed updates and swap them in while playing. */
        public boolean liveUpdates = true;
        /** Seconds between bazaar data refreshes. Hypixel updates it about every 20 s. */
        public int refreshSeconds = 20;
    }

    public static Settings settings = new Settings();
    public static Prefs prefs = new Prefs();
    public static final History history = new History();

    public static void loadAll() {
        try {
            Files.createDirectories(DIR);
            settings = read("settings.json", Settings.class, new Settings());
            if (settings.configVersion < 2) {
                // older versions could lower the order limit from a misread chat message; restore the usual limit
                if (settings.orderSlots < 14) settings.orderSlots = 14;
                settings.configVersion = 2;
            }
            prefs = read("prefs.json", Prefs.class, new Prefs());
            if (prefs.flairVersion < 1) {
                // you asked for these on: the gentleman, soap bubbles that pop, and money rain on 1m+ flips
                prefs.gentleman = true;
                prefs.bubbleStyle = "soap";
                prefs.bubblePop = true;
                prefs.moneyRain = "big";
                prefs.flairVersion = 1;
            }
            Path h = DIR.resolve("history.bin");
            if (Files.exists(h)) try (InputStream in = Files.newInputStream(h)) { history.load(in); }
        } catch (Exception e) {
            BazaarEdge.LOG.warn("Couldn't load saved data, starting fresh", e);
        }
        if (prefs.namesSeen == null) prefs.namesSeen = new java.util.HashMap<>();
        prefs.namesSeen.forEach(dev.bazaaredge.engine.Names::seen);
        saveSettings();
    }

    public static void saveSettings() {
        System.setProperty("bazaaredge.updates", String.valueOf(prefs.liveUpdates)); // read by the loader's updater
        write("settings.json", settings);
        write("prefs.json", prefs);
    }

    public static void saveHistory() {
        try {
            Path tmp = DIR.resolve("history.bin.tmp");
            try (OutputStream out = Files.newOutputStream(tmp)) { history.save(out); }
            Files.move(tmp, DIR.resolve("history.bin"), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (Exception e) {
            BazaarEdge.LOG.warn("Couldn't save price history", e);
        }
    }

    public static <T> T read(String name, Class<T> type, T fallback) {
        try {
            Path p = DIR.resolve(name);
            if (!Files.exists(p)) return fallback;
            T t = GSON.fromJson(Files.readString(p, StandardCharsets.UTF_8), type);
            return t == null ? fallback : t;
        } catch (Exception e) {
            BazaarEdge.LOG.warn("Couldn't read {}, using defaults", name, e);
            return fallback;
        }
    }

    public static void write(String name, Object value) {
        try {
            Files.createDirectories(DIR);
            Path tmp = DIR.resolve(name + ".tmp");
            Files.writeString(tmp, GSON.toJson(value), StandardCharsets.UTF_8);
            Files.move(tmp, DIR.resolve(name), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (Exception e) {
            BazaarEdge.LOG.warn("Couldn't save {}", name, e);
        }
    }
}
