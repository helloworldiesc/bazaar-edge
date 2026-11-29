package dev.bazaaredge.engine;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * One snapshot of the whole bazaar, from Hypixel's public API (no key needed).
 *
 * Naming, because the API's own names are confusing:
 *   bids = buy orders (people waiting to buy). The API calls these "sell_summary", since you sell into them.
 *   asks = sell offers (people waiting to sell). The API calls these "buy_summary", since you buy from them.
 *   instaSellsWeek = items sold instantly into buy orders over the last 7 days. This is what fills OUR buy order.
 *   instaBuysWeek  = items bought instantly from sell offers over the last 7 days. This is what fills OUR sell offer.
 */
public final class Market {
    public static final String BAZAAR_URL = "https://api.hypixel.net/v2/skyblock/bazaar";
    public static final String ITEMS_URL = "https://api.hypixel.net/v2/resources/skyblock/items";

    public record Level(double price, long amount, int orders) {}

    public record Product(String id, List<Level> bids, List<Level> asks,
                          long instaSellsWeek, long instaBuysWeek, int bidOrders, int askOrders) {
        public double topBid() { return bids.isEmpty() ? 0 : bids.get(0).price(); }
        public double topAsk() { return asks.isEmpty() ? 0 : asks.get(0).price(); }
        /** Units on sale at or below this price (how much an instant buy of that many would walk the book). */
        public double costToInstaBuy(long units) {
            double cost = 0;
            long left = units;
            for (Level l : asks) {
                long take = Math.min(left, l.amount());
                cost += take * l.price();
                left -= take;
                if (left == 0) return cost;
            }
            return Double.NaN; // not enough on sale
        }
    }

    public record ItemInfo(String id, String name, double npcSellPrice, int stack) {
        public ItemInfo(String id, String name, double npcSellPrice) { this(id, name, npcSellPrice, 64); }
    }

    public final long fetchedAt;
    public final long lastUpdated;
    public final Map<String, Product> products;

    public Market(long fetchedAt, long lastUpdated, Map<String, Product> products) {
        this.fetchedAt = fetchedAt;
        this.lastUpdated = lastUpdated;
        this.products = products;
    }

    private static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();

    static String get(String url) throws Exception {
        HttpRequest req = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(20))
                .header("User-Agent", "BazaarEdge/0.1").GET().build();
        HttpResponse<String> res = HTTP.send(req, HttpResponse.BodyHandlers.ofString());
        if (res.statusCode() != 200) throw new IllegalStateException("HTTP " + res.statusCode() + " from " + url);
        return res.body();
    }

    public static Market fetch() throws Exception {
        return parse(get(BAZAAR_URL), System.currentTimeMillis());
    }

    public static Market parse(String json, long now) {
        JsonObject root = JsonParser.parseString(json).getAsJsonObject();
        if (!root.has("success") || !root.get("success").getAsBoolean()) throw new IllegalStateException("bazaar API said no");
        Map<String, Product> out = new HashMap<>();
        for (Map.Entry<String, JsonElement> e : root.getAsJsonObject("products").entrySet()) {
            JsonObject p = e.getValue().getAsJsonObject();
            JsonObject q = p.getAsJsonObject("quick_status");
            out.put(e.getKey(), new Product(e.getKey(),
                    levels(p.getAsJsonArray("sell_summary")), levels(p.getAsJsonArray("buy_summary")),
                    q.get("sellMovingWeek").getAsLong(), q.get("buyMovingWeek").getAsLong(),
                    q.get("sellOrders").getAsInt(), q.get("buyOrders").getAsInt()));
        }
        long updated = root.has("lastUpdated") ? root.get("lastUpdated").getAsLong() : now;
        return new Market(now, updated, Collections.unmodifiableMap(out));
    }

    private static List<Level> levels(JsonArray arr) {
        if (arr == null) return List.of();
        List<Level> l = new ArrayList<>(arr.size());
        for (JsonElement el : arr) {
            JsonObject o = el.getAsJsonObject();
            l.add(new Level(o.get("pricePerUnit").getAsDouble(), o.get("amount").getAsLong(), o.get("orders").getAsInt()));
        }
        return l;
    }

    /** Display names and NPC sell prices for every item. Changes rarely; fetch once a day. */
    public static Map<String, ItemInfo> fetchItems() throws Exception {
        return parseItems(get(ITEMS_URL));
    }

    public static Map<String, ItemInfo> parseItems(String json) {
        JsonObject root = JsonParser.parseString(json).getAsJsonObject();
        Map<String, ItemInfo> out = new HashMap<>();
        for (JsonElement el : root.getAsJsonArray("items")) {
            JsonObject o = el.getAsJsonObject();
            String id = o.get("id").getAsString();
            String name = o.has("name") ? Text.strip(o.get("name").getAsString()) : id;
            double npc = o.has("npc_sell_price") ? o.get("npc_sell_price").getAsDouble() : 0;
            boolean single = o.has("unstackable") && o.get("unstackable").getAsBoolean();
            out.put(id, new ItemInfo(id, name, npc, single ? 1 : 64));
        }
        return out;
    }
}
