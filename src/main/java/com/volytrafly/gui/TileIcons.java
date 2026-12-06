package com.volytrafly.gui;

import meteordevelopment.meteorclient.utils.render.color.Color;
import meteordevelopment.meteorclient.utils.render.color.SettingColor;

/** Little animated icons for tile tops, move when on, dim when off */
public final class TileIcons {
    private TileIcons() {}

    // fixed colour per icon instead of the menu colour
    public static PanelSetting.Icon tint(PanelSetting.Icon icon, int r, int g, int b) {
        SettingColor own = new SettingColor(r, g, b, 255);
        return (c, cx, cy, s, unusedColour, k, t) -> icon.draw(c, cx, cy, s, own, k, t);
    }

    private static Color dim(PanelCanvas c, SettingColor col, int alpha, double k) {
        return c.rgb(col, (int) (alpha * k));
    }

    private static Color lit(PanelCanvas c, SettingColor col, double amount, int alpha, double k) {
        return c.whiten(col, amount, (int) (alpha * k));
    }

    private static void line(PanelCanvas c, double x0, double y0, double x1, double y1, double thick, Color color) {
        double dx = x1 - x0, dy = y1 - y0, len = Math.sqrt(dx * dx + dy * dy);
        int n = Math.max(1, (int) Math.ceil(len / (thick * 0.7)));
        for (int i = 0; i <= n; i++) {
            double f = (double) i / n;
            c.quad(x0 + dx * f - thick / 2, y0 + dy * f - thick / 2, thick, thick, color);
        }
    }

    // dial, needle swings, last part red
    public static PanelSetting.Icon speedometer() {
        return (c, cx, cy, s, col, k, t) -> {
            double u = c.u, rad = s * 0.42, mid = cy + s * 0.18;
            double a0 = Math.toRadians(210), a1 = Math.toRadians(-30);
            for (int i = 0; i <= 16; i++) {
                double ang = a0 + (a1 - a0) * i / 16;
                Color dot = i >= 13 ? c.rgb(PanelCanvas.WARNING, (int) (230 * k)) : dim(c, col, 230, k);
                c.quad(cx + Math.cos(ang) * rad - u, mid - Math.sin(ang) * rad - u, 2 * u, 2 * u, dot);
            }
            double f = 0.5 + 0.45 * Math.sin(t * 1.7), ang = a0 + (a1 - a0) * f;
            line(c, cx, mid, cx + Math.cos(ang) * rad * 0.82, mid - Math.sin(ang) * rad * 0.82, u * 1.6, lit(c, col, 0.6, 255, k));
            c.disc(cx, mid, u * 2.2, lit(c, col, 0.8, 255, k));
        };
    }

    // tank that drains and refills, red when low
    public static PanelSetting.Icon fuelGauge() {
        return (c, cx, cy, s, col, k, t) -> {
            double u = c.u, w = s * 0.5, h = s * 0.78, x = cx - w / 2, y = cy - h / 2 + u;
            c.quad(cx - w * 0.22, y - u * 2, w * 0.44, u * 2, dim(c, col, 230, k));
            c.outline(x, y, w, h, u, dim(c, col, 230, k));
            double level = 0.5 + 0.42 * Math.sin(t * 1.1);
            double fh = (h - u * 4) * level;
            SettingColor fill = level < 0.28 ? PanelCanvas.WARNING : col;
            c.quad(x + u * 2, y + h - u * 2 - fh, w - u * 4, fh, c.rgb(fill, (int) (70 * k)));
            c.quad(x + u * 2, y + h - u * 2 - fh, w - u * 4, u * 1.5, c.whiten(fill, 0.6, (int) (255 * k)));
        };
    }

    // three lights blinking
    public static PanelSetting.Icon switches() {
        return (c, cx, cy, s, col, k, t) -> {
            double u = c.u, rad = s * 0.12;
            for (int i = 0; i < 3; i++) {
                double lx = cx + (i - 1) * s * 0.32;
                if (Math.sin(t * 2.2 + i * 2.1) > 0) {
                    c.disc(lx, cy, rad + u * 2, dim(c, col, 40, k));
                    c.disc(lx, cy, rad, lit(c, col, 0.5, 255, k));
                } else {
                    c.ring(lx, cy, rad, u * 1.2, dim(c, col, 150, k));
                }
            }
        };
    }

    // speech bubble, three bouncing dots
    public static PanelSetting.Icon assistant() {
        return (c, cx, cy, s, col, k, t) -> {
            double u = c.u, w = s * 0.86, h = s * 0.54, x = cx - w / 2, y = cy - h / 2 - u * 2;
            c.outline(x, y, w, h, u, dim(c, col, 230, k));
            c.quad(x + u * 5, y + h, u * 3, u * 2, dim(c, col, 230, k));
            c.quad(x + u * 3, y + h + u * 2, u * 3, u * 2, dim(c, col, 230, k));
            for (int i = 0; i < 3; i++) {
                double bounce = Math.abs(Math.sin(t * 3 - i * 0.7)) * u * 3;
                c.disc(cx + (i - 1) * s * 0.22, y + h / 2 + u * 1.5 - bounce, u * 1.7, lit(c, col, 0.5, 255, k));
            }
        };
    }

