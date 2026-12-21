package com.skyprofile;

import com.skyprofile.ui.PvScreen;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Screenshot;

/** 仅开发环境：设置 SKYPROFILE_FIXTURE 后进世界，自动打开界面、逐页截图、退出 */
final class DevTest {
    private DevTest() {}

    static void register() {
        if (!FabricLoader.getInstance().isDevelopmentEnvironment() || System.getenv("SKYPROFILE_FIXTURE") == null) return;
        int[] t = {0};
        PvScreen[] s = {null};
        ClientTickEvents.END_CLIENT_TICK.register(mc -> {
            if (mc.player == null) return;
            int n = ++t[0];
            if (n == 60) mc.gui.setScreen(s[0] = new PvScreen("Tester"));
            if (n < 400) return;
            int step = (n - 400) / 20;
            if ((n - 400) % 20 == 0 && !s[0].devView(step)) mc.stop();
            if ((n - 400) % 20 == 12) Screenshot.grab(mc, false);
        });
    }
}
