package dev.bazaaredge.game;

import dev.bazaaredge.BazaarEdge;
import dev.bazaaredge.Store;
import dev.bazaaredge.Tracker;
import dev.bazaaredge.engine.Live;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;

import java.util.Map;

/**
 * Live flippers: who else is flipping with Bazaar Edge right now. Off until you choose: your name, anonymous, or off.
 * While off (or not chosen yet) nothing is sent and nothing is asked for. Items and orders are never shared, only your
 * session's numbers.
 */
public final class Flippers {
    private Flippers() {}

    /** The live flippers server (server/ in the repo). Empty: the whole feature stays hidden. */
    private static final String SERVER = "https://statshandler.stat-handler.workers.dev", URL = SERVER.isEmpty() ? "" : SERVER + "/live";

    private static final long EVERY_MS = 15_000, MAX_WAIT_MS = 120_000;

    private static volatile Live.Board board;
    private static volatile long boardAt;
    private static volatile boolean failed;
    private static volatile boolean busy;
    private static volatile long waitMs = EVERY_MS;
    private static String id = Live.newId();
    private static boolean listed;           // on the board under this id
    private static String sharedAs = "";     // the setting the id was last used with
    private static long lastSent, wantedAt;

    /** There's a server to talk to. */
    public static boolean available() { return !URL.isEmpty(); }

    public static String server(String path) { return SERVER + path; }

    /** On the Discord leaderboard: joined, and showing your name. */
    public static boolean onLeaderboard() { return available() && Store.prefs.leaderboard && mode().equals("name"); }

    /** Joining starts counting from now; leaving deletes your totals from the server. */
    public static void setLeaderboard(boolean join) {
        Store.prefs.leaderboard = join;
        Store.saveSettings();
        if (join) { Account.passOrStart(); return; }
        forget(true);
    }

    private static void forget(boolean mayRetry) {
        Account.pass().thenCompose(pass -> {
            com.google.gson.JsonObject o = new com.google.gson.JsonObject();
            o.addProperty("pass", pass);
            return Live.post(server("/forget"), o);
        }).whenComplete((ok, err) -> {
            Live.Refused r = Live.refused(err);
            if (r != null && r.status == 401 && mayRetry) { Account.expired(); forget(false); return; }
            Minecraft.getInstance().execute(() -> Fx.info(err == null ? "Your leaderboard totals are deleted"
                    : "Couldn't delete your leaderboard totals. Turn it on and off again later"));
        });
    }

    /** You chose to take part, by name or anonymously. */
    public static boolean on() { return available() && (mode().equals("name") || mode().equals("anonymous")); }

    public static String mode() { return Store.prefs.flippers == null ? "ask" : Store.prefs.flippers; }

    /** The last list, or null when there's none from the past minute. */
    public static Live.Board board() { return System.currentTimeMillis() - boardAt > 60_000 ? null : board; }

    public static boolean failed() { return failed; }

    /** The list is on screen now, so keep it fresh even without a session. */
    public static void wanted() { wantedAt = System.currentTimeMillis(); }

    public static void choose(String mode) {
        Store.prefs.flippers = mode;
        Store.saveSettings();
        // changing how you show starts a new id, so an anonymous entry can't be tied to your named one
        leave();
        lastSent = 0;
        if (!on()) board = null;
    }

    /** Every tick. */
    public static void tick() {
        if (!on()) { if (Session.active()) askOnce(); return; }
        long now = System.currentTimeMillis();
        boolean flipping = Session.active();
        if (!flipping && listed) leave();
        if (busy || now - lastSent < waitMs || !(flipping || now - wantedAt < 2_000)) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) return;
        lastSent = now;
        busy = true;
        if (flipping) {
            if (!sharedAs.equals(mode())) { id = Live.newId(); sharedAs = mode(); }
            listed = true;
            double rate = Tracker.recentPerHour();
            boolean board = onLeaderboard();
            done(Live.report(URL, new Live.Report(id, mode().equals("name") ? mc.getUser().getName() : null,
                    Tracker.sessionProfit(), Double.isNaN(rate) ? null : rate, Tracker.sessionFlips(), Profit.pending(),
                    (int) (Tracker.sessionHours() * 60), board ? Account.passOrStart() : null, board)), id);
        } else done(Live.look(URL), id);
    }

    private static void done(java.util.concurrent.CompletableFuture<Live.Board> f, String forId) {
        f.whenComplete((b, err) -> {
            busy = false;
            if (err == null && on()) {
                board = b;
                boardAt = System.currentTimeMillis();
                if (b.passExpired()) Account.expired();
            }
            if (err != null && !failed) BazaarEdge.LOG.info("Live flippers not reachable: {}", err.toString());
            failed = err != null;
            waitMs = err == null ? EVERY_MS : Math.min(MAX_WAIT_MS, waitMs * 2);
        });
    }

    /** Takes you off the list now, and forgets the id. */
    public static void leave() {
        String old = id;
        id = Live.newId();
        if (!listed) return;
        listed = false;
        if (available()) Live.leave(URL, old);
    }

    /** Once, in your first session with this: asks in chat. Until you answer, nothing is sent. */
    public static void askOnce() {
        Minecraft mc = Minecraft.getInstance();
        if (!available() || mc.player == null || Store.prefs.flippersAsked || !mode().equals("ask")) return;
        Store.prefs.flippersAsked = true;
        Store.saveSettings();
        mc.player.sendSystemMessage(tag().append(white("Live flippers: see who else is flipping now. Others would see your session's profit, "
                + "coins per hour, flips, pending and minutes. Never your items or orders.")));
        mc.player.sendSystemMessage(tag().append(white("Show me as: "))
                .append(choice("[My name]", "name", ChatFormatting.GREEN)).append(" ")
                .append(choice("[Anonymous]", "anonymous", ChatFormatting.AQUA)).append(" ")
                .append(choice("[Off]", "off", ChatFormatting.GRAY)));
    }

    private static MutableComponent tag() { return Component.literal("[Bazaar Edge] ").withStyle(ChatFormatting.AQUA); }

    private static MutableComponent white(String s) { return Component.literal(s).withStyle(ChatFormatting.WHITE); }

    private static MutableComponent choice(String label, String mode, ChatFormatting color) {
        String cmd = "/bzedge flippers " + mode;
        return Component.literal(label).withStyle(s -> s.withColor(color)
                .withClickEvent(new ClickEvent.RunCommand(cmd))
                .withHoverEvent(new HoverEvent.ShowText(Component.literal(cmd))));
    }

    /** What the current choice means, for chat and the screen. */
    public static String explain() {
        return switch (mode()) {
            case "name" -> "Others see your Minecraft name and session numbers while you flip.";
            case "anonymous" -> "Others see your session numbers as Anonymous while you flip.";
            case "off" -> "Off: nothing is sent, and the list stays hidden.";
            default -> "Not chosen yet: nothing is sent.";
        };
    }

    // ---- a live update keeps the id, so you aren't on the list twice
    public static void export(Map<String, String> out) {
        out.put("flippers.id", id);
        out.put("flippers.as", sharedAs);
        out.put("flippers.listed", String.valueOf(listed));
    }

    public static void restore(Map<String, String> in) {
        String was = in.get("flippers.id");
        if (was == null || !was.matches("[0-9a-f]{32}")) return;
        id = was;
        sharedAs = in.getOrDefault("flippers.as", "");
        listed = Boolean.parseBoolean(in.get("flippers.listed"));
    }
}
