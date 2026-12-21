package com.skyprofile.data;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.skyprofile.SkyProfileClient;

import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 价格和物品资料（都不需要 key）。只在查玩家时才加载，缓存 5 分钟：
 *  - SkyHelper 价格表（sky.shiiyu.moe 同一份），缺的用 Bazaar 立即卖出价、Coflnet 最低 BIN 补
 *  - Hypixel 物品资源：名称、图标、升星和开槽消耗
 *  - NEU repo 的 reforge stone 对照表
 */
public final class PriceData {
    private static final String SKYHELPER = "https://raw.githubusercontent.com/SkyHelperBot/Prices/main/pricesV2.json";
    private static final String BAZAAR = "https://api.hypixel.net/v2/skyblock/bazaar";
    private static final String COFL = "https://sky.coflnet.com/api/prices/neu";
    private static final String ITEMS_URL = "https://api.hypixel.net/v2/resources/skyblock/items";
    private static final String REFORGE =
            "https://raw.githubusercontent.com/NotEnoughUpdates/NotEnoughUpdates-REPO/master/constants/reforgestones.json";
    private static final long TTL = 5 * 60_000;

    public record ItemInfo(String name, String category, JsonArray upgradeCosts, JsonArray gemstoneSlots,
                           String tier, String material, int durability, String skin, String model, boolean glowing) {}

    private static final Map<String, Double> SH = new ConcurrentHashMap<>();
    private static final Map<String, Double> BZ = new ConcurrentHashMap<>();
    private static final Map<String, Double> AH = new ConcurrentHashMap<>();
    private static final Map<String, ItemInfo> ITEMS = new ConcurrentHashMap<>();
    private static final Map<String, String> REFORGE_STONES = new ConcurrentHashMap<>();

    private static CompletableFuture<Void> loading;
    private static long loadedAt;

    private PriceData() {}

    /** 价格准备好后完成；单个来源失败不影响其它来源 */
    public static synchronized CompletableFuture<Void> ensure() {
        if (loading != null && (!loading.isDone() || System.currentTimeMillis() - loadedAt < TTL)) return loading;
        CompletableFuture<Void> prices = CompletableFuture.allOf(
                fetch(SKYHELPER, o -> numbers(o, SH)),
                fetch(COFL, o -> numbers(o, AH)),
                fetch(BAZAAR, PriceData::bazaar));
        CompletableFuture<Void> f = ITEMS.isEmpty() || REFORGE_STONES.isEmpty()
                ? CompletableFuture.allOf(prices, fetch(ITEMS_URL, PriceData::items), fetch(REFORGE, PriceData::reforges))
                : prices;
        loading = f.thenRun(() -> {
            // 价格表一个都没拿到时，下次查询马上重试
            loadedAt = SH.isEmpty() ? 0 : System.currentTimeMillis();
        });
        return loading;
    }

    public static boolean ready() { return !SH.isEmpty(); }

    private static CompletableFuture<Void> fetch(String url, java.util.function.Consumer<JsonObject> use) {
        return Http.get(url, null).thenAccept(r -> {
            if (r.ok()) use.accept(r.json());
            else SkyProfileClient.LOGGER.warn("获取 {} 失败：HTTP {}", url, r.status());
        }).exceptionally(t -> {
            SkyProfileClient.LOGGER.warn("获取 {} 失败：{}", url, t.getMessage());
            return null;
        });
    }

    private static void numbers(JsonObject o, Map<String, Double> into) {
        for (Map.Entry<String, JsonElement> e : o.entrySet()) {
            if (e.getValue().isJsonPrimitive()) into.put(e.getKey(), e.getValue().getAsDouble());
        }
    }

    private static void bazaar(JsonObject root) {
        for (Map.Entry<String, JsonElement> e : root.getAsJsonObject("products").entrySet()) {
            JsonObject q = e.getValue().getAsJsonObject().getAsJsonObject("quick_status");
            // 一周没有成交的报价不可信
            if (q == null || q.get("buyMovingWeek").getAsLong() + q.get("sellMovingWeek").getAsLong() <= 0) continue;
            double sell = q.get("sellPrice").getAsDouble();
            if (sell <= 0) sell = q.get("buyPrice").getAsDouble();
            if (sell > 0) BZ.put(e.getKey(), sell);
        }
    }

    private static void items(JsonObject root) {
        for (JsonElement el : root.getAsJsonArray("items")) {
            JsonObject it = el.getAsJsonObject();
            if (!it.has("id")) continue;
            String id = it.get("id").getAsString();
            JsonObject skin = it.has("skin") && it.get("skin").isJsonObject() ? it.getAsJsonObject("skin") : null;
            ITEMS.put(id, new ItemInfo(
                    str(it, "name", id).replaceAll("§.", "").replaceAll("%%[a-z_]+%%", ""), str(it, "category", ""),
                    it.has("upgrade_costs") ? it.getAsJsonArray("upgrade_costs") : null,
                    it.has("gemstone_slots") ? it.getAsJsonArray("gemstone_slots") : null,
                    str(it, "tier", "COMMON"), str(it, "material", "STONE"),
                    it.has("durability") ? it.get("durability").getAsInt() : 0,
                    skin == null ? "" : str(skin, "value", ""), str(it, "item_model", ""), it.has("glowing")));
        }
    }

    private static void reforges(JsonObject o) {
        for (Map.Entry<String, JsonElement> e : o.entrySet()) {
            if (e.getValue().isJsonObject() && e.getValue().getAsJsonObject().has("reforgeName")) {
                REFORGE_STONES.put(normalize(e.getValue().getAsJsonObject().get("reforgeName").getAsString()), e.getKey());
            }
        }
    }

    private static String str(JsonObject o, String k, String def) {
        return o.has(k) && o.get(k).isJsonPrimitive() ? o.get(k).getAsString() : def;
    }

    // ---------------------------------------------------------------- 查询

    /** SkyHelper 单价，没有返回 -1 */
    public static double sh(String tag) { return tag == null ? -1 : SH.getOrDefault(tag, -1.0); }

    public static double ah(String tag) { return tag == null ? -1 : AH.getOrDefault(tag, -1.0); }

    public static Price price(String tag) {
        if (tag == null) return Price.UNKNOWN;
        Double b = BZ.get(tag);
        if (b != null) return new Price(b, Price.Source.BZ);
        double a = ah(tag);
        return a > 0 ? new Price(a, Price.Source.AH) : Price.UNKNOWN;
    }

    public static Price networthPrice(String tag) {
        double v = sh(tag);
        return v > 0 ? new Price(v, BZ.containsKey(tag) ? Price.Source.BZ : Price.Source.AH) : price(tag);
    }

    public static ItemInfo item(String id) { return id == null ? null : ITEMS.get(id); }

    public static String reforgeStone(String modifier) {
        return modifier == null ? null : REFORGE_STONES.get(normalize(modifier));
    }

    public static String displayName(String id) {
        ItemInfo info = item(id);
        if (info != null) return info.name();
        if (id == null) return "?";
        if (id.startsWith("ESSENCE_")) return prettify(id.substring(8)) + " Essence";
        return prettify(id);
    }

    private static String normalize(String s) { return s.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", ""); }

    public static String prettify(String id) {
        if (id == null) return "?";
        StringBuilder sb = new StringBuilder();
        for (String part : id.toLowerCase(Locale.ROOT).split("_")) {
            if (part.isEmpty()) continue;
            if (!sb.isEmpty()) sb.append(' ');
            sb.append(Character.toUpperCase(part.charAt(0))).append(part.substring(1));
        }
        return sb.toString();
    }
}
