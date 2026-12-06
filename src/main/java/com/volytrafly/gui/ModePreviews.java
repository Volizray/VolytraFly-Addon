package com.volytrafly.gui;

import meteordevelopment.meteorclient.utils.render.color.SettingColor;

import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

/** Previews for Autopilot and the slider-less modes, from live settings */
public final class ModePreviews {
    private static final String[] CHESTPLATE = {
        "XXX.XXX",
        "XXXXXXX",
        "XXXXXXX",
        ".XXXXX.",
        ".XXXXX."
    };
    private static final String[] ELYTRA = {
        "XX.....XX",
        ".XXX.XXX.",
        "..XXXXX..",
        "...XXX...",
        "....X...."
    };

    private ModePreviews() {}

    // bypass: key presses itself, held = meter fills, released = glide
    // every text on its own row
    public static PanelSetting.Preview bypass(Supplier<Double> startSpeed, Supplier<Double> topSpeed) {
        return new PanelSetting.Preview() {
            private static final double TOTAL = 11, RISE = 0.9, DRAG = 0.05;
            private double t, hold, v = -1, scroll;

            @Override
            public double height(double u, double th) {
                return u * 8 + th + u * 6 + u * 30 + u * 8 + u * 10 + u * 8;
            }

            private boolean held(double tt) {
                return (tt >= 1.5 && tt < 5.5) || (tt >= 7.5 && tt < 9.5);
            }

            @Override
            public void draw(PanelCanvas c, double sx, double sy, double sw, double sh) {
                double u = c.u, th = c.th;
                SettingColor col = c.primary;
                double top = Math.max(1, topSpeed.get() * 20);
                double v0 = Math.min(Math.max(1, startSpeed.get() * 20), top);
                if (v < 0) v = v0;
                v = Math.min(v, top);

                if (hold > 0) {
                    hold -= c.dt;
                    if (hold <= 0) { t = 0; v = v0; scroll = 0; }
                } else {
                    double d = c.dt * 1.4;
                    t += d;
                    if (held(t)) v += (top - v) * (1 - Math.exp(-RISE * d));
                    else v -= v * DRAG * d;
                    if (t >= TOTAL) { t = TOTAL; hold = 1.2; }
                }
                boolean on = hold <= 0 && held(t);
                double frac = Math.max(0, Math.min(1, v / top));
                SettingColor gc = c.zone(frac);
                scroll += c.dt * (0.15 + frac) * u * 300;

                // forward key sinks and lights up while held, grows with the picture
                double cap = Math.max(u * 40, Math.min(u * 64, sh * 0.4)), keyX = sx + u * 14, keyY = sy + (sh - cap) / 2, sink = on ? u * 3 : 0;
                c.quad(keyX, keyY + u * 3, cap, cap, c.rgb(c.secondary, 40));
                c.quad(keyX, keyY + sink, cap, cap, c.rgb(c.secondary, on ? 120 : 30));
                c.outline(keyX, keyY + sink, cap, cap, u, c.rgb(c.secondary, on ? 255 : 130));
                if (on) c.outline(keyX - u * 2, keyY + sink - u * 2, cap + u * 4, cap + u * 4, u, c.rgb(c.secondary, 60));
                c.text("W", keyX + (cap - c.textWidth("W")) / 2, keyY + sink + (cap - th) / 2,
                    on ? c.whiten(c.secondary, 0.7, 255) : c.rgb(c.secondary, 190));

                double rx = keyX + cap + u * 16, rw = sx + sw - u * 10 - rx;
                double y0 = sy + u * 8;
                // meter at the bottom, elytra lane takes the rest above the status line
                double mH = Math.max(u * 10, Math.min(u * 16, sh * 0.09));
                double my = sy + sh - u * 8 - mH;

                String status = on ? "Holding W: speeding up" : "Not holding W: just gliding";
                c.text(fit(c, status, rw), rx, y0, on ? c.whiten(c.secondary, 0.3, 255) : c.whiten(col, 0.5, 255));

                // elytra + speed lines
                double ty = y0 + th + u * 6, tH = Math.max(u * 30, my - u * 8 - ty);
                c.quad(rx, ty, rw, tH, c.rgb(col, 14));
                c.outline(rx, ty, rw, tH, u, c.rgb(col, 50));
                int lines = Math.min(28, Math.max(10, (int) (rw / (u * 24))));
                for (int i = 0; i < lines; i++) {
                    double rate = 0.7 + (i % 3) * 0.3;
                    double lx = rx + rw - ((i * 0.618034 * rw + scroll * rate) % rw);
                    double ly = ty + u * 3 + ((i * 0.37) % 1.0) * (tH - u * 6);
                    double len = Math.min(u * (6 + (i % 3) * 4) + frac * u * 40, rx + rw - lx);
                    if (len > 0) c.quad(lx, ly, len, u * 1.2, c.rgb(gc, 55 + (i % 3) * 25));
                }
                double es = Math.max(u * 3, Math.min(u * 6, tH / 10));
                c.elytra(rx + rw * 0.45, ty + tH / 2 + Math.sin(c.clock * 3) * u * 1.5, es, gc);

                // meter with number on the right
                double numW = c.textWidth("0000 blocks/s") + u * 8, mw = rw - numW;
                c.quad(rx, my, mw, mH, c.rgb(col, 20));
                c.quad(rx, my, frac * mw, mH, c.rgb(gc, 110));
                c.quad(rx, my, frac * mw, u * 2, c.rgb(gc, 255));
                c.outline(rx, my, mw, mH, u, c.rgb(col, 120));
                String num = PanelCanvas.number(Math.round(v)) + " blocks/s";
                c.text(fit(c, num, numW - u * 6), rx + mw + u * 8, my + (mH - th) / 2, c.whiten(gc, 0.55, 255));
            }
        };
    }

