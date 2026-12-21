package com.skyprofile.data;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.skyprofile.Config;
import com.skyprofile.L;
import com.skyprofile.SkyProfileClient;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.core.HolderLookup;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;

/** 查玩家：名字 → UUID（Mojang）→ SkyBlock 存档（Hypixel，需要 key） */
public final class Api {
    private static final String HYPIXEL = "https://api.hypixel.net/v2/";
    private static final String MOJANG = "https://api.mojang.com/users/profiles/minecraft/";
    private static final long TTL = 3 * 60_000;

    private static final Executor WORKER = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "SkyProfile-Worker");
        t.setDaemon(true);
        return t;
    });

    /** 给玩家看的错误；needKey = 要先设置 / 更换 key */
    public static final class Failure extends RuntimeException {
        public final boolean needKey;

        Failure(String msg, boolean needKey) {
            super(msg, null, false, false);
            this.needKey = needKey;
        }
    }

    /** 一个存档；内容第一次打开时才解析 */
    public static final class Entry {
        public final String id, cuteName, mode;
        public final boolean selected;
        private final JsonObject json;
        private final String uuid;
        private CompletableFuture<Profile> parsed;

        Entry(JsonObject json, String uuid) {
            this.json = json;
            this.uuid = uuid;
            id = Profile.str(json, "profile_id");
            cuteName = Profile.str(json, "cute_name");
            mode = Profile.str(json, "game_mode");
            selected = Profile.bool(json, "selected");
        }

        public synchronized CompletableFuture<Profile> load(HolderLookup.Provider reg) {
            if (parsed == null || parsed.isCompletedExceptionally()) {
                parsed = museum(id, uuid).thenCombineAsync(PriceData.ensure(), (mu, v) -> Profile.parse(json, uuid, mu, reg), WORKER);
            }
            return parsed;
        }
    }

    public record Player(String name, UUID uuid, List<Entry> profiles, long time) {
        public int selected() {
            for (int i = 0; i < profiles.size(); i++) if (profiles.get(i).selected) return i;
            return 0;
        }
    }

    private static final Map<String, Player> CACHE = new ConcurrentHashMap<>();

    private Api() {}

    public static CompletableFuture<Player> find(String name) {
        String key = name.toLowerCase(Locale.ROOT);
        Player c = CACHE.get(key);
        if (c != null && System.currentTimeMillis() - c.time < TTL) return CompletableFuture.completedFuture(c);
        if (fixture() == null && Config.get().apiKey.isBlank()) {
            return CompletableFuture.failedFuture(new Failure(L.t("还没有设置 Hypixel API key", "No Hypixel API key set"), true));
        }
        PriceData.ensure();
        return uuid(name).thenCompose(id -> {
            String u = Profile.str(id, "id");
            return hypixel("skyblock/profiles?uuid=" + u).thenApplyAsync(root -> {
                List<Entry> l = new ArrayList<>();
                if (root.get("profiles") instanceof JsonArray a) {
                    for (JsonElement e : a) {
                        // 只是被邀请、还没接受的存档不算
                        JsonObject member = Profile.obj(Profile.obj(e.getAsJsonObject(), "members"), u);
                        JsonObject inv = Profile.obj(Profile.obj(member, "profile"), "coop_invitation");
                        if (inv.has("confirmed") && !Profile.bool(inv, "confirmed")) continue;
                        l.add(new Entry(e.getAsJsonObject(), u));
                    }
                }
                if (l.isEmpty()) throw new Failure(L.t("这个玩家没有 SkyBlock 存档", "This player has no SkyBlock profile"), false);
                Player p = new Player(Profile.str(id, "name"), dashed(u), l, System.currentTimeMillis());
                CACHE.put(key, p);
                return p;
            }, WORKER);
        });
    }

    private static CompletableFuture<JsonObject> uuid(String name) {
        if (fixture() != null) return CompletableFuture.completedFuture(readFixture("uuid.json"));
        return Http.get(MOJANG + name, null).thenApply(r -> {
            if (r.status() == 404 || r.status() == 204) throw new Failure(L.t("没有叫 " + name + " 的玩家", "No player named " + name), false);
            if (!r.ok()) throw new Failure(L.t("查询玩家名失败", "Name lookup failed") + " (Mojang " + r.status() + ")", false);
            return r.json();
        });
    }

    /** 博物馆拿不到（没开 API、限流）就当没有 */
    private static CompletableFuture<JsonObject> museum(String profile, String uuid) {
        return hypixel("skyblock/museum?profile=" + profile)
                .thenApply(o -> Profile.obj(Profile.obj(o, "members"), uuid))
                .exceptionally(t -> {
                    SkyProfileClient.LOGGER.info("没有取到博物馆数据：{}", t.getMessage());
                    return new JsonObject();
                });
    }

    private static CompletableFuture<JsonObject> hypixel(String path) {
        if (fixture() != null) {
            return CompletableFuture.completedFuture(readFixture(path.startsWith("skyblock/museum") ? "museum.json" : "profiles.json"));
        }
        return Http.get(HYPIXEL + path, Config.get().apiKey).thenApply(r -> {
            if (r.ok()) return r.json();
            if (r.status() == 403) throw new Failure(L.t("API key 无效或已过期", "The API key is invalid or expired"), true);
            if (r.status() == 429) throw new Failure(L.t("查得太快了，过一会儿再试", "Rate limited, try again later"), false);
            throw new Failure("Hypixel API: HTTP " + r.status(), false);
        });
    }

    public static Failure failure(Throwable t) {
        while (t instanceof CompletionException && t.getCause() != null) t = t.getCause();
        if (t instanceof Failure f) return f;
        SkyProfileClient.LOGGER.warn("查询失败", t);
        return new Failure(L.t("出错了：", "Error: ") + t.getClass().getSimpleName()
                + (t.getMessage() == null ? "" : " " + t.getMessage()), false);
    }

    private static UUID dashed(String u) {
        return UUID.fromString(u.replaceFirst("(.{8})(.{4})(.{4})(.{4})(.{12})", "$1-$2-$3-$4-$5"));
    }

    // ---- 仅开发环境：SKYPROFILE_FIXTURE 指向一个文件夹时，从里面读玩家数据

    private static Path fixture() {
        String f = FabricLoader.getInstance().isDevelopmentEnvironment() ? System.getenv("SKYPROFILE_FIXTURE") : null;
        return f == null ? null : Path.of(f);
    }

    private static JsonObject readFixture(String name) {
        try {
            return JsonParser.parseString(Files.readString(fixture().resolve(name))).getAsJsonObject();
        } catch (Exception e) {
            throw new CompletionException(e);
        }
    }
}
