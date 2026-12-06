package com.volytrafly.gui;

import meteordevelopment.meteorclient.MeteorClient;
import org.lwjgl.sdl.SDLMouse;
import org.lwjgl.system.MemoryStack;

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

    // Meteor can miss the first click after opening, on 26.3 check SDL too
    static boolean leftDown() {
        boolean sdlDown = false;
        try (MemoryStack stack = MemoryStack.stackPush()) {
            long buttons = SDLMouse.SDL_GetMouseState(stack.mallocFloat(1), stack.mallocFloat(1));
            sdlDown = (buttons & 1L) != 0;   // SDL: 1 = left
        } catch (LinkageError | RuntimeException ignored) {
            // SDL not available; the mouse handler check below covers it
        }
        return sdlDown || MeteorClient.mc.mouseHandler.isLeftPressed();
    }
}