    // overdrive (bright) vs normal speed-up (dim), ring flashes at top speed
    public static PanelSetting.Preview overdrive(Supplier<Double> startSpeed, Supplier<Double> topSpeed) {
        return new PanelSetting.Preview() {
            private static final double TOTAL = 7, NORMAL_TAU = 1.7, JUMP = 0.25;
            private static final int N = 140;
            private double t, hold;

            @Override
            public double height(double u, double th) {
                return th + u * 14 + u * 56 + u * 8;
            }

            private static double smooth(double x) {
                x = Math.max(0, Math.min(1, x));
                return x * x * (3 - 2 * x);
            }

            @Override
            public void draw(PanelCanvas c, double sx, double sy, double sw, double sh) {
                double u = c.u, th = c.th;
                SettingColor col = c.primary;
                double top = Math.max(1, topSpeed.get() * 20);
                double v0 = Math.min(Math.max(1, startSpeed.get() * 20), top);
                double ymax = top * 1.12;

                if (hold > 0) { hold -= c.dt; if (hold <= 0) t = 0; }
                else { t += c.dt * 1.5; if (t >= TOTAL) { t = TOTAL; hold = 1.3; } }

                double gx = sx + u * 10, gy = sy + th + u * 14, gw = sw - u * 20, gh = sy + sh - u * 8 - gy;
                double base = gy + gh;
                double topY = base - top / ymax * gh;
                c.dashedH(gx, topY, gw, u * 4, u * 3, u, c.rgb(c.secondary, 150));
                c.quad(gx, base, gw, u, c.rgb(col, 110));

                double dx = gw / N, prevN = base - v0 / ymax * gh, prevO = prevN;
                for (int i = 0; i * TOTAL / N <= t && i <= N; i++) {
                    double tt = i * TOTAL / N;
                    double vn = v0 + (top - v0) * (1 - Math.exp(-tt / NORMAL_TAU));
                    double vo = v0 + (top - v0) * smooth(tt / JUMP);
                    double yn = base - vn / ymax * gh, yo = base - vo / ymax * gh;
                    // normal accel, plain dim line
                    double an = Math.min(yn, prevN), bn = Math.max(yn, prevN);
                    c.quad(gx + i * dx, an, dx, Math.max(u, bn - an + u), c.rgb(col, 90));
                    // overdrive, filled bright
                    SettingColor gc = c.zone(vo / top);
                    c.quad(gx + i * dx, yo, dx, base - yo, c.rgb(gc, 26));
                    double ao = Math.min(yo, prevO), bo = Math.max(yo, prevO);
                    c.quad(gx + i * dx, ao, dx, Math.max(u * 1.5, bo - ao + u * 1.5), c.rgb(gc, 255));
                    prevN = yn;
                    prevO = yo;
                }

                // ring flash at top speed
                double flashT = t - JUMP;
                if (flashT >= 0 && flashT < 0.6) {
                    double k = flashT / 0.6;
                    double fx = gx + JUMP / TOTAL * gw;
                    c.ring(fx, topY, u * (3 + k * 14), u * 1.5, c.whiten(c.secondary, 0.5, (int) (230 * (1 - k))));
                }

                double nowT = Math.min(t, TOTAL);
                double nowV = v0 + (top - v0) * smooth(nowT / JUMP);
                double nowX = gx + nowT / TOTAL * gw;
                c.quad(nowX - u * 1.5, base - nowV / ymax * gh - u * 1.5, u * 3, u * 3, c.whiten(c.zone(nowV / top), 0.8, 255));

                String head = "Overdrive: top speed almost instantly";
                String sp = PanelCanvas.number(Math.round(nowV)) + " blocks/s";
                boolean fits = c.textWidth(head) + c.textWidth(sp) + u * 24 < gw;
                c.text(fit(c, head, fits ? gw - c.textWidth(sp) - u * 12 : gw), gx, sy + u * 5, c.whiten(col, 0.5, 255));
                if (fits) c.text(sp, gx + gw - c.textWidth(sp), sy + u * 5, c.whiten(c.zone(nowV / top), 0.55, 255));

                // legend in the empty bottom right
                String[] names = { "Overdrive", "Without Overdrive" };
                for (int i = 0; i < 2; i++) {
                    double wid = c.textWidth(names[i]);
                    double ly = base - (2 - i) * (th + u * 3);
                    double lx = gx + gw - wid - u * 4;
                    c.quad(lx - u * 12, ly + th / 2 - u, u * 8, u * 2, i == 0 ? c.rgb(c.zone(1), 255) : c.rgb(col, 140));
                    c.text(names[i], lx, ly, i == 0 ? c.whiten(c.zone(1), 0.4, 240) : c.rgb(col, 190));
                }
            }
        };
    }