    // player + target ring where they'll be soon (slashed when friends are left out)
    public static PanelSetting.Icon futureSight(java.util.function.BooleanSupplier ignoringFriends) {
        return (c, cx, cy, s, col, k, t) -> {
            double u = c.u, y = cy + s * 0.05;
            c.dashedH(cx - s * 0.46, y, s * 0.92, u * 2, u * 2, u, dim(c, col, 90, k));
            double px = cx - s * 0.36 + ((t * 0.45) % 1.0) * s * 0.26, gx = px + s * 0.3, rad = u * 4.5;
            c.disc(px, y, u * 3, lit(c, col, 0.5, 255, k));
            c.ring(gx, y, rad, u * 1.2, dim(c, col, 230, k));
            c.quad(gx - rad - u * 2, y - u * 0.5, u * 3, u, dim(c, col, 230, k));
            c.quad(gx + rad - u, y - u * 0.5, u * 3, u, dim(c, col, 230, k));
            c.quad(gx - u * 0.5, y - rad - u * 2, u, u * 3, dim(c, col, 230, k));
            c.quad(gx - u * 0.5, y + rad - u, u, u * 3, dim(c, col, 230, k));
            // friends left out: warning slash over it
            if (ignoringFriends.getAsBoolean()) {
                double pulse = 0.65 + 0.35 * Math.sin(t * 3);
                line(c, cx - s * 0.33, cy + s * 0.35, cx + s * 0.33, cy - s * 0.31, u * 1.6, c.rgb(PanelCanvas.WARNING, (int) (255 * pulse * k)));
            }
        };
    }

    // dotted route, marker travelling to the end
    public static PanelSetting.Icon autonavRoute() {
        double[][] pts = {{-0.42, 0.3}, {-0.14, 0.3}, {-0.04, 0.04}, {0.14, -0.22}, {0.42, -0.22}};
        return (c, cx, cy, s, col, k, t) -> {
            double u = c.u, total = 0;
            double[] seg = new double[pts.length - 1];
            for (int i = 0; i < seg.length; i++) {
                seg[i] = Math.hypot(pts[i + 1][0] - pts[i][0], pts[i + 1][1] - pts[i][1]);
                total += seg[i];
                line(c, cx + pts[i][0] * s, cy + pts[i][1] * s, cx + pts[i + 1][0] * s, cy + pts[i + 1][1] * s, u * 1.2, dim(c, col, 110, k));
            }
            c.quad(cx + pts[pts.length - 1][0] * s - u * 2.5, cy + pts[pts.length - 1][1] * s - u * 2.5, u * 5, u * 5, dim(c, col, 255, k));
            c.disc(cx + pts[0][0] * s, cy + pts[0][1] * s, u * 2, dim(c, col, 200, k));
            double want = ((t * 0.4) % 1.0) * total;
            for (int i = 0; i < seg.length; i++) {
                if (want <= seg[i]) {
                    double f = seg[i] == 0 ? 0 : want / seg[i];
                    double mx = cx + (pts[i][0] + (pts[i + 1][0] - pts[i][0]) * f) * s, my = cy + (pts[i][1] + (pts[i + 1][1] - pts[i][1]) * f) * s;
                    c.disc(mx, my, u * 4, dim(c, col, 50, k));
                    c.disc(mx, my, u * 2.4, lit(c, col, 0.7, 255, k));
                    break;
                }
                want -= seg[i];
            }
        };
    }

    // bar filling on repeat
    public static PanelSetting.Icon progressBar() {
        return (c, cx, cy, s, col, k, t) -> {
            double u = c.u, w = s * 0.92, h = s * 0.28, x = cx - w / 2, y = cy - h / 2;
            c.outline(x, y, w, h, u, dim(c, col, 230, k));
            double fw = (w - u * 4) * ((t * 0.35) % 1.0);
            c.quad(x + u * 2, y + u * 2, fw, h - u * 4, dim(c, col, 70, k));
            c.quad(x + u * 2, y + u * 2, fw, h - u * 4, dim(c, col, 120, k));
            c.quad(x + u * 2 + fw - u * 1.5, y + u * 2, u * 1.5, h - u * 4, lit(c, col, 0.7, 255, k));
        };
    }

