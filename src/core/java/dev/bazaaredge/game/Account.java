package dev.bazaaredge.game;

import com.google.gson.JsonObject;
import com.mojang.authlib.minecraft.UserApiService;
import com.mojang.authlib.yggdrasil.response.KeyPairResponse;
import dev.bazaaredge.BazaarEdge;
import dev.bazaaredge.engine.Live;
import net.minecraft.client.Minecraft;
import net.minecraft.util.Crypt;

import java.lang.reflect.Field;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.PrivateKey;
import java.security.Signature;
import java.time.Instant;
import java.util.Base64;
import java.util.concurrent.CompletableFuture;

/**
 * Proves to the Bazaar Edge server which Minecraft account you are, only when you share a win or join the leaderboard.
 * Minecraft asks Mojang for your signed chat key as it always does; the server gets the public half and one signature
 * made here. Your login token and the private key never go to the server, and what it gets can't log in as you.
 */
public final class Account {
    private Account() {}

    private static volatile String pass;
    private static volatile CompletableFuture<String> signingIn;
    private static volatile long failedAt;

    /** The sign-in pass if there is one. Otherwise null, and it starts signing in (again after a minute when that failed). */
    public static String passOrStart() {
        if (pass == null && signingIn == null && System.currentTimeMillis() - failedAt > 60_000) pass();
        return pass;
    }

    /** The server no longer accepts it. */
    public static void expired() { pass = null; }

    /** The sign-in pass, signing in first when needed. Fails with a message meant for you. */
    public static synchronized CompletableFuture<String> pass() {
        if (pass != null) return CompletableFuture.completedFuture(pass);
        if (signingIn != null) return signingIn;
        CompletableFuture<String> f = new CompletableFuture<>();
        signingIn = f;
        Minecraft mc = Minecraft.getInstance();
        String uuid = mc.getUser().getProfileId().toString().replace("-", "");
        Thread.ofVirtual().name("Bazaar Edge sign-in").start(() -> {
            try {
                String p = signIn(mc, uuid);
                pass = p;
                signingIn = null;
                f.complete(p);
            } catch (Throwable t) {
                failedAt = System.currentTimeMillis();
                signingIn = null;
                BazaarEdge.LOG.info("Sign-in to the Bazaar Edge server failed: {}", t.toString());
                f.completeExceptionally(t instanceof Live.Refused ? t : new Live.Refused("Couldn't check your Minecraft account right now."));
            }
        });
        return f;
    }

    private static String signIn(Minecraft mc, String uuid) throws Exception {
        String nonce = Live.post(Flippers.server("/challenge"), new JsonObject()).get().get("nonce").getAsString();
        KeyPairResponse keys = userApi(mc).getKeyPair();
        if (keys == null || keys.publicKeySignature() == null) throw new Live.Refused("Mojang gave no key for this account.");
        PrivateKey mine = Crypt.stringToPemRsaPrivateKey(keys.keyPair().privateKey());
        Signature s = Signature.getInstance("SHA256withRSA");
        s.initSign(mine);
        s.update(("bazaar-edge login " + nonce).getBytes(StandardCharsets.UTF_8));
        ByteBuffer vouch = keys.publicKeySignature().duplicate();
        byte[] vouched = new byte[vouch.remaining()];
        vouch.get(vouched);
        Base64.Encoder b64 = Base64.getEncoder();
        JsonObject o = new JsonObject();
        o.addProperty("nonce", nonce);
        o.addProperty("uuid", uuid);
        o.addProperty("expires", Instant.parse(keys.expiresAt()).toEpochMilli());
        o.addProperty("key", b64.encodeToString(Crypt.stringToRsaPublicKey(keys.keyPair().publicKey()).getEncoded()));
        o.addProperty("keySignature", b64.encodeToString(vouched));
        o.addProperty("signature", b64.encodeToString(s.sign()));
        try {
            return Live.post(Flippers.server("/login"), o).get().get("pass").getAsString();
        } catch (java.util.concurrent.ExecutionException e) {
            if (e.getCause() instanceof Live.Refused r) throw r;
            throw e;
        }
    }

    /** The game's own connection to Mojang's player services. */
    private static UserApiService userApi(Minecraft mc) throws Exception {
        for (Field f : Minecraft.class.getDeclaredFields()) if (f.getType() == UserApiService.class) {
            f.setAccessible(true);
            return (UserApiService) f.get(mc);
        }
        throw new IllegalStateException("no user api");
    }
}