    // endless elytra: bar fills to the next swap, slot flashes to chestplate
    // durability bar never moves, each text on its own row
    public static PanelSetting.Preview endless() {
        return new PanelSetting.Preview() {
            private static final double CYCLE = 1.9, SWAP_SHOW = 0.5, SPEED_CAP = 2.999;
            private double fill, swapT;

            @Override
            public double height(double u, double th) {
                return th * 3 + u * 58;
            }

            private void pixels(PanelCanvas c, String[] art, double cx, double cy, double px, SettingColor col) {
                for (int row = 0; row < art.length; row++)
                    for (int k = 0; k < art[row].length(); k++)
                        if (art[row].charAt(k) == 'X') {
                            double qx = cx - art[row].length() * px / 2 + k * px, qy = cy - art.length * px / 2 + row * px;
                            c.quad(qx - c.u, qy - c.u, px + 2 * c.u, px + 2 * c.u, c.rgb(col, 40));
                            c.quad(qx, qy, px, px, c.whiten(col, 0.7, 255));
                        }
            }

            @Override
            public void draw(PanelCanvas c, double sx, double sy, double sw, double sh) {
                double u = c.u, th = c.th;
                SettingColor col = c.primary;

                if (swapT > 0) {
                    swapT -= c.dt;
                    if (swapT <= 0) fill = 0;
                } else {
                    fill += c.dt / CYCLE;
                    if (fill >= 1) { fill = 1; swapT = SWAP_SHOW; }
                }
                boolean swapping = swapT > 0;
                SettingColor item = swapping ? c.secondary : col;

                // left: chest slot, grows with the picture
                double pad = u * 8;
                double slot = Math.max(u * 46, Math.min(u * 92, sh - th - u * 28)), k = slot / (u * 46);
                double colW = slot + u * 38;
                double ax = sx + u * 10, slotX = ax + (colW - slot) / 2;
                double slotY = sy + (sh - slot - th - u * 4) / 2;
                c.quad(slotX, slotY, slot, slot, c.rgb(item, swapping ? 60 : 22));
                c.outline(slotX, slotY, slot, slot, u, c.rgb(item, swapping ? 255 : 140));
                if (swapping) c.outline(slotX - u * 2, slotY - u * 2, slot + u * 4, slot + u * 4, u, c.rgb(item, 70));
                if (swapping) pixels(c, CHESTPLATE, slotX + slot / 2, slotY + slot / 2, u * 5 * k, c.secondary);
                else pixels(c, ELYTRA, slotX + slot / 2, slotY + slot / 2 + Math.sin(c.clock * 3) * u * 1.5, u * 4 * k, col);
                String worn = swapping ? "Chestplate" : "Elytra";
                String wornShown = fit(c, worn, colW);
                c.text(wornShown, ax + (colW - c.textWidth(wornShown)) / 2, slotY + slot + u * 4, c.whiten(item, 0.5, 235));

                // right: three rows of text with a bar, spread over the height
                double bx = ax + colW + u * 10, bw = sx + sw - u * 10 - bx;
                double bh = Math.max(u * 8, Math.min(u * 14, sh * 0.08));
                double total = 2 * (th + u * 3 + bh) + th;
                double gap = Math.max(u * 8, Math.min(u * 22, (sh - 2 * pad - total) / 2));
                double y1 = sy + (sh - total - 2 * gap) / 2;
                c.text(fit(c, swapping ? "Swapping now" : "Next swap", bw), bx, y1, swapping ? c.whiten(c.secondary, 0.3, 255) : c.whiten(col, 0.5, 255));
                double b1 = y1 + th + u * 3;
                c.quad(bx, b1, bw, bh, c.rgb(col, 20));
                c.quad(bx, b1, fill * bw, bh, c.rgb(item, 110));
                c.quad(bx, b1, fill * bw, u * 2, c.rgb(item, 255));
                c.outline(bx, b1, bw, bh, u, c.rgb(col, 120));

                double y2 = b1 + bh + gap;
                c.text(fit(c, "Elytra durability: always full", bw), bx, y2, c.whiten(c.secondary, 0.3, 240));
                double b2 = y2 + th + u * 3;
                c.quad(bx, b2, bw, bh, c.rgb(c.secondary, 170));
                c.outline(bx, b2, bw, bh, u, c.rgb(c.secondary, swapping ? 255 : 140));
                if (swapping) c.outline(bx - u * 2, b2 - u * 2, bw + u * 4, bh + u * 4, u, c.rgb(c.secondary, 70));

                double y3 = b2 + bh + gap;
                c.text(fit(c, "Speed limit: " + PanelCanvas.bps(SPEED_CAP) + " blocks/s", bw), bx, y3, c.whiten(col, 0.4, 220));
            }
        };
    }

