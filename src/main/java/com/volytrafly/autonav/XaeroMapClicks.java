package com.volytrafly.autonav;

import com.volytrafly.VolytraFlyAddon;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.MouseHandler;
import org.lwjgl.sdl.SDLMouse;
import org.lwjgl.system.MemoryStack;

import java.nio.FloatBuffer;

import java.lang.reflect.Field;
import java.util.HashMap;

// picks up clicks on xaero's world map, gives back the block
public final class XaeroMapClicks {
    public record Click(int x, int z) {}

    private static final String SCREEN_CLASS = "xaero.map.gui.GuiMap";
    // field names xaero has used for the hovered block
    private static final String[] HOVER_X_FIELDS = {"mouseBlockPosX"};
    private static final String[] HOVER_Z_FIELDS = {"mouseBlockPosZ"};
    // further apart than this (px) = drag, not click
    private static final double CLICK_SLOP_PIXELS = 6;

    private boolean pressed;
    private String lastLoggedScreen = "";
    private double pressX, pressY;
    private String error;
    private boolean fieldsLogged;
    private final HashMap<String, Field> fieldCache = new HashMap<>();

    // last read error, cleared when taken
    public String takeError() {
        String e = error;
        error = null;
        return e;
    }

    public void reset() {
        pressed = false;
    }

    public Click poll(Minecraft mc, int button) {
        Screen screen = mc.gui.screen();
        if (screen == null || !isMapScreen(screen)) {
            pressed = false;
            logUnrecognisedXaeroScreen(screen);
            return null;
        }

        // 26.3 uses SDL for input
        MouseHandler mouse = mc.mouseHandler;
        boolean sdlDown;
        double sdlCursorX;
        double sdlCursorY;
        try (MemoryStack stack = MemoryStack.stackPush()) {
            FloatBuffer sdlX = stack.mallocFloat(1);
            FloatBuffer sdlY = stack.mallocFloat(1);
            long sdlButtons = SDLMouse.SDL_GetMouseState(sdlX, sdlY);
            // sdl: 1 left, 2 middle, 3 right
            int sdlButton = button == InputConstants.MOUSE_BUTTON_LEFT ? 1
                : button == InputConstants.MOUSE_BUTTON_RIGHT ? 3 : 2;
            sdlDown = (sdlButtons & (1L << (sdlButton - 1))) != 0;
            sdlCursorX = sdlX.get(0);
            sdlCursorY = sdlY.get(0);
        }
        boolean vanillaDown = button == InputConstants.MOUSE_BUTTON_LEFT ? mouse.isLeftPressed()
            : button == InputConstants.MOUSE_BUTTON_RIGHT ? mouse.isRightPressed()
            : mouse.isMiddlePressed();
        boolean down = sdlDown || vanillaDown;
        double[] cursorX = {sdlCursorX}, cursorY = {sdlCursorY};

        if (down) {
            if (!pressed) {
                pressed = true;
                pressX = cursorX[0];
                pressY = cursorY[0];
            }
            return null;
        }

        if (!pressed) return null;
        pressed = false;
        double moved = Math.hypot(cursorX[0] - pressX, cursorY[0] - pressY);
        if (moved > CLICK_SLOP_PIXELS) return null;

        return readHoveredBlock(screen);
    }

    private void logUnrecognisedXaeroScreen(Screen screen) {
        if (screen == null) return;
        String name = screen.getClass().getName();
        if (!name.toLowerCase().contains("xaero") || name.equals(lastLoggedScreen)) return;
        lastLoggedScreen = name;
        VolytraFlyAddon.LOG.warn("Autonav: a Xaero screen is open ({}) but it is not the world map screen this addon looks for ({}).", name, SCREEN_CLASS);
    }

    // cache per screen class, this runs every tick
    private Class<?> lastScreenClass;
    private boolean lastScreenIsMap;

    private boolean isMapScreen(Object screen) {
        Class<?> type = screen.getClass();
        if (type == lastScreenClass) return lastScreenIsMap;
        boolean found = false;
        for (Class<?> c = type; c != null; c = c.getSuperclass()) {
            if (c.getName().equals(SCREEN_CLASS)) { found = true; break; }
        }
        lastScreenClass = type;
        lastScreenIsMap = found;
        return found;
    }

    private Click readHoveredBlock(Object screen) {
        Integer x = readInt(screen, HOVER_X_FIELDS);
        Integer z = readInt(screen, HOVER_Z_FIELDS);
        if (x == null || z == null) {
            error = "I couldn't read the clicked spot from Xaero's World Map (this version of it may have changed) - check the log for details";
            logFieldsOnce(screen);
            return null;
        }
        return new Click(x, z);
    }

    private Integer readInt(Object screen, String[] names) {
        for (String name : names) {
            Field field = findField(screen.getClass(), name);
            if (field == null) continue;
            try {
                Object value = field.get(screen);
                if (value instanceof Number number) return number.intValue();
            } catch (ReflectiveOperationException | RuntimeException ignored) {
                // next name
            }
        }
        return null;
    }

    private Field findField(Class<?> type, String name) {
        String cacheKey = type.getName() + "#" + name;
        if (fieldCache.containsKey(cacheKey)) return fieldCache.get(cacheKey);

        Field found = null;
        for (Class<?> c = type; c != null && found == null; c = c.getSuperclass()) {
            try {
                Field field = c.getDeclaredField(name);
                field.setAccessible(true);
                found = field;
            } catch (NoSuchFieldException | RuntimeException ignored) {
                // check superclass
            }
        }
        fieldCache.put(cacheKey, found);
        return found;
    }

    private void logFieldsOnce(Object screen) {
        if (fieldsLogged) return;
        fieldsLogged = true;

        StringBuilder sb = new StringBuilder("Could not find the hovered-block fields on ").append(screen.getClass().getName()).append(". Fields found:");
        for (Class<?> c = screen.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
            for (Field field : c.getDeclaredFields()) {
                sb.append("\n  ").append(c.getSimpleName()).append('.').append(field.getName()).append(" : ").append(field.getType().getSimpleName());
            }
        }
        VolytraFlyAddon.LOG.warn(sb.toString());
    }
}