    // chunk grid, loaded area grows out, edge outlined
    public static PanelSetting.Icon mapping() {
        return (c, cx, cy, s, col, k, t) -> {
            double u = c.u, pitch = s * 0.19, cell = pitch - u * 1.5;
            int radius = (int) ((t * 0.9) % 3);
            for (int j = 0; j < 5; j++)
                for (int i = 0; i < 5; i++) {
                    int d = Math.max(Math.abs(i - 2), Math.abs(j - 2));
                    double x = cx + (i - 2) * pitch - cell / 2, y = cy + (j - 2) * pitch - cell / 2;
                    if (d > radius) c.outline(x, y, cell, cell, u * 0.8, dim(c, col, 45, k));
                    else if (d == radius) {
                        c.quad(x, y, cell, cell, dim(c, col, 60, k));
                        c.outline(x, y, cell, cell, u, lit(c, col, 0.5, 255, k));
                    } else c.quad(x, y, cell, cell, dim(c, col, 55, k));
                }
        };
    }

    // same grid shaded chunk by chunk
    public static PanelSetting.Icon exploration() {
        return (c, cx, cy, s, col, k, t) -> {
            double u = c.u, pitch = s * 0.19, cell = pitch - u * 1.5;
            int shaded = (int) ((t * 7) % 35);
            for (int j = 0; j < 5; j++)
                for (int i = 0; i < 5; i++) {
                    int idx = j * 5 + i;
                    double x = cx + (i - 2) * pitch - cell / 2, y = cy + (j - 2) * pitch - cell / 2;
                    if (idx < shaded) c.quad(x, y, cell, cell, dim(c, col, idx == shaded - 1 ? 200 : 85, k));
                    else c.outline(x, y, cell, cell, u * 0.8, dim(c, col, 45, k));
                }
        };
    }

    // 0..1 sawtooth
    private static double saw(double t, double speed) {
        return (t * speed) % 1.0;
    }

    // ease in/out 0..1
    private static double ease(double f) {
        return f * f * (3 - 2 * f);
    }

    // dot accelerating down with a fading trail
    public static PanelSetting.Icon fallMultiplier() {
        return (c, cx, cy, s, col, k, t) -> {
            double u = c.u, f = saw(t, 0.55), top = cy - s * 0.4, span = s * 0.8;
            c.quad(cx - s * 0.3, cy + s * 0.42, s * 0.6, u, dim(c, col, 120, k));
            for (int i = 3; i >= 1; i--) {
                double ff = Math.max(0, f - i * 0.07);
                c.disc(cx, top + span * ff * ff, u * (3 - i * 0.5), dim(c, col, 60, k));
            }
            c.disc(cx, top + span * f * f, u * 3.2, lit(c, col, 0.6, 255, k));
        };
    }

    // arrows rising and fading
    public static PanelSetting.Icon accelerateUpward() {
        return (c, cx, cy, s, col, k, t) -> {
            double u = c.u, f = saw(t, 0.6);
            for (int i = 0; i < 3; i++) {
                double ff = (f + i / 3.0) % 1.0;
                double y = cy + s * 0.32 - ff * s * 0.64;
                Color arrow = lit(c, col, 0.5, (int) (255 * Math.sin(Math.PI * ff)), k);
                line(c, cx - s * 0.2, y + s * 0.1, cx, y - s * 0.1, u * 1.5, arrow);
                line(c, cx + s * 0.2, y + s * 0.1, cx, y - s * 0.1, u * 1.5, arrow);
            }
        };
    }

    // glider lifting off
    public static PanelSetting.Icon autoTakeOff() {
        return (c, cx, cy, s, col, k, t) -> {
            double u = c.u, e = ease(saw(t, 0.4));
            c.quad(cx - s * 0.46, cy + s * 0.34, s * 0.92, u * 1.5, dim(c, col, 150, k));
            double px = cx - s * 0.3 + e * s * 0.6, py = cy + s * 0.26 - e * e * s * 0.6;
            line(c, px, py, px - s * 0.14, py + s * 0.07, u * 1.5, dim(c, col, 230, k));
            line(c, px, py, px + s * 0.14, py + s * 0.07, u * 1.5, dim(c, col, 230, k));
            c.disc(px, py, u * 2.4, lit(c, col, 0.6, 255, k));
        };
    }

    // waves, dot drops and stops at the surface
    public static PanelSetting.Icon stopInWater() {
        return (c, cx, cy, s, col, k, t) -> {
            double u = c.u, surface = cy + s * 0.12;
            for (int row = 0; row < 2; row++)
                for (int i = 0; i < 9; i++) {
                    double x = cx - s * 0.44 + i * s * 0.11;
                    double y = surface + row * s * 0.14 + Math.sin(t * 2 + i * 0.9 + row) * u * 1.2;
                    c.quad(x - u, y - u * 0.5, u * 2, u, dim(c, col, row == 0 ? 200 : 110, k));
                }
            double f = saw(t, 0.45), drop = f < 0.55 ? ease(f / 0.55) : 1;
            double top = cy - s * 0.4;
            c.disc(cx, top + (surface - u * 4 - top) * drop, u * 3, lit(c, col, 0.6, 255, k));
        };
    }

