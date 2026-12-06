package com.volytrafly.gui;

import meteordevelopment.meteorclient.gui.GuiTheme;

/** one line of text, scrolls back and forth if too long */
final class TickerText {
    // seconds resting at each end, chars per second sliding
    private static final double HOLD = 1.2, SPEED = 14;

    private String text = "";
    private long since;

    // part of the text to draw now, never wider than maxWidth
    String view(GuiTheme theme, String full, double maxWidth) {
        if (full == null || full.isEmpty() || maxWidth <= 0) return "";
        if (width(theme, full) <= maxWidth) return full;
        if (!full.equals(text)) {
            text = full;
            since = System.nanoTime();
        }
        int n = full.length();
        // last start position that still has the end on screen
        int lo = 0, hi = n - 1;
        while (lo < hi) {
            int mid = (lo + hi) >>> 1;
            if (width(theme, full.substring(mid)) <= maxWidth) hi = mid;
            else lo = mid + 1;
        }
        int last = lo;
        double travel = last / SPEED;
        double t = ((System.nanoTime() - since) / 1.0e9) % (HOLD * 2 + travel);
        int start = t < HOLD ? 0 : t < HOLD + travel ? (int) ((t - HOLD) * SPEED) : last;
        start = Math.max(0, Math.min(start, last));
        // most that fits from there
        int a = start + 1, b = n;
        while (a < b) {
            int mid = (a + b + 1) >>> 1;
            if (width(theme, full.substring(start, mid)) <= maxWidth) a = mid;
            else b = mid - 1;
        }
        return full.substring(start, a);
    }

    private static double width(GuiTheme theme, String s) {
        return theme.textWidth(s, s.length(), false);
    }
}
