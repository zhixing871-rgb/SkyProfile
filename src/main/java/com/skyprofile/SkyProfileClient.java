package com.skyprofile;

import com.mojang.brigadier.arguments.StringArgumentType;
import com.skyprofile.ui.PvScreen;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.network.chat.Component;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Locale;
import java.util.function.Supplier;

import static net.fabricmc.fabric.api.client.command.v2.ClientCommands.argument;
import static net.fabricmc.fabric.api.client.command.v2.ClientCommands.literal;

public class SkyProfileClient implements ClientModInitializer {
    public static final Logger LOGGER = LoggerFactory.getLogger("SkyProfile");
    private static Supplier<Screen> pendingScreen;

    @Override
    public void onInitializeClient() {
        ClientCommandRegistrationCallback.EVENT.register((d, ctx) -> {
            d.register(literal("pvf")
                    .executes(c -> open(Minecraft.getInstance().getUser().getName()))
                    .then(argument("ign", StringArgumentType.word()).suggests((c, b) -> {
                        Minecraft mc = Minecraft.getInstance();
                        String typed = b.getRemainingLowerCase();
                        if (mc.getConnection() != null) {
                            for (PlayerInfo p : mc.getConnection().getOnlinePlayers()) {
                                String n = p.getProfile().name();
                                // Hypixel 的 Tab 列表里有很多 "!A-a" 这种占位名字
                                if (isName(n) && n.toLowerCase(Locale.ROOT).startsWith(typed)) b.suggest(n);
                            }
                        }
                        return b.buildFuture();
                    }).executes(c -> open(StringArgumentType.getString(c, "ign")))));
            d.register(literal("pvfkey").then(argument("key", StringArgumentType.word()).executes(c -> {
                String k = StringArgumentType.getString(c, "key");
                chat(setKey(k) ? "§a" + L.t("API key 已保存，用 /pvf <IGN> 查看玩家", "API key saved, use /pvf <IGN>")
                        : "§c" + L.t("这不像一个 API key", "That does not look like an API key"));
                return 1;
            })));
            d.register(literal("pvflang").then(argument("lang", StringArgumentType.word())
                    .suggests((c, b) -> b.suggest("cn").suggest("en").buildFuture()).executes(c -> {
                        Config.get().lang = StringArgumentType.getString(c, "lang").equals("en") ? "en" : "cn";
                        Config.save();
                        chat("§a" + L.t("语言：中文", "Language: English"));
                        return 1;
                    })));
        });
        ClientTickEvents.END_CLIENT_TICK.register(mc -> {
            // 指令执行时聊天框还开着，下一 tick 再打开界面
            Supplier<Screen> s = pendingScreen;
            if (s != null) {
                pendingScreen = null;
                mc.gui.setScreen(s.get());
            }
        });
        DevTest.register();
    }

    public static boolean isName(String n) {
        return n.matches("[A-Za-z0-9_]{1,16}");
    }

    private static int open(String name) {
        if (!isName(name)) {
            chat("§c" + L.t("名字格式不对：", "Invalid name: ") + name);
            return 0;
        }
        pendingScreen = () -> new PvScreen(name);
        return 1;
    }

    public static boolean setKey(String key) {
        String k = key.trim();
        if (!k.matches("[0-9a-fA-F]{8}(-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}")) return false;
        Config.get().apiKey = k;
        Config.save();
        return true;
    }

    static void chat(String msg) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player != null) mc.player.sendSystemMessage(Component.literal("§6[SkyProfile] " + msg));
    }
}
