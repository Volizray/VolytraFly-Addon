package com.volytrafly.gui;

import com.mojang.blaze3d.platform.InputConstants;
import meteordevelopment.meteorclient.utils.misc.input.Input;

import static meteordevelopment.meteorclient.MeteorClient.mc;

/** "is this key held", keeps the input API in one place (1.21.11 uses GLFW) */
public final class KeyState {
    private KeyState() {}

    public static boolean isDown(int key) {
        return InputConstants.isKeyDown(mc.getWindow(), key);
    }

    // GLFW through Meteor works with screens open, game's handler as backup
    public static boolean mouseDown(int button) {
        boolean glfw = false;
        try {
            glfw = Input.isButtonPressed(button);
        } catch (RuntimeException ignored) {
            // fall back to the handler below
        }
        if (glfw) return true;
        var handler = mc.mouseHandler;
        return button == InputConstants.MOUSE_BUTTON_LEFT ? handler.isLeftPressed()
            : button == InputConstants.MOUSE_BUTTON_RIGHT ? handler.isRightPressed()
            : handler.isMiddlePressed();
    }
}
