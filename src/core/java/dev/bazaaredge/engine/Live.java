package dev.bazaaredge.engine;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.concurrent.CompletableFuture;

/** Talks to the live flippers server (see server/): sends one small report, gets back who is flipping now. */
public final class Live {
    private static final Gson GSON = new GsonBuilder().serializeNulls().create();
    private static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(8)).build();

    private Live() {}

    /** The server said no, with a message for you. */
    public static final class Refused extends RuntimeException {
        public final int status;
        public Refused(String message) { this(message, 0); }
        public Refused(String message, int status) { super(message); this.status = status; }
    }

    /** The server's own answer inside an error, or null when it was something else (offline, timeout). */
    public static Refused refused(Throwable t) {
        for (Throwable c = t; c != null; c = c.getCause()) if (c instanceof Refused r) return r;
        return null;
    }

    /**
     * Everything the live list is ever sent. {@code name} is null for an anonymous flipper, {@code perHour} when it's
     * too early. {@code pass} (who you are) and {@code leaderboard} only go along when you joined the leaderboard.
     */
    public record Report(String id, String name, double profit, Double perHour, int flips, double pending, int minutes,
                         String pass, boolean leaderboard) {}

    private record Leave(String id, boolean leave) {}

    /** One flipper as everyone sees them. */
    public record Flipper(String name, double profit, double perHour, int flips, double pending, int minutes, boolean you) {
        public String shownName() { return (name == null ? "Anonymous" : name) + (you ? " (you)" : ""); }
    }

    public record Board(int live, List<Flipper> flippers, boolean passExpired) {
        public double perHour() { return flippers.stream().mapToDouble(f -> Double.isNaN(f.perHour()) ? 0 : f.perHour()).sum(); }
        public double profit() { return flippers.stream().mapToDouble(Flipper::profit).sum(); }
        public double pending() { return flippers.stream().mapToDouble(Flipper::pending).sum(); }
        public int flips() { return flippers.stream().mapToInt(Flipper::flips).sum(); }
    }

    /** A random id that says nothing about you; new for every session you share. */
    public static String newId() {
        byte[] b = new byte[16];
        new SecureRandom().nextBytes(b);
        return HexFormat.of().formatHex(b);
    }

    public static CompletableFuture<Board> report(String url, Report r) { return send(url, GSON.toJson(r)); }

    public static CompletableFuture<Board> leave(String url, String id) { return send(url, GSON.toJson(new Leave(id, true))); }

    /** Only looks: nothing is reported. */
    public static CompletableFuture<Board> look(String url) { return send(url, null); }

    private static CompletableFuture<Board> send(String url, String json) {
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(10)).header("User-Agent", "BazaarEdge");
        if (json == null) b.GET();
        else b.header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(json));
        return HTTP.sendAsync(b.build(), HttpResponse.BodyHandlers.ofString()).thenApply(res -> {
            if (res.statusCode() != 200) throw new java.util.concurrent.CompletionException(new IOException("HTTP " + res.statusCode()));
            return parse(res.body());
        });
    }

    /** Sends something to the server and gives its answer; fails with {@link Refused} when it says no. */
    public static CompletableFuture<JsonObject> post(String url, JsonObject body) {
        HttpRequest req = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(15)).header("User-Agent", "BazaarEdge")
                .header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(body.toString())).build();
        return HTTP.sendAsync(req, HttpResponse.BodyHandlers.ofString()).thenApply(res -> {
            JsonObject o = null;
            try { o = GSON.fromJson(res.body(), JsonObject.class); } catch (RuntimeException ignored) {}
            if (res.statusCode() == 200 && o != null) return o;
            String msg = o != null && o.has("error") ? o.get("error").getAsString() : "The server isn't ready (" + res.statusCode() + ").";
            throw new Refused(msg, res.statusCode());
        });
    }

    private static final class RawBoard { int live; List<RawFlipper> flippers; boolean passExpired; }
    private static final class RawFlipper { String name; double profit; Double perHour; int flips; double pending; int minutes; boolean you; }

    public static Board parse(String json) {
        RawBoard raw = GSON.fromJson(json, RawBoard.class);
        List<Flipper> out = new ArrayList<>();
        if (raw != null && raw.flippers != null) for (RawFlipper f : raw.flippers) {
            if (f == null) continue;
            // the server checks names too; nothing but a plain Minecraft name is ever drawn
            String name = f.name != null && f.name.matches("[A-Za-z0-9_]{2,16}") ? f.name : null;
            out.add(new Flipper(name, f.profit, f.perHour == null ? Double.NaN : f.perHour, f.flips, f.pending, f.minutes, f.you));
        }
        return new Board(raw == null ? 0 : Math.max(raw.live, out.size()), List.copyOf(out), raw != null && raw.passExpired);
    }
}
