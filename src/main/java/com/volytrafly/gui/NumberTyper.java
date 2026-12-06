package com.volytrafly.gui;

import com.mojang.blaze3d.platform.InputConstants;

import java.util.HashMap;
import java.util.Map;

/** typing into a value box. uses named key constants, raw codes differ between libs */
final class NumberTyper {
    private static final int[] KEYS = {
        InputConstants.KEY_0, InputConstants.KEY_1, InputConstants.KEY_2, InputConstants.KEY_3, InputConstants.KEY_4,
        InputConstants.KEY_5, InputConstants.KEY_6, InputConstants.KEY_7, InputConstants.KEY_8, InputConstants.KEY_9,
        InputConstants.KEY_NUMPAD0, InputConstants.KEY_NUMPAD1, InputConstants.KEY_NUMPAD2, InputConstants.KEY_NUMPAD3,
        InputConstants.KEY_NUMPAD4, InputConstants.KEY_NUMPAD5, InputConstants.KEY_NUMPAD6, InputConstants.KEY_NUMPAD7,
        InputConstants.KEY_NUMPAD8, InputConstants.KEY_NUMPAD9, InputConstants.KEY_PERIOD, InputConstants.KEY_MINUS
    };
    private static final char[] CHARS = {
        '0', '1', '2', '3', '4', '5', '6', '7', '8', '9',
        '0', '1', '2', '3', '4', '5', '6', '7', '8', '9', '.', '-'
    };
    private static final int[] CONTROL = {
        InputConstants.KEY_BACKSPACE, InputConstants.KEY_DELETE, InputConstants.KEY_RETURN, InputConstants.KEY_NUMPADENTER
    };

    private final Map<Integer, Boolean> was = new HashMap<>();
    private final StringBuilder buffer = new StringBuilder();
    private boolean fresh;
    private long backspaceSince, backspaceLast;

    // start typing with the current number showing, first key replaces it
    void begin(String current) {
        buffer.setLength(0);
        buffer.append(current);
        fresh = true;
        for (int k : KEYS) was.put(k, down(k));
        for (int k : CONTROL) was.put(k, down(k));
    }

    String text() {
        return buffer.toString();
    }

    // reads the keyboard, true on the frame Enter is pressed
    boolean poll(long nowNanos) {
        for (int i = 0; i < KEYS.length; i++) {
            boolean d = down(KEYS[i]);
            if (d && !pressedBefore(KEYS[i])) typeChar(CHARS[i]);
            was.put(KEYS[i], d);
        }

        boolean back = down(InputConstants.KEY_BACKSPACE);
        boolean backWas = pressedBefore(InputConstants.KEY_BACKSPACE);
        if (back && !backWas) { backspaceSince = backspaceLast = nowNanos; backspace(); }
        else if (back && nowNanos - backspaceSince > 400_000_000L && nowNanos - backspaceLast > 50_000_000L) { backspaceLast = nowNanos; backspace(); }
        was.put(InputConstants.KEY_BACKSPACE, back);

        boolean del = down(InputConstants.KEY_DELETE);
        if (del && !pressedBefore(InputConstants.KEY_DELETE)) { buffer.setLength(0); fresh = false; }
        was.put(InputConstants.KEY_DELETE, del);

        boolean enter = down(InputConstants.KEY_RETURN) || down(InputConstants.KEY_NUMPADENTER);
        boolean enterWas = pressedBefore(InputConstants.KEY_RETURN);
        was.put(InputConstants.KEY_RETURN, enter);
        return enter && !enterWas;
    }

    private boolean pressedBefore(int key) {
        return was.getOrDefault(key, false);
    }

    private static boolean down(int key) {
        return InputConstants.isKeyDown(key);
    }

    private void typeChar(char c) {
        if (fresh) { buffer.setLength(0); fresh = false; }
        if (buffer.length() >= 9) return;
        if (c == '.' && buffer.indexOf(".") >= 0) return;
        if (c == '-' && !buffer.isEmpty()) return;   // only as first char
        buffer.append(c);
    }

    private void backspace() {
        if (fresh) { buffer.setLength(0); fresh = false; }
        else if (!buffer.isEmpty()) buffer.setLength(buffer.length() - 1);
    }
}