    // autopilot side view: above the dashed min height holds forward, below lets go
    // fireworks lift it back over the line. countdown is real seconds
    public static PanelSetting.Preview autopilot(Supplier<Double> minHeight, BooleanSupplier fireworks, Supplier<Double> delay) {
        return new PanelSetting.Preview() {
            private static final double RANGE = 26, SCALE = 3, BOOST = 22, RISE_TIME = 0.5, BURST = 0.6;
            private double dy, since, riseLeft, hold, burst, fwd, scroll;
            private int lastMode = -1;

            @Override
            public double height(double u, double th) {
                return th * 3 + u * 90;
            }

            @Override
            public void draw(PanelCanvas c, double sx, double sy, double sw, double sh) {
                double u = c.u, th = c.th, dt = c.dt;
                SettingColor col = c.primary;
                boolean fw = fireworks.getAsBoolean();
                double del = Math.max(1, delay.get());
                double period = Math.max(1.2, Math.min(5, del / SCALE));   // seconds between rockets as animated
                int mode = fw ? 1 : 0;
                if (mode != lastMode) {   // toggling fireworks restarts the picture
                    lastMode = mode;
                    dy = fw ? -4 : 20;
                    since = fw ? period * 0.7 : 0;
                    riseLeft = 0;
                    hold = 0;
                    burst = 0;
                }

                if (hold > 0) {
                    hold -= dt;
                    if (hold <= 0) dy = 20;
                } else if (fw) {
                    since += dt;
                    if (since >= period) { since -= period; riseLeft += BOOST; burst = BURST; }
                    double rise = Math.min(riseLeft, BOOST / RISE_TIME * dt);
                    riseLeft -= rise;
                    dy = Math.max(-RANGE, Math.min(RANGE, dy + rise - BOOST / period * dt));   // sinks a bit less than one rocket lifts per interval
                } else {
                    dy -= 5.5 * dt;
                    if (dy <= -20) { dy = -20; hold = 1.3; }
                }
                if (burst > 0) burst -= dt;

                boolean above = dy > 0;
                fwd += ((above ? 1 : 0.12) - fwd) * (1 - Math.exp(-3 * dt));
                scroll += dt * (0.1 + fwd) * u * 300;
                SettingColor gc = c.zone(fwd);

                double top = sy + th + u * 14, bottom = sy + sh - th - u * 14, mid = (top + bottom) / 2;
                double ppb = Math.max(0.2, (bottom - top) / 2 * 0.85 / RANGE);
                double ex = sx + sw * 0.36, ey = mid - dy * ppb + Math.sin(c.clock * 2.2) * u * 1.2;
                String num = PanelCanvas.number(minHeight.get());

                // air above the line = autopilot flies forward
                c.quad(sx, top, sw, mid - top, c.rgb(col, 12));
                c.dashedH(sx, mid, sw, u * 5, u * 3, u * 1.2, c.rgb(c.secondary, 210));
                String lineText = shortest(c, sw * 0.5, "Minimum height: Y " + num, "Min height: Y " + num, "Y " + num);
                c.text(lineText, sx + sw - u * 8 - c.textWidth(lineText), mid - th - u * 3, c.whiten(c.secondary, 0.4, 255));

                // speed lines, faster while flying forward
                for (int i = 0; i < 14; i++) {
                    double ly = top + u * 3 + ((i * 0.618034) % 1.0) * Math.max(u, bottom - top - u * 6);
                    double rate = 0.6 + (i % 3) * 0.3;
                    double xp = sw - ((i * 0.37 % 1.0) * sw + scroll * rate) % sw;
                    double len = Math.min(sw - xp, u * (4 + (i % 3) * 3) + fwd * u * 40);
                    if (len > 0) c.quad(sx + xp, ly, len, u * 1.1, c.rgb(gc, (int) (18 + fwd * 60) + (i % 3) * 10));
                }

                // rocket flame under the elytra, ring when it goes off
                if (burst > 0) {
                    double k = 1 - burst / BURST;
                    for (int i = 0; i < 8; i++) {
                        double fx = ex + Math.sin(i * 2.1 + c.clock * 20) * u * 1.5, fy = ey + u * 4 + i * u * 3 + k * u * 10;
                        c.quad(fx - u * 0.8, fy, u * 1.6, u * 2.4, c.whiten(c.secondary, 0.4, (int) (220 * (1 - k) * (1 - i / 8.0))));
                    }
                    c.ring(ex, ey + u * 6, u * (3 + k * 14), u * 1.2, c.whiten(c.secondary, 0.5, (int) (200 * (1 - k))));
                }
                c.elytra(ex, ey, Math.max(u * 2, Math.min(u * 3.5, sh / 60)), gc);

                // forward key, held while above the line
                double key = u * 16, kx = sx + sw - u * 8 - key, ky = sy + u * 5, sink = above ? u * 1.5 : 0;
                c.quad(kx, ky + sink, key, key, c.rgb(c.secondary, above ? 120 : 30));
                c.outline(kx, ky + sink, key, key, u, c.rgb(c.secondary, above ? 255 : 130));
                c.text("W", kx + (key - c.textWidth("W")) / 2, ky + sink + (key - th) / 2, above ? c.whiten(c.secondary, 0.7, 255) : c.rgb(c.secondary, 190));
                double room = kx - sx - u * 16;
                String status = above
                    ? shortest(c, room, "Above Y " + num + ": holding W for you", "Above Y " + num + ": holding W", "Holding W")
                    : shortest(c, room, "Below Y " + num + ": not moving forward", "Below Y " + num + ": no forward", "No forward");
                c.text(status, sx + u * 8, sy + u * 7, above ? c.whiten(c.secondary, 0.3, 255) : c.whiten(col, 0.5, 235));

                // time to the next firework, or off
                double ty = sy + sh - th - u * 6;
                if (fw) {
                    double remaining = Math.round(del * (1 - since / period) * 10) / 10.0;
                    String label = "Next firework in " + PanelCanvas.number(remaining) + "s";
                    double labelW = c.textWidth("Next firework in 00.0s"), barX = sx + u * 8 + labelW + u * 8, barW = sx + sw - u * 8 - barX;
                    c.text(label, sx + u * 8, ty, c.whiten(c.secondary, 0.3, 255));
                    if (barW > u * 20) {
                        double barY = ty + (th - u * 4) / 2;
                        c.quad(barX, barY, barW, u * 4, c.rgb(col, 30));
                        c.quad(barX, barY, barW * Math.min(1, since / period), u * 4, c.rgb(c.secondary, 220));
                        c.outline(barX, barY, barW, u * 4, u, c.rgb(col, 110));
                    }
                } else {
                    c.text("Fireworks off", sx + u * 8, ty, c.rgb(col, 140));
                }
            }
        };
    }

    // first text that fits, else the last
    private static String shortest(PanelCanvas c, double width, String... options) {
        for (String o : options) if (c.textWidth(o) <= width) return o;
        return options[options.length - 1];
    }

    // text cut with ".." if too wide
    private static String fit(PanelCanvas c, String text, double maxWidth) {
        if (c.textWidth(text) <= maxWidth) return text;
        String cut = text;
        while (cut.length() > 1 && c.textWidth(cut + "..") > maxWidth) cut = cut.substring(0, cut.length() - 1);
        return cut + "..";
    }
}
