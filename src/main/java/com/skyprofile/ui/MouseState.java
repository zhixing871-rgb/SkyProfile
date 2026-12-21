package com.skyprofile.ui;

import net.minecraft.client.Minecraft;

/**
 * 直接读鼠标状态，不依赖原版鼠标事件。
 *
 * 有些 mod（例如 NoammAddons）会在 MouseHandler.onButton 开头把点击取消掉，
 * 界面就收不到 mouseClicked / mouseReleased；左键状态从 SDL 读，
 * 坐标用 MouseHandler 的（移动事件不受影响）。
 */
public final class MouseState {
    private MouseState() {}

    /** 左键是否按着；读取失败返回 null（调用方只靠原版事件） */
    public static Boolean leftDown() {
        try {
            return (org.lwjgl.sdl.SDLMouse.nSDL_GetMouseState(0L, 0L) & org.lwjgl.sdl.SDLMouse.SDL_BUTTON_LMASK) != 0;
        } catch (Throwable t) {
            return null;
        }
    }

    /** 鼠标的 GUI 坐标 */
    public static double x() {
        Minecraft mc = Minecraft.getInstance();
        return mc.mouseHandler.getScaledXPos(mc.getWindow());
    }

    public static double y() {
        Minecraft mc = Minecraft.getInstance();
        return mc.mouseHandler.getScaledYPos(mc.getWindow());
    }
}
