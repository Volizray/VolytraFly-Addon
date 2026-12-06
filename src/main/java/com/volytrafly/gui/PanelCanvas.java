package com.volytrafly.gui;

import meteordevelopment.meteorclient.gui.GuiTheme;
import meteordevelopment.meteorclient.gui.renderer.GuiRenderer;
import meteordevelopment.meteorclient.utils.render.color.Color;
import meteordevelopment.meteorclient.utils.render.color.SettingColor;

import java.util.Locale;

/** preview drawing helpers. colours go through fade() so switched-off ones dim */
public final class PanelCanvas {
    private static final String[] ELYTRA = {
        "XX.....XX",
        ".XXX.XXX.",
        "..XXXXX..",
        "...XXX...",
        "....X...."
    };

    private final GuiRenderer r;
    private final GuiTheme theme;
    public final double u, th, tth, clock, dt, fade;
    public final SettingColor primary, secondary;

    // same warning red as the speed graph
    public static final SettingColor WARNING = new SettingColor(255, 70, 70, 255);

    // neutral grey for things that aren't VolytraFly colours (the 'other entities' option)
    public static final SettingColor GREY = new SettingColor(175, 175, 175, 255);

    // colours a row or preview shape can take, from VolytraFly's palette
    public enum Accent { PRIMARY, SOFT, WARNING, SECONDARY, OTHER }

    PanelCanvas(GuiRenderer r, GuiTheme theme, double clock, double dt, SettingColor primary, SettingColor secondary, double fade) {
        this.r = r;
        this.theme = theme;
        this.u = theme.scale(1);
        this.th = theme.textHeight();
        this.tth = theme.textHeight(true);
        this.clock = clock;
        this.dt = dt;
        this.primary = primary;
        this.secondary = secondary;
        this.fade = fade;
    }

    public static SettingColor resolve(Accent accent, SettingColor primary, SettingColor secondary) {
        if (accent == null) return primary;
        return switch (accent) {
            case PRIMARY -> primary;
            case SOFT -> new SettingColor(mix(primary.r, 255, 0.5), mix(primary.g, 255, 0.5), mix(primary.b, 255, 0.5), 255);
            case WARNING -> WARNING;
            case SECONDARY -> secondary;
            case OTHER -> GREY;
        };
    }

    // speedometer colour: primary, turning secondary over the last quarter of top speed
    public SettingColor zone(double fraction) {
        double t = Math.max(0, Math.min(1, (fraction - 0.75) / 0.25));
        return new SettingColor(mix(primary.r, secondary.r, t), mix(primary.g, secondary.g, t), mix(primary.b, secondary.b, t), 255);
    }

    // colours (new object each time, renderer may keep text colours till frame end)

    public Color rgb(int red, int green, int blue, int alpha) {
        return new Color(red, green, blue, clamp((int) (alpha * fade)));
    }

    public Color rgb(SettingColor c, int alpha) {
        return rgb(c.r, c.g, c.b, alpha);
    }

    public Color whiten(SettingColor c, double amount, int alpha) {
        return rgb(mix(c.r, 255, amount), mix(c.g, 255, amount), mix(c.b, 255, amount), alpha);
    }

    private static int mix(int from, int to, double t) {
        return (int) Math.round(from + (to - from) * t);
    }

    private static int clamp(int a) {
        return Math.max(0, Math.min(255, a));
    }

    // shapes

    // everything is clipped to the picture box when one is set
    private boolean clipped;
    private double clipL, clipT, clipR, clipB;

    public PanelCanvas clip(double x, double y, double w, double h) {
        clipped = true;
        clipL = x;
        clipT = y;
        clipR = x + w;
        clipB = y + h;
        return this;
    }

    private void q(double x, double y, double w, double h, Color c) {
        if (clipped) {
            double l = Math.max(x, clipL), t = Math.max(y, clipT), rr = Math.min(x + w, clipR), b = Math.min(y + h, clipB);
            if (rr <= l || b <= t) return;
            x = l;
            y = t;
            w = rr - l;
            h = b - t;
        }
        r.quad(x, y, w, h, c);
    }