    // loaded chunks left, unloaded right, dot stops at the edge
    public static PanelSetting.Icon noUnloadedChunks() {
        return (c, cx, cy, s, col, k, t) -> {
            double u = c.u, pitch = s * 0.17, cell = pitch - u * 1.5;
            for (int j = 0; j < 3; j++)
                for (int i = 0; i < 5; i++) {
                    double x = cx + (i - 2) * pitch - cell / 2, y = cy + (j - 1) * pitch - cell / 2;
                    if (i < 3) c.quad(x, y, cell, cell, dim(c, col, 55, k));
                    else c.outline(x, y, cell, cell, u * 0.8, dim(c, col, 45, k));
                }
            double edge = cx + 0.5 * pitch, start = cx - 2 * pitch, end = edge - u * 4;
            double f = saw(t, 0.5), dotX = start + Math.min(1, f / 0.75) * (end - start);
            c.quad(edge - u * 0.5, cy - pitch * 1.5, u, pitch * 3, c.rgb(PanelCanvas.WARNING, (int) ((f > 0.75 ? 230 : 110) * k)));
            c.disc(dotX, cy, u * 2.6, lit(c, col, 0.6, 255, k));
        };
    }

    // dot stops short of a flashing red wall
    public static PanelSetting.Icon noCrash() {
        return (c, cx, cy, s, col, k, t) -> {
            double u = c.u, wallX = cx + s * 0.34, x0 = cx - s * 0.4, stop = wallX - u * 6;
            double f = saw(t, 0.5), x = x0 + (stop - x0) * Math.min(1, f / 0.6);
            c.quad(wallX, cy - s * 0.4, u * 3, s * 0.8, dim(c, col, 180, k));
            if (f >= 0.6) c.quad(wallX - u, cy - s * 0.4, u * 5, s * 0.8, c.rgb(PanelCanvas.WARNING, (int) (110 * k)));
            c.disc(x, cy, u * 3, lit(c, col, 0.6, 255, k));
        };
    }

    // dot dives straight down, ring where it lands
    public static PanelSetting.Icon instaDrop() {
        return (c, cx, cy, s, col, k, t) -> {
            double u = c.u, f = saw(t, 0.7), top = cy - s * 0.38, ground = cy + s * 0.36;
            c.quad(cx - s * 0.4, ground + u * 2, s * 0.8, u, dim(c, col, 130, k));
            if (f < 0.55) {
                double ff = f / 0.55, y = top + (ground - top) * ff * ff * ff;
                if (y - top > u * 2) c.dashedV(cx, top, y - top, u * 2, u * 2, u, dim(c, col, 90, k));
                c.disc(cx, y, u * 3, lit(c, col, 0.6, 255, k));
            } else {
                double g = (f - 0.55) / 0.45;
                c.ring(cx, ground, Math.max(u, g * s * 0.3), u, dim(c, col, (int) (220 * (1 - g)), k));
                c.disc(cx, ground, u * 3, lit(c, col, 0.6, 255, k));
            }
        };
    }

    // dashed red ceiling, dot climbs and drops back
    public static PanelSetting.Icon heightLimit() {
        return (c, cx, cy, s, col, k, t) -> {
            double u = c.u, ceil = cy - s * 0.3;
            c.dashedH(cx - s * 0.42, ceil, s * 0.84, u * 3, u * 2, u * 1.2, c.rgb(PanelCanvas.WARNING, (int) (200 * k)));
            double f = saw(t, 0.45), tri = f < 0.5 ? f * 2 : 2 - 2 * f;
            double low = cy + s * 0.32, high = ceil + u * 5;
            c.disc(cx, low + (high - low) * ease(tri), u * 3, lit(c, col, 0.6, 255, k));
        };
    }

    // dot on a rubber band hitting the speed cap and snapping back
    public static PanelSetting.Icon rubberbandCap() {
        return (c, cx, cy, s, col, k, t) -> {
            double u = c.u, anchor = cx - s * 0.38, capX = cx + s * 0.3;
            c.dashedV(capX, cy - s * 0.3, s * 0.6, u * 3, u * 2, u * 1.2, c.rgb(PanelCanvas.WARNING, (int) (200 * k)));
            double f = saw(t, 0.45);
            double x = f < 0.7 ? anchor + (capX - anchor) * (f / 0.7) : capX - (capX - anchor) * ease((f - 0.7) / 0.3);
            line(c, anchor, cy, x, cy, u * 1.2, dim(c, col, 120, k));
            c.disc(anchor, cy, u * 2, dim(c, col, 200, k));
            c.disc(x, cy, u * 3, lit(c, col, 0.6, 255, k));
        };
    }

