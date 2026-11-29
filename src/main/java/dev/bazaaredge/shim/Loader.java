package dev.bazaaredge.shim;

import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenKeyboardEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenMouseEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.ChatFormatting;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import org.lwjgl.glfw.GLFW;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.InputStream;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.HashMap;
import java.util.Map;

import static net.fabricmc.fabric.api.client.command.v2.ClientCommands.argument;
import static net.fabricmc.fabric.api.client.command.v2.ClientCommands.literal;

/**
 * The part of Bazaar Edge that's installed once. It owns the key bindings, commands and game hooks, and loads the rest
 * (the "core": engine, guide, panel, popups) from config/bazaaredge/core/core.jar. When that file changes, the core
 * is swapped in place within about a second: the old one saves and hands over its state, the new one carries on.
 *
 * Updates: {@link Updater} downloads signed ones into that folder; while developing, gradlew deployCore copies a fresh
 * build there. The jar that ships inside this mod is used when the folder has nothing newer. A core that won't load is
 * replaced by the one before it.
 */
public class Loader implements ClientModInitializer {
    public static final Logger LOG = LoggerFactory.getLogger("BazaarEdge");
    private static final String CORE_CLASS = "dev.bazaaredge.BazaarEdge";

    /** What a core may expect of this loader. Raise it when Hooks, the mixins or the resources change. */
    static final int API = 1;

    static final Path DIR = FabricLoader.getInstance().getConfigDir().resolve("bazaaredge").resolve("core");
    static final Path CORE = DIR.resolve("core.jar");
    static final Path STAMP = DIR.resolve("core.stamp");
    static final Path PREVIOUS = DIR.resolve("core.previous.jar");

    private static volatile Hooks hooks;
    private static URLClassLoader loader;
    private static Path loadedCopy;
    private static long loadedTime = -1, loadedSize = -1;
    private static long seenTime = -1, seenSize = -1;
    private static int tick;
    private static boolean forceReload;

    private static Hooks.Keys keys;
    private static final java.util.concurrent.ConcurrentLinkedQueue<String> commands = new java.util.concurrent.ConcurrentLinkedQueue<>();

    /**
     * The core asks for a command to be sent; the loader sends it on its own tick. Other mods (SkyHanni) inspect the
     * call stack of outgoing packets, and the core's classes live in their own class loader they can't see, so the
     * core must never be on that stack.
     */
    public static void queueCommand(String command) { commands.add(command); }

    @Override
    public void onInitializeClient() {
        KeyMapping.Category cat = new KeyMapping.Category(Identifier.fromNamespaceAndPath("bazaaredge", "main"));
        keys = new Hooks.Keys(
                KeyMappingHelper.registerKeyMapping(new KeyMapping("key.bazaaredge.flip", InputConstants.Type.MOUSE, GLFW.GLFW_MOUSE_BUTTON_MIDDLE, cat)),
                KeyMappingHelper.registerKeyMapping(new KeyMapping("key.bazaaredge.panel", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_UNKNOWN, cat)),
                KeyMappingHelper.registerKeyMapping(new KeyMapping("key.bazaaredge.settings", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_UNKNOWN, cat)));

        installBundledIfNewer();
        load(new HashMap<>(), false);
        Updater.start();

        ClientTickEvents.END_CLIENT_TICK.register(mc -> {
            String cmd;
            while ((cmd = commands.poll()) != null) if (mc.player != null) mc.player.connection.sendCommand(cmd);
            if (++tick % 20 == 0 || forceReload) watch();
            Hooks h = hooks;
            if (h != null) safe(() -> h.tick(mc));
        });

        ScreenEvents.AFTER_INIT.register((mc, screen, w, h) -> {
            ScreenEvents.afterTick(screen).register(s -> { Hooks k = hooks; if (k != null) safe(() -> k.screenTick(s)); });
            ScreenEvents.afterExtract(screen).register((s, g, mx, my, d) -> { Hooks k = hooks; if (k != null) safe(() -> k.screenExtract(s, g, mx, my, d)); });
            ScreenMouseEvents.allowMouseClick(screen).register((s, e) -> { Hooks k = hooks; return k == null || safeBool(() -> k.screenClick(s, e)); });
            ScreenKeyboardEvents.allowKeyPress(screen).register((s, e) -> { Hooks k = hooks; return k == null || safeBool(() -> k.screenKey(s, e)); });
        });

        ClientReceiveMessageEvents.GAME.register((message, overlay) -> {
            if (overlay) return;
            Hooks h = hooks;
            if (h != null) safe(() -> h.chat(message));
        });

        HudElementRegistry.addLast(Identifier.fromNamespaceAndPath("bazaaredge", "hud"), (g, dt) -> {
            Hooks h = hooks;
            if (h != null) safe(() -> h.hud(g));
        });

        ClientCommandRegistrationCallback.EVENT.register((dispatcher, ctx) -> {
            dispatcher.register(root("bzedge"));
            dispatcher.register(root("flip"));
        });

        ClientLifecycleEvents.CLIENT_STOPPING.register(mc -> {
            Hooks h = hooks;
            if (h != null) safe(h::stop);
        });
    }

    private static LiteralArgumentBuilder<FabricClientCommandSource> root(String name) {
        return literal(name)
                .executes(c -> run(name, "", c.getSource()))
                .then(argument("args", StringArgumentType.greedyString())
                        .executes(c -> run(name, StringArgumentType.getString(c, "args"), c.getSource())));
    }

