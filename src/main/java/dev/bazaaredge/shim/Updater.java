package dev.bazaaredge.shim;

import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.KeyFactory;
import java.security.MessageDigest;
import java.security.PublicKey;
import java.security.Signature;
import java.security.spec.X509EncodedKeySpec;
import java.time.Duration;
import java.util.Base64;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.Map;

/**
 * Live updates: every two minutes, asks the project's GitHub "live" branch whether there's a newer core, and puts it in
 * the config folder, where the loader swaps it in. Nothing about the player is sent: it only downloads a small file.
 *
 * An update is only accepted when it's signed with the project's private key (the matching public key ships in this
 * mod), is newer than what's installed, and was built for this Minecraft version and this loader. Someone who got into
 * the GitHub account still couldn't push code to players without that key. Off switch: settings, Orders tab.
 */
final class Updater {
    private Updater() {}

    private static final int CHECK_SECONDS = 120;
    private static final int MAX_MANIFEST = 4_096, MAX_CORE = 8 * 1024 * 1024;

    private static final HttpClient HTTP = HttpClient.newBuilder()
            .followRedirects(HttpClient.Redirect.NEVER).connectTimeout(Duration.ofSeconds(10)).build();

    private static String etag;
    private static long toldLoader = -1;

    /** What an update says about itself. Every field is covered by the signature. */
    record Manifest(long stamp, int api, String minecraft, long size, String sha256, String file) {}

    static void start() {
        String repo = resource("/bazaaredge-update.repo"), key = resource("/bazaaredge-update.key");
        if (repo.isEmpty() || key.isEmpty()) return; // a build without an update channel
        String branch = resource("/bazaaredge-update.branch"); // each Minecraft version has its own
        String base = "https://raw.githubusercontent.com/" + repo + "/" + (branch.isEmpty() ? "live" : branch) + "/";
        Thread t = new Thread(() -> {
            while (true) {
                try {
                    if (!"false".equals(System.getProperty("bazaaredge.updates"))) check(base, key, repo);
                } catch (InterruptedException e) {
                    return;
                } catch (Exception e) {
                    Loader.LOG.info("No update this time: {}", e.toString()); // offline, or the branch is mid-publish
                }
                try { Thread.sleep(CHECK_SECONDS * 1000L); } catch (InterruptedException e) { return; }
            }
        }, "Bazaar Edge updates");
        t.setDaemon(true);
        t.start();
    }

    private static void check(String base, String key, String repo) throws Exception {
        HttpRequest.Builder req = HttpRequest.newBuilder(URI.create(base + "update.txt")).timeout(Duration.ofSeconds(20));
        if (etag != null) req.header("If-None-Match", etag);
        HttpResponse<InputStream> res = HTTP.send(req.build(), HttpResponse.BodyHandlers.ofInputStream());
        byte[] body = read(res, MAX_MANIFEST);
        if (res.statusCode() == 304) return;
        if (res.statusCode() != 200) throw new IOException("HTTP " + res.statusCode());
        Manifest m = verify(body, key);
        String tag = res.headers().firstValue("etag").orElse(null);

        if (m.stamp() <= Loader.installedStamp()) { etag = tag; return; }
        if (!m.minecraft().equals(minecraft())) { etag = tag; return; } // for another Minecraft version
        if (m.api() != Loader.API) {
            Minecraft mc = Minecraft.getInstance();
            if (m.api() > Loader.API && toldLoader != m.stamp() && mc != null && mc.player != null) {
                toldLoader = m.stamp();
                mc.execute(() -> Loader.say("A new version needs a fresh download: github.com/" + repo));
            }
            return; // no etag kept: asked again next time, in case the player wasn't in a world yet
        }

        HttpResponse<InputStream> core = HTTP.send(HttpRequest.newBuilder(URI.create(base + m.file()))
                .timeout(Duration.ofSeconds(60)).build(), HttpResponse.BodyHandlers.ofInputStream());
        byte[] jar = read(core, MAX_CORE);
        if (core.statusCode() != 200) throw new IOException("core: HTTP " + core.statusCode());
        requireMatch(m, jar);
        install(m, jar);
        etag = tag;
    }

    /** Checks the signature (first line, base64) over everything after it, then reads the fields. */
    static Manifest verify(byte[] body, String key) throws Exception {
        int nl = 0;
        while (nl < body.length && body[nl] != '\n') nl++;
        if (nl == body.length) throw new SecurityException("update has no signature");
        byte[] sig = Base64.getDecoder().decode(new String(body, 0, nl, StandardCharsets.US_ASCII).trim());
        PublicKey pub = KeyFactory.getInstance("Ed25519").generatePublic(new X509EncodedKeySpec(Base64.getDecoder().decode(key)));
        Signature s = Signature.getInstance("Ed25519");
        s.initVerify(pub);
        s.update(body, nl + 1, body.length - nl - 1);
        if (!s.verify(sig)) throw new SecurityException("update signature doesn't match");
        Map<String, String> f = new HashMap<>();
        for (String line : new String(body, nl + 1, body.length - nl - 1, StandardCharsets.UTF_8).split("\n")) {
            int eq = line.indexOf('=');
            if (eq > 0) f.put(line.substring(0, eq).trim(), line.substring(eq + 1).trim());
        }
        Manifest m = new Manifest(Long.parseLong(f.get("stamp")), Integer.parseInt(f.get("api")), f.get("minecraft"),
                Long.parseLong(f.get("size")), f.get("sha256"), f.get("file"));
        if (m.minecraft() == null || m.sha256() == null || m.file() == null || !m.file().matches("core-\\d+\\.jar"))
            throw new SecurityException("update is missing fields");
        return m;
    }

    static void requireMatch(Manifest m, byte[] jar) throws Exception {
        String sha = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(jar));
        if (jar.length != m.size() || !sha.equals(m.sha256())) throw new SecurityException("core doesn't match its update");
    }

    /** Keeps the current core as the fallback, then puts the new one in place in one move. The loader picks it up. */
    private static void install(Manifest m, byte[] jar) throws IOException {
        Files.createDirectories(Loader.DIR);
        Path tmp = Loader.DIR.resolve("core.update.tmp");
        Files.write(tmp, jar);
        if (Files.exists(Loader.CORE)) Files.copy(Loader.CORE, Loader.PREVIOUS, StandardCopyOption.REPLACE_EXISTING);
        Files.writeString(Loader.STAMP, String.valueOf(m.stamp()));
        Files.move(tmp, Loader.CORE, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        Loader.LOG.info("Update {} downloaded", m.stamp());
    }

    private static byte[] read(HttpResponse<InputStream> res, int max) throws IOException {
        try (InputStream in = res.body()) {
            byte[] b = in.readNBytes(max + 1);
            if (b.length > max) throw new IOException("too big");
            return b;
        }
    }

    private static String minecraft() {
        return FabricLoader.getInstance().getModContainer("minecraft")
                .map(c -> c.getMetadata().getVersion().getFriendlyString()).orElse("");
    }

    private static String resource(String path) {
        try (InputStream in = Updater.class.getResourceAsStream(path)) {
            return in == null ? "" : new String(in.readAllBytes(), StandardCharsets.UTF_8).trim();
        } catch (IOException e) {
            return "";
        }
    }
}