    // wings + durability bar draining and refilling
    public static PanelSetting.Icon elytraReplace() {
        return (c, cx, cy, s, col, k, t) -> {
            double u = c.u, wy = cy - s * 0.2;
            Color wing = lit(c, col, 0.4, 255, k);
            for (int side = -1; side <= 1; side += 2) {
                double ix = cx + side * u * 2, ox = cx + side * s * 0.38, tx = cx + side * s * 0.2;
                line(c, ix, wy, ox, wy + s * 0.12, u * 1.5, wing);
                line(c, ox, wy + s * 0.12, tx, wy + s * 0.32, u * 1.5, wing);
                line(c, ix, wy, tx, wy + s * 0.32, u * 1.5, wing);
            }
            double w = s * 0.7, h = s * 0.12, x = cx - w / 2, y = cy + s * 0.38 - h / 2;
            double level = 1 - saw(t, 0.35);
            SettingColor fill = level < 0.25 ? PanelCanvas.WARNING : col;
            c.outline(x, y, w, h, u, dim(c, col, 230, k));
            c.quad(x + u * 2, y + u * 2, Math.max(0, (w - u * 4) * level), h - u * 4, c.rgb(fill, (int) (150 * k)));
        };
    }

    // chestplate and elytra squares swapping
    public static PanelSetting.Icon chestSwap() {
        return (c, cx, cy, s, col, k, t) -> {
            double u = c.u, d = s * 0.24, sq = s * 0.3;
            double f = 0.5 - 0.5 * Math.cos(saw(t, 0.5) * 2 * Math.PI);
            double lift = Math.sin(f * Math.PI) * s * 0.16;
            double ax = cx - d + 2 * d * f, bx = cx + d - 2 * d * f;
            c.quad(ax - sq / 2 + u * 2, cy - sq / 2 - lift + u * 2, sq - u * 4, sq - u * 4, dim(c, col, 50, k));
            c.outline(ax - sq / 2, cy - sq / 2 - lift, sq, sq, u, lit(c, col, 0.5, 255, k));
            c.outline(bx - sq / 2, cy - sq / 2 + lift, sq, sq, u, dim(c, col, 200, k));
        };
    }

    // hotbar, firework sliding into the chosen slot
    public static PanelSetting.Icon replenishFireworks() {
        return (c, cx, cy, s, col, k, t) -> {
            double u = c.u, pitch = s * 0.2, cell = pitch - u * 1.5, rowY = cy + s * 0.2;
            int target = 3;
            for (int i = 0; i < 5; i++)
                c.outline(cx + (i - 2) * pitch - cell / 2, rowY - cell / 2, cell, cell, u,
                    i == target ? lit(c, col, 0.5, 255, k) : dim(c, col, 120, k));
            double e = ease(Math.min(1, saw(t, 0.4) / 0.8));
            double rx = cx - 2 * pitch + e * target * pitch, ry = rowY - s * 0.3 * Math.sin(e * Math.PI);
            c.quad(rx - u, ry - u * 2.5, u * 2, u * 5, lit(c, col, 0.5, 255, k));
            c.disc(rx, ry - u * 3, u * 1.5, lit(c, col, 0.8, 255, k));
            c.quad(rx - u * 0.5, ry + u * 2.5, u, u * 2.5, dim(c, col, 140, k));
        };
    }

    // screen with scanlines, bright band sweeping down
    public static PanelSetting.Icon crtOverlay() {
        return (c, cx, cy, s, col, k, t) -> {
            double u = c.u, w = s * 0.86, h = s * 0.62, x = cx - w / 2, y = cy - h / 2;
            c.outline(x, y, w, h, u, dim(c, col, 230, k));
            for (double ly = y + u * 3; ly < y + h - u * 2; ly += u * 3) c.quad(x + u * 2, ly, w - u * 4, u * 1.2, dim(c, col, 80, k));
            double band = y + u * 2 + ((t * 0.4) % 1.0) * (h - u * 8);
            c.quad(x + u * 2, band, w - u * 4, u * 4, lit(c, col, 0.5, 70, k));
        };
    }

    // "Aa" with a blinking cursor
    public static PanelSetting.Icon recommendedFont() {
        return (c, cx, cy, unusedSize, col, k, t) -> {
            double u = c.u, w = c.textWidth("Aa");
            double x = cx - (w + u * 5) / 2;
            c.text("Aa", x, cy - c.th / 2, lit(c, col, 0.6, 255, k));
            if ((t % 1.0) < 0.6) c.quad(x + w + u * 3, cy - c.th / 2, u * 1.5, c.th, dim(c, col, 230, k));
        };
    }

    // scattered boxes sliding into a column and back
    public static PanelSetting.Icon autoArrangeHud() {
        double[][] target = {{-0.22, -0.3}, {-0.22, -0.05}, {-0.22, 0.2}};
        double[][] scatter = {{0.2, -0.08}, {-0.05, 0.12}, {0.14, 0.2}};
        return (c, cx, cy, s, col, k, t) -> {
            double u = c.u, bw = s * 0.44, bh = s * 0.2;
            double f = 0.5 + 0.5 * Math.sin(t * 1.3), p = f * f * (3 - 2 * f);
            for (int i = 0; i < 3; i++) {
                double bx = cx + (scatter[i][0] + (target[i][0] - scatter[i][0]) * p) * s - bw / 2 + bw * 0.5;
                double by = cy + (scatter[i][1] + (target[i][1] - scatter[i][1]) * p) * s - bh / 2 + bh * 0.5;
                c.quad(bx, by, bw, bh, dim(c, col, 45, k));
                c.outline(bx, by, bw, bh, u, dim(c, col, 220, k));
            }
        };
    }