    // text cut with '..' at the box's right edge, skipped if it starts outside
    private String clipText(String s, double x, double y, boolean title) {
        if (!clipped) return s;
        if (x >= clipR || y + th <= clipT || y >= clipB || s.isEmpty()) return null;
        if (x + theme.textWidth(s, s.length(), title) <= clipR) return s;
        String cut = s;
        while (cut.length() > 1 && x + theme.textWidth(cut + "..", cut.length() + 2, title) > clipR) cut = cut.substring(0, cut.length() - 1);
        return cut + "..";
    }

    public void quad(double x, double y, double w, double h, Color c) {
        q(x, y, w, h, c);
    }

    public void outline(double x, double y, double w, double h, double t, Color c) {
        q(x, y, w, t, c);
        q(x, y + h - t, w, t, c);
        q(x, y, t, h, c);
        q(x + w - t, y, t, h, c);
    }

    public void dashedH(double x, double y, double w, double dash, double gap, double thick, Color c) {
        for (double d = 0; d < w; d += dash + gap) q(x + d, y, Math.min(dash, w - d), thick, c);
    }

    public void dashedV(double x, double y, double h, double dash, double gap, double thick, Color c) {
        for (double d = 0; d < h; d += dash + gap) q(x, y + d, thick, Math.min(dash, h - d), c);
    }

    // filled circle from thin horizontal slices
    public void disc(double cx, double cy, double rad, Color c) {
        for (double dy = -rad; dy < rad; dy += u) {
            double half = Math.sqrt(Math.max(0, rad * rad - (dy + u / 2) * (dy + u / 2)));
            q(cx - half, cy + dy, half * 2, u, c);
        }
    }

    // dotted circle outline
    public void ring(double cx, double cy, double rad, double dot, Color c) {
        int n = Math.max(24, (int) (rad * 1.6));
        for (int i = 0; i < n; i++) {
            double a = i * 2 * Math.PI / n;
            q(cx + Math.cos(a) * rad - dot / 2, cy + Math.sin(a) * rad - dot / 2, dot, dot, c);
        }
    }

    // pixel elytra from the speed graphs, centred on cx,cy
    public void elytra(double cx, double cy, double px, SettingColor col) {
        for (int row = 0; row < ELYTRA.length; row++)
            for (int c = 0; c < ELYTRA[row].length(); c++)
                if (ELYTRA[row].charAt(c) == 'X') {
                    double qx = cx - ELYTRA[row].length() * px / 2 + c * px, qy = cy - ELYTRA.length * px / 2 + row * px;
                    q(qx - u, qy - u, px + 2 * u, px + 2 * u, rgb(col, 40));
                    q(qx, qy, px, px, whiten(col, 0.7, 255));
                }
    }

    // text

    public void text(String s, double x, double y, Color c) {
        String shown = clipText(s, x, y, false);
        if (shown != null) r.text(shown, x, y, c, false);
    }

    public double textWidth(String s) {
        return theme.textWidth(s);
    }

    // big speed number + unit, right aligned to rightX like the speedometer
    public void reading(String value, String unit, double rightX, double topY, SettingColor col) {
        double rwid = theme.textWidth(value, value.length(), true), uwid = theme.textWidth(unit);
        double vx = rightX - rwid - uwid - u * 6;
        String v = clipText(value, vx, topY, true), un = clipText(unit, rightX - uwid, topY + tth - th, false);
        if (v != null) r.text(v, vx, topY, whiten(col, 0.55, 255), true);
        if (un != null) r.text(un, rightX - uwid, topY + tth - th, rgb(col, 200), false);
    }

    // numbers

    // blocks/tick to blocks/s: 14.999 -> 300
    public static String bps(double perTick) {
        return String.format(Locale.ROOT, "%.1f", perTick * 20).replaceAll("\\.0$", "");
    }

    // 10 not 10.000
    public static String number(double v) {
        String s = String.format(Locale.ROOT, "%.3f", v).replaceAll("0+$", "");
        return s.endsWith(".") ? s.substring(0, s.length() - 1) : s;
    }
}
