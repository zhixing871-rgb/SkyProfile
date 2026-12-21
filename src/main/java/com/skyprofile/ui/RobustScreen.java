package com.skyprofile.ui;

import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.input.MouseButtonInfo;
import net.minecraft.network.chat.Component;

/**
 * 鼠标点击不会被别的 mod 吞掉的界面基类。
 *
 * 有些 mod（例如 NoammAddons）会在 MouseHandler.onButton 开头取消鼠标点击，
 * 这时界面的按钮、输入框、拖动全都收不到事件。这里每帧从 SDL 读左键状态：
 * 检测到按下但原版事件没有送到（MouseHandler 在 mouseClicked 前一定会先调 afterMouseAction），
 * 就自己生成 mouseClicked / mouseDragged / mouseReleased，走和原版完全一样的处理逻辑。
 */
public abstract class RobustScreen extends Screen {
    private long frame;
    /** 原版按下事件送到时，记下"本帧"的编号 */
    private long realPressFrame = -1;
    private boolean wasDown;
    /** 当前这次按下是我们补发的（之后的拖动 / 松开也由我们补发） */
    private boolean synthetic;
    private double lastX, lastY;

    protected RobustScreen(Component title) {
        super(title);
    }

    @Override
    public void afterMouseAction() {
        super.afterMouseAction();
        realPressFrame = frame + 1; // 输入事件在本帧渲染之前处理
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float delta) {
        pollMouse();
        super.extractRenderState(g, mouseX, mouseY, delta);
    }

    private void pollMouse() {
        frame++;
        Boolean state = MouseState.leftDown();
        if (state == null) return;
        boolean down = state;
        double x = MouseState.x(), y = MouseState.y();
        MouseButtonInfo left = new MouseButtonInfo(InputConstants.MOUSE_BUTTON_LEFT, 0);
        if (down && !wasDown) {
            synthetic = realPressFrame != frame;
            if (synthetic) mouseClicked(new MouseButtonEvent(x, y, left), false);
        } else if (down && synthetic && (x != lastX || y != lastY)) {
            mouseDragged(new MouseButtonEvent(x, y, left), x - lastX, y - lastY);
        } else if (!down && wasDown && synthetic) {
            mouseReleased(new MouseButtonEvent(x, y, left));
            synthetic = false;
        }
        wasDown = down;
        lastX = x;
        lastY = y;
    }
}