    // two posts with a double arrow that stretches between them
    public static PanelSetting.Icon menuWidth() {
        return (c, cx, cy, s, col, k, t) -> {
            double u = c.u, half = s * (0.28 + 0.1 * Math.sin(t * 1.6)), h = s * 0.5;
            c.quad(cx - half - u * 2, cy - h / 2, u * 1.5, h, dim(c, col, 140, k));
            c.quad(cx + half + u * 0.5, cy - h / 2, u * 1.5, h, dim(c, col, 140, k));
            c.quad(cx - half, cy - u * 0.75, half * 2, u * 1.5, dim(c, col, 220, k));
            for (int i = 1; i <= 3; i++) {
                double d = i * u * 1.3;
                c.quad(cx - half + d, cy - d - u * 0.75, u * 1.5, d * 2 + u * 1.5, dim(c, col, 200, k));
                c.quad(cx + half - d - u * 1.5, cy - d - u * 0.75, u * 1.5, d * 2 + u * 1.5, dim(c, col, 200, k));
            }
        };
    }

    // disc in the tile's colour with a glint drifting across
    public static PanelSetting.Icon colourSwatch(meteordevelopment.meteorclient.settings.Setting<SettingColor> setting) {
        return (c, cx, cy, s, col, k, t) -> {
            double u = c.u, rad = s * 0.36;
            SettingColor v = setting.get();
            c.disc(cx, cy, rad + u * 2, dim(c, col, 40, k));
            c.disc(cx, cy, rad, c.rgb(v.r, v.g, v.b, (int) (255 * k)));
            c.ring(cx, cy, rad + u * 2, u * 1.2, dim(c, col, 200, k));
            double g = ((t * 0.5) % 1.0);
            c.disc(cx - rad * 0.45 + g * rad * 0.3, cy - rad * 0.45 + g * rad * 0.3, u * 2, c.rgb(255, 255, 255, (int) (150 * k)));
        };
    }

    // circular arrow that spins on hover (reset)
    public static PanelSetting.Icon resetAll() {
        return (c, cx, cy, s, col, k, t) -> {
            double u = c.u, rad = s * 0.34;
            double a0 = -Math.PI / 2 + t * 2.4, sweep = 4.9;
            int n = 26;
            for (int j = 0; j <= n; j++) {
                double a = a0 + sweep * j / n;
                double d = u * (0.9 + 0.8 * j / n);
                c.quad(cx + Math.cos(a) * rad - d / 2, cy + Math.sin(a) * rad - d / 2, d, d, dim(c, col, (int) (60 + 190.0 * j / n), k));
            }
            double ae = a0 + sweep, tipX = cx + Math.cos(ae) * rad, tipY = cy + Math.sin(ae) * rad;
            double tx = -Math.sin(ae), ty = Math.cos(ae), nx = Math.cos(ae), ny = Math.sin(ae);
            line(c, tipX, tipY, tipX - tx * u * 4 + nx * u * 3, tipY - ty * u * 4 + ny * u * 3, u * 1.3, lit(c, col, 0.5, 255, k));
            line(c, tipX, tipY, tipX - tx * u * 4 - nx * u * 3, tipY - ty * u * 4 - ny * u * 3, u * 1.3, lit(c, col, 0.5, 255, k));
        };
    }

    // mode button pictures, Autonav and Mapping Mode reuse the tile icons above

    // wings from the front, same as the elytra tiles
    private static void wings(PanelCanvas c, double cx, double cy, double s, SettingColor col, double k) {
        double u = c.u, wy = cy - s * 0.12;
        Color wing = lit(c, col, 0.4, 255, k);
        for (int side = -1; side <= 1; side += 2) {
            double ix = cx + side * u * 2, ox = cx + side * s * 0.34, tx = cx + side * s * 0.18;
            line(c, ix, wy, ox, wy + s * 0.1, u * 1.5, wing);
            line(c, ox, wy + s * 0.1, tx, wy + s * 0.3, u * 1.5, wing);
            line(c, ix, wy, tx, wy + s * 0.3, u * 1.5, wing);
        }
    }

    // glider holding a dashed line, sinks under it, rocket pushes it back up
    public static PanelSetting.Icon autopilot() {
        return (c, cx, cy, s, col, k, t) -> {
            double u = c.u, f = saw(t, 0.45), top = cy - s * 0.22, bottom = cy + s * 0.2;
            c.dashedH(cx - s * 0.46, cy, s * 0.92, u * 2, u * 2, u, dim(c, col, 110, k));
            boolean rising = f >= 0.7;
            double py = rising ? bottom + (top - bottom) * ease((f - 0.7) / 0.3) : top + (bottom - top) * (f / 0.7);
            double px = cx - s * 0.1 + Math.sin(f * Math.PI * 2) * s * 0.05;
            if (rising) c.quad(px - u * 0.5, py + u * 3, u, u * 4, c.rgb(PanelCanvas.WARNING, (int) (230 * k)));
            line(c, px, py, px - s * 0.15, py + s * 0.07, u * 1.5, dim(c, col, 230, k));
            line(c, px, py, px + s * 0.15, py + s * 0.07, u * 1.5, dim(c, col, 230, k));
            c.disc(px, py, u * 2.4, lit(c, col, 0.6, 255, k));
        };
    }

