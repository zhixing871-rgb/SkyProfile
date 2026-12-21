package com.skyprofile;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.fabricmc.loader.api.FabricLoader;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/** 配置，保存在 .minecraft/config/skyprofile.json */
public final class Config {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final Path DIR = FabricLoader.getInstance().getConfigDir();
    private static final Path PATH = DIR.resolve("skyprofile.json");

    /** Hypixel API key，只发给 api.hypixel.net */
    public String apiKey = "";
    public String lang = "cn";

    private static Config instance;

    public static synchronized Config get() {
        if (instance == null) {
            try {
                if (Files.exists(PATH)) instance = GSON.fromJson(Files.readString(PATH, StandardCharsets.UTF_8), Config.class);
            } catch (Exception e) {
                SkyProfileClient.LOGGER.warn("读取 skyprofile.json 失败，使用默认配置");
            }
            if (instance == null) instance = new Config();
            if (instance.apiKey == null) instance.apiKey = "";
            if (!"en".equals(instance.lang)) instance.lang = "cn";
        }
        return instance;
    }

    public static synchronized void save() {
        try {
            Files.createDirectories(DIR);
            Files.writeString(PATH, GSON.toJson(get()), StandardCharsets.UTF_8);
        } catch (Exception e) {
            SkyProfileClient.LOGGER.warn("保存 skyprofile.json 失败", e);
        }
    }

    /** 装了 SkyPrice 时，玩家点按钮可以沿用那边填过的 key；没有返回空 */
    public static String skyPriceKey() {
        try {
            Path p = DIR.resolve("skyprice.json");
            if (!Files.exists(p)) return "";
            JsonObject o = JsonParser.parseString(Files.readString(p, StandardCharsets.UTF_8)).getAsJsonObject();
            return o.has("activeKey") ? o.get("activeKey").getAsString().trim() : "";
        } catch (Exception e) {
            return "";
        }
    }
}
