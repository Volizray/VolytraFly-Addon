package com.volytrafly.gui;

/** stops a rebuilt widget reading a still-held button as a new click */
final class ClickGuard {
    // how long after our click a held button counts as the same click
    private static final long WINDOW_NANOS = 400_000_000L;

    private static long lastHandled = 0;

    private ClickGuard() {}

    // call when a widget acts on a click
    static void handled() {
        lastHandled = System.nanoTime();
    }

    // initial 'button was down' for a new widget, only true during the tail of our own click
    static boolean heldFromOwnClick() {
        return lastHandled != 0 && System.nanoTime() - lastHandled < WINDOW_NANOS
            && leftDown();
    }

    // Meteor can miss the first click after opening, so ask the mouse handler too
    static boolean leftDown() {
        return KeyState.mouseDown(com.mojang.blaze3d.platform.InputConstants.MOUSE_BUTTON_LEFT);
    }
}