    // road with centre line streaming past, dot riding it
    public static PanelSetting.Icon autohighway() {
        return (c, cx, cy, s, col, k, t) -> {
            double u = c.u, w = s * 0.92, x0 = cx - w / 2, edge = s * 0.24;
            c.quad(x0, cy - edge, w, u * 1.2, dim(c, col, 200, k));
            c.quad(x0, cy + edge, w, u * 1.2, dim(c, col, 200, k));
            for (int i = 0; i < 5; i++) {
                double ff = (saw(t, 0.5) + i / 5.0) % 1.0;
                c.quad(x0 + ff * (w - s * 0.1), cy, s * 0.1, u, dim(c, col, (int) (150 * Math.sin(Math.PI * ff)), k));
            }
            double px = x0 + saw(t, 0.35) * w;
            c.disc(px, cy - edge * 0.5, u * 3, dim(c, col, 60, k));
            c.disc(px, cy - edge * 0.5, u * 2, lit(c, col, 0.7, 255, k));
        };
    }

    // chevrons rushing forward
    public static PanelSetting.Icon overdrive() {
        return (c, cx, cy, s, col, k, t) -> {
            double u = c.u, d = s * 0.1, h = s * 0.18;
            for (int i = 0; i < 3; i++) {
                double ff = (saw(t, 0.8) + i / 3.0) % 1.0;
                double x = cx - s * 0.34 + ff * s * 0.68;
                Color chevron = lit(c, col, 0.5, (int) (255 * Math.sin(Math.PI * ff)), k);
                line(c, x - d, cy - h, x, cy, u * 1.6, chevron);
                line(c, x - d, cy + h, x, cy, u * 1.6, chevron);
            }
            c.quad(cx - s * 0.44, cy + s * 0.36, s * 0.88, u, dim(c, col, 90, k));
            c.quad(cx - s * 0.44, cy + s * 0.36, s * 0.88 * saw(t, 0.8), u, lit(c, col, 0.6, 255, k));
        };
    }

    // wings with speed lines + self-pressing forward key
    public static PanelSetting.Icon bypass() {
        return (c, cx, cy, s, col, k, t) -> {
            double u = c.u, f = saw(t, 0.5);
            boolean pressed = f < 0.6;
            double kx = cx - s * 0.44, ky = cy - s * 0.4, ks = s * 0.24;
            c.outline(kx, ky, ks, ks, u, pressed ? lit(c, col, 0.5, 255, k) : dim(c, col, 150, k));
            if (pressed) c.quad(kx + u * 2, ky + u * 2, ks - u * 4, ks - u * 4, dim(c, col, 90, k));
            wings(c, cx + s * 0.1, cy + s * 0.02, s, col, k);
            for (int i = 0; i < 3; i++) {
                double ff = (saw(t, pressed ? 1.1 : 0.4) + i / 3.0) % 1.0;
                double x = cx - s * 0.1 - ff * s * 0.36, y = cy + s * 0.06 + (i - 1) * s * 0.17;
                c.quad(x - s * 0.1, y, s * 0.1, u, dim(c, col, (int) (200 * Math.sin(Math.PI * ff)), k));
            }
        };
    }

    // wings swapping with a chestplate, bar filling to the next swap
    public static PanelSetting.Icon endlessElytra() {
        return (c, cx, cy, s, col, k, t) -> {
            double u = c.u, f = saw(t, 0.4);
            if (f < 0.82) wings(c, cx, cy - s * 0.06, s, col, k);
            else {
                double q = s * 0.3;
                c.outline(cx - q / 2, cy - s * 0.06 - q / 2, q, q, u, lit(c, col, 0.5, 255, k));
            }
            double w = s * 0.7, h = s * 0.12, x = cx - w / 2, y = cy + s * 0.38 - h / 2;
            c.outline(x, y, w, h, u, dim(c, col, 230, k));
            c.quad(x + u * 2, y + u * 2, Math.max(0, (w - u * 4) * Math.min(1, f / 0.82)), h - u * 4, dim(c, col, 130, k));
        };
    }