    private static int run(String name, String args, FabricClientCommandSource src) {
        if (name.equals("bzedge") && args.trim().equalsIgnoreCase("reload")) {
            forceReload = true;
            return 1;
        }
        Hooks h = hooks;
        if (h == null) {
            src.sendError(Component.literal("Bazaar Edge core isn't loaded. Check the log."));
            return 0;
        }
        try {
            return h.command(name, args.trim(), src);
        } catch (Throwable t) {
            LOG.error("Command failed: /{} {}", name, args, t);
            src.sendError(Component.literal("That failed: " + t));
            return 0;
        }
    }

    // ------------------------------------------------------------------ loading and swapping

    /** Copies the core shipped inside this mod to the config folder when the folder has nothing newer. */
    private static void installBundledIfNewer() {
        try (InputStream stampIn = Loader.class.getResourceAsStream("/bazaaredge-core.stamp")) {
            if (stampIn == null) return;
            long bundled = Long.parseLong(new String(stampIn.readAllBytes(), StandardCharsets.UTF_8).trim());
            if (Files.exists(CORE) && installedStamp() >= bundled) return;
            Files.createDirectories(DIR);
            Files.deleteIfExists(PREVIOUS); // made for an older loader
            try (InputStream jar = Loader.class.getResourceAsStream("/bazaaredge-core.jar")) {
                if (jar == null) return;
                Files.copy(jar, CORE, StandardCopyOption.REPLACE_EXISTING);
            }
            Files.writeString(STAMP, String.valueOf(bundled));
        } catch (Exception e) {
            LOG.warn("Couldn't install the bundled core", e);
        }
    }

    /** When the installed core was built, or -1. */
    static long installedStamp() {
        try {
            return Files.exists(STAMP) ? Long.parseLong(Files.readString(STAMP).trim()) : -1;
        } catch (Exception e) {
            return -1;
        }
    }

    /** Every second: if core.jar changed and has stopped changing (the copy finished), swap it in. */
    private static void watch() {
        try {
            if (!Files.exists(CORE)) return;
            long t = Files.getLastModifiedTime(CORE).toMillis(), s = Files.size(CORE);
            boolean changed = t != loadedTime || s != loadedSize;
            boolean stable = t == seenTime && s == seenSize;
            seenTime = t;
            seenSize = s;
            if (forceReload || (changed && stable)) {
                boolean forced = forceReload;
                forceReload = false;
                Map<String, String> carried = new HashMap<>();
                Hooks old = hooks;
                if (old != null) {
                    hooks = null;
                    try { carried = old.stop(); } catch (Throwable e) { LOG.error("Old core didn't stop cleanly", e); }
                }
                load(carried, true);
                if (!forced) LOG.info("Core changed on disk, reloaded");
            }
        } catch (Exception e) {
            LOG.warn("Watching the core failed", e);
        }
    }

    private static void load(Map<String, String> carried, boolean announce) {
        URLClassLoader previous = loader;
        Path previousCopy = loadedCopy;
        try {
            if (!Files.exists(CORE)) { LOG.error("No core at {}", CORE); return; }
            long t = Files.getLastModifiedTime(CORE).toMillis(), s = Files.size(CORE);
            loadedTime = seenTime = t; // also when it fails: the same broken file isn't tried again every second
            loadedSize = seenSize = s;
            // load from a copy, so the original can be overwritten by the next build while this one is in use
            Path copy = DIR.resolve("loaded-" + System.currentTimeMillis() + ".jar");
            Files.copy(CORE, copy, StandardCopyOption.REPLACE_EXISTING);
            URLClassLoader cl = new URLClassLoader(new URL[]{copy.toUri().toURL()}, Loader.class.getClassLoader());
            Hooks h = (Hooks) Class.forName(CORE_CLASS, true, cl).getDeclaredConstructor().newInstance();
            h.start(keys, carried == null ? new HashMap<>() : carried);
            loader = cl;
            loadedCopy = copy;
            hooks = h;
            if (previous != null) try { previous.close(); } catch (Exception ignored) {}
            if (previousCopy != null) try { Files.deleteIfExists(previousCopy); } catch (Exception ignored) {}
            cleanOldCopies();
            if (announce) say("Updated live (core from " + LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm:ss")) + ")");
            LOG.info("Core loaded from {}", copy.getFileName());
        } catch (Throwable e) {
            LOG.error("Couldn't load the core", e);
            if (restorePrevious()) {
                say("An update didn't load, so the version before it is back.");
                load(carried, false);
            } else say("Update failed to load: " + e.getClass().getSimpleName() + ". Check the log.");
        }
    }

    /** Puts the core from before the last update back, once. The stamp stays, so the broken one isn't fetched again. */
    private static boolean restorePrevious() {
        try {
            if (!Files.exists(PREVIOUS)) return false;
            Files.move(PREVIOUS, CORE, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            return true;
        } catch (Exception e) {
            LOG.warn("Couldn't put the previous core back", e);
            return false;
        }
    }

    private static void cleanOldCopies() {
        try (var files = Files.list(DIR)) {
            files.filter(p -> p.getFileName().toString().startsWith("loaded-") && !p.equals(loadedCopy))
                    .forEach(p -> { try { Files.deleteIfExists(p); } catch (Exception ignored) {} });
        } catch (Exception ignored) {}
    }

    static void say(String msg) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) return;
        mc.player.sendSystemMessage(Component.literal("[Bazaar Edge] ").withStyle(ChatFormatting.AQUA)
                .append(Component.literal(msg).withStyle(ChatFormatting.WHITE)));
    }

    // a broken core must never crash the game
    private static void safe(Runnable r) {
        try { r.run(); } catch (Throwable t) { LOG.error("Bazaar Edge core error", t); }
    }

    private interface BoolCall { boolean call(); }

    private static boolean safeBool(BoolCall c) {
        try { return c.call(); } catch (Throwable t) { LOG.error("Bazaar Edge core error", t); return true; }
    }
}