    // top-down: something approaches and swerves round your keep-clear ring
    public static PanelSetting.Icon avoidance() {
        return (c, cx, cy, s, col, k, t) -> {
            double u = c.u, f = saw(t, 0.4), rad = s * 0.28;
            boolean close = f > 0.3 && f < 0.7;
            c.ring(cx, cy + s * 0.08, rad, u * 1.1, close ? c.rgb(PanelCanvas.WARNING, (int) (220 * k)) : dim(c, col, 120, k));
            c.disc(cx, cy + s * 0.08, u * 2.4, lit(c, col, 0.6, 255, k));
            double ox = cx - s * 0.44 + f * s * 0.88, oy = cy + s * 0.08 - s * 0.4 * Math.sin(Math.PI * f);
            c.disc(ox, oy, u * 2.6, dim(c, PanelCanvas.GREY, 230, k));
        };
    }

    // blocks placed one by one
    public static PanelSetting.Icon building() {
        int[][] cells = {{-1, 1}, {0, 1}, {1, 1}, {-1, 0}, {0, 0}, {-1, -1}};
        return (c, cx, cy, s, col, k, t) -> {
            double u = c.u, pitch = s * 0.27, cell = pitch - u * 1.5;
            int placed = (int) (saw(t, 0.45) * (cells.length + 2));
            for (int i = 0; i < cells.length; i++) {
                double x = cx + cells[i][0] * pitch - cell / 2, y = cy + cells[i][1] * pitch - cell / 2;
                if (i < placed) {
                    c.quad(x, y, cell, cell, dim(c, col, i == placed - 1 ? 110 : 60, k));
                    c.outline(x, y, cell, cell, u, i == placed - 1 ? lit(c, col, 0.6, 255, k) : dim(c, col, 200, k));
                } else c.outline(x, y, cell, cell, u * 0.8, dim(c, col, 45, k));
            }
        };
    }

    // three sliders, knobs drifting
    public static PanelSetting.Icon sliders() {
        return (c, cx, cy, s, col, k, t) -> {
            double u = c.u, w = s * 0.84, x0 = cx - w / 2;
            for (int i = 0; i < 3; i++) {
                double y = cy + (i - 1) * s * 0.3, f = 0.5 + 0.38 * Math.sin(t * 1.3 + i * 2.1);
                c.quad(x0, y - u * 0.5, w, u, dim(c, col, 100, k));
                c.quad(x0, y - u * 0.5, w * f, u, dim(c, col, 230, k));
                c.disc(x0 + w * f, y, u * 2.4, lit(c, col, 0.6, 255, k));
            }
        };
    }

    // 2x2 grid, one cell lighting up after another
    public static PanelSetting.Icon modeGrid() {
        return (c, cx, cy, s, col, k, t) -> {
            double u = c.u, pitch = s * 0.42, cell = pitch - u * 2.5;
            int on = (int) (t * 1.4) % 4;
            for (int i = 0; i < 4; i++) {
                int gridRow = i / 2;
                double x = cx + (i % 2 - 0.5) * pitch - cell / 2, y = cy + (gridRow - 0.5) * pitch - cell / 2;
                if (i == on) {
                    c.quad(x, y, cell, cell, dim(c, col, 110, k));
                    c.outline(x, y, cell, cell, u, lit(c, col, 0.6, 255, k));
                } else c.outline(x, y, cell, cell, u, dim(c, col, 170, k));
            }
        };
    }

    // speed graph drawing itself, rising then levelling off
    public static PanelSetting.Icon speedGraph() {
        return (c, cx, cy, s, col, k, t) -> {
            double u = c.u, w = s * 0.84, h = s * 0.7, x0 = cx - w / 2, y0 = cy + h / 2;
            c.quad(x0, y0, w, u, dim(c, col, 180, k));
            c.quad(x0, y0 - h, u, h, dim(c, col, 180, k));
            double f = Math.min(1, saw(t, 0.4) / 0.8);
            int n = 18, last = (int) (n * f);
            for (int i = 0; i <= last; i++) {
                double q = (double) i / n, v = 1 - Math.exp(-3.5 * q);
                double px = x0 + u * 2 + q * (w - u * 4), py = y0 - u * 2 - v * (h - u * 4);
                if (i == last) c.disc(px, py, u * 2, lit(c, col, 0.7, 255, k));
                else c.quad(px - u * 0.8, py - u * 0.8, u * 1.6, u * 1.6, lit(c, col, 0.4, 255, k));
            }
        };
    }

    // little screen with a scan line sweeping down
    public static PanelSetting.Icon screen() {
        return (c, cx, cy, s, col, k, t) -> {
            double u = c.u, w = s * 0.9, h = s * 0.6, x = cx - w / 2, y = cy - h / 2 - s * 0.06;
            c.outline(x, y, w, h, u, dim(c, col, 230, k));
            c.quad(cx - s * 0.16, y + h + u, s * 0.32, u, dim(c, col, 200, k));
            c.quad(x + u * 3, y + h - u * 4, w * 0.3, u * 1.2, dim(c, col, 120, k));
            c.quad(x + u * 2, y + u * 2 + saw(t, 0.5) * (h - u * 5), w - u * 4, u * 1.2, lit(c, col, 0.6, 210, k));
        };
    }
}
