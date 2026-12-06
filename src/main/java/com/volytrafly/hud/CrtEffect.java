package com.volytrafly.hud;

import meteordevelopment.meteorclient.systems.hud.HudRenderer;
import meteordevelopment.meteorclient.utils.render.color.Color;

/** Retro CRT look shared by the VolytraFly HUD elements */
public final class CrtEffect {
    @FunctionalInterface
    public interface Sink {
        void triangle(double x1, double y1, double x2, double y2, double x3, double y3, Color color);
    }

    private static final double DOT_END = 0.10;
    private static final double LINE_END = 0.38;
    private static final double DURATION = 0.25;
    private static final double STRENGTH = 0.75;
    private static final double CATHODE_SIZE = 0.7;
    private static final double OFF_SPEEDUP = 1.25;

    private static final double SCANLINE_SPACING = 3;
    private static final double SCANLINE_THICKNESS = 1.35;
    private static final int OVERLAY_BUDGET = 2500;
    // shapes smaller than this (px squared) get no overlay
    private static final double MIN_OVERLAY_AREA = 60;
    // narrowest phosphor stripe, max stripes/scanlines on one shape
    private static final double MIN_STRIPE_PITCH = 2;
    private static final int MAX_STRIPES_PER_SHAPE = 96;
    private static final int MAX_SCANLINES_PER_SHAPE = 64;
    // rolling bright bar layers, shared so nothing allocates per triangle
    private static final double[] BAR_LAYER = {1.0, 0.65, 0.35};
    private static final double[] BAR_ALPHA = {16, 20, 28};

    private double t;
    private boolean rising = true;

    private boolean overlay;

    // per-frame state, set by begin()
    private double time;
    private double width, height, cx, cy, unit;
    private double sx = 1, sy = 1, animAlpha = 1, flicker = 1;
    private double dotGlow, lineGlow, jitter;
    private double glitchTop, glitchHeight, glitchShift;

    // overlay triangles left this frame, refilled by update()
    private int budget = OVERLAY_BUDGET;
    private final double[] vx = new double[3], vy = new double[3];
    private final double[] span = new double[2];

    private final Color scratch = new Color(255, 255, 255, 255);

    private Sink sink;

    private double flickerTime;

    // advances the animation
    public void update(double dt, boolean show, boolean overlay) {
        this.overlay = overlay;
        this.budget = OVERLAY_BUDGET;

        dt = Math.min(0.25, Math.max(0, dt));
        flickerTime += dt;

        double step = dt / DURATION;
        if (show) {
            t += step;
            rising = true;
        } else {
            t -= step * OFF_SPEEDUP;
            rising = false;
        }
        t = Math.max(0, Math.min(1, t));
    }

    // true while anything should be drawn (fully on or mid animation)
    public boolean visible() {
        return t > 0;
    }

    // works out this frame's state around the element's box
    public void begin(HudRenderer renderer, double x, double y, double width, double height) {
        begin(renderer::triangle, x, y, width, height);
    }

    // like the HudRenderer version but triangles go to the given sink
    public void begin(Sink sink, double x, double y, double width, double height) {
        this.sink = sink;
        this.width = width;
        this.height = height;
        this.cx = x + width / 2;
        this.cy = y + height / 2;
        this.unit = Math.max(1, Math.min(width, height) / 140);
        this.time = System.nanoTime() / 1.0e9;

        dotGlow = 0;
        lineGlow = 0;
        jitter = 0;

        if (t >= 1) {
            sx = 1;
            sy = 1;
            animAlpha = 1;
        } else if (t < DOT_END) {
            sx = 0;
            sy = 0;
            animAlpha = 0;
            dotGlow = t / DOT_END;
        } else if (t < LINE_END) {
            double u = (t - DOT_END) / (LINE_END - DOT_END);
            sx = easeOutCubic(u);
            sy = 0;
            animAlpha = 0;
            dotGlow = 1;
            lineGlow = 1;
        } else {
            // picture unfolds from (or collapses into) the line
            double v = (t - LINE_END) / (1 - LINE_END);
            sx = 1;
            sy = Math.max(0.015, rising ? easeOutBack(v) : easeOutCubic(v));
            animAlpha = Math.min(1, v * 2.2);
            lineGlow = 1 - smooth(v);
            dotGlow = lineGlow;
            if (rising) {
                jitter = Math.pow(1 - v, 1.5);
            } else {
                jitter = 0.6 * Math.pow(1 - v, 1.2);
            }
        }

        flicker = 1;
        glitchShift = 0;
        if (overlay) {
            double f = 0.5 + 0.5 * Math.sin(flickerTime * 57) * Math.sin(flickerTime * 11.3);
            flicker = 1 - 0.07 * STRENGTH * f;

            double period = 6.5;
            double k = Math.floor(time / period);
            double phase = time - k * period;
            double length = 0.16;
            if (phase < length) {
                double env = Math.sin(phase / length * Math.PI);
                glitchTop = y + rnd(k * 1.7) * height * 0.8;
                glitchHeight = height * (0.06 + 0.08 * rnd(k * 2.3));
                glitchShift = (rnd(k * 3.1) - 0.5) * 2 * width * 0.05 * STRENGTH * env;
            }
        }
    }

    // where x of a point drawn at (px, py) ends up
    public double mapX(double px, double py) {
        double x = cx + (px - cx) * sx;
        double off = 0;

        if (jitter > 0) {
            off += (Math.sin(py * 0.13 + time * 45) * 0.6 + Math.sin(py * 0.041 - time * 23) * 0.4) * jitter * width * 0.04;
        }
        if (glitchShift != 0) {
            double edge = glitchHeight * 0.15 + 0.001;
            double band = Math.max(0, Math.min(1, Math.min((py - glitchTop) / edge, (glitchTop + glitchHeight - py) / edge)));
            off += glitchShift * band;
        }
        return x + off * sx;
    }

    public double mapY(double py) {
        return cy + (py - cy) * sy;
    }

    // vertical squash this frame (shrinks text, which can't be stretched)
    public double scaleY() {
        return sy;
    }

    // opacity multiplier this frame
    public double alpha() {
        return animAlpha * flicker;
    }

    // power-on glow, then the screen overlay on top
    public void end(int r, int g, int b) {
        drawPowerGlow(r, g, b);
    }

    // one triangle of the element through the whole effect
    public void triangle(double x1, double y1, double x2, double y2, double x3, double y3, Color color) {
        double a = alpha();
        if (a <= 0) return;

        vx[0] = mapX(x1, y1); vy[0] = mapY(y1);
        vx[1] = mapX(x2, y2); vy[1] = mapY(y2);
        vx[2] = mapX(x3, y3); vy[2] = mapY(y3);

        int oldAlpha = color.a;
        int shown = (int) Math.round(oldAlpha * a);
        if (shown <= 0) return;

        color.a = shown;
        wound(vx[0], vy[0], vx[1], vy[1], vx[2], vy[2], color);
        color.a = oldAlpha;

        if (!overlay || animAlpha <= 0.02 || budget < 2) return;

        // too small for the overlay (thin lines, dashes), skip
        double area = Math.abs((vx[1] - vx[0]) * (vy[2] - vy[0]) - (vy[1] - vy[0]) * (vx[2] - vx[0])) / 2;
        if (area < MIN_OVERLAY_AREA) return;

        double ymin = Math.min(vy[0], Math.min(vy[1], vy[2]));
        double ymax = Math.max(vy[0], Math.max(vy[1], vy[2]));
        double xmin = Math.min(vx[0], Math.min(vx[1], vx[2]));
        double xmax = Math.max(vx[0], Math.max(vx[1], vx[2]));
        if (ymax - ymin < 0.5 || xmax - xmin < 0.5) return;

        // overlay strength for this shape, faint shapes (glows) get faint lines
        double sa = shown / 255.0 * STRENGTH;

        // rolling bright bar drifting down the element (only brightens the shape)
        double top0 = cy - height / 2 * sy;
        double span0 = height * sy;
        double barMid = top0 + ((time / 4.0) % 1.4 - 0.2) * span0;
        double barHalf = span0 * 0.09;
        for (int i = 0; i < BAR_LAYER.length && budget >= 2; i++) {
            double ya = Math.max(ymin, barMid - barHalf * BAR_LAYER[i]);
            double yb = Math.min(ymax, barMid + barHalf * BAR_LAYER[i]);
            if (yb > ya) {
                band(ya, yb, 255, 255, 255, BAR_ALPHA[i] * sa);
                budget -= 2;
            }
        }

        if (budget >= 2) {
            double pitch = Math.max(MIN_STRIPE_PITCH, unit * CATHODE_SIZE);
            if ((xmax - xmin) / pitch > MAX_STRIPES_PER_SHAPE) pitch = (xmax - xmin) / MAX_STRIPES_PER_SHAPE;
            long first = (long) Math.floor(xmin / pitch);
            for (double x = first * pitch; x < xmax && budget >= 2; x += pitch) {
                double xa = Math.max(xmin, x), xb = Math.min(xmax, x + pitch);
                if (xb - xa < 0.05) continue;
                if (spanMissing(false, (xa + xb) / 2)) continue;
                double lo = span[0], hi = span[1];
                if (hi - lo < 0.3) continue;

                int idx = (int) Math.floorMod(Math.round(x / pitch), 3L);
                if (idx == 0) scratch.set(255, 30, 30, clampAlpha(60 * sa));
                else if (idx == 1) scratch.set(30, 255, 30, clampAlpha(60 * sa));
                else scratch.set(40, 60, 255, clampAlpha(60 * sa));
                if (scratch.a <= 0) break;

                rect(xa, lo, xb, hi);
                budget -= 2;
            }
        }

        double spacing = SCANLINE_SPACING;
        if ((ymax - ymin) / spacing > MAX_SCANLINES_PER_SHAPE) spacing = (ymax - ymin) / MAX_SCANLINES_PER_SHAPE;
        double phase = (time * 9) % spacing;
        long k0 = (long) Math.floor((ymin - phase) / spacing);
        for (double yk = phase + k0 * spacing; yk < ymax && budget >= 2; yk += spacing) {
            double ya = Math.max(ymin, yk), yb = Math.min(ymax, yk + SCANLINE_THICKNESS);
            if (yb - ya < 0.05) continue;
            band(ya, yb, 0, 0, 0, 58 * sa);
            budget -= 2;
        }
    }

    private void band(double y0, double y1, int r, int g, int b, double a) {
        int alpha = clampAlpha(a);
        if (alpha <= 0 || y1 <= y0) return;
        if (spanMissing(true, y0)) return;
        double l0 = span[0], h0 = span[1];
        if (spanMissing(true, y1)) return;
        double l1 = span[0], h1 = span[1];
        if (h0 - l0 < 0.01 && h1 - l1 < 0.01) return;

        scratch.set(r, g, b, alpha);
        wound(l0, y0, h0, y0, h1, y1, scratch);
        wound(l0, y0, h1, y1, l1, y1, scratch);
    }

    private void rect(double x0, double y0, double x1, double y1) {
        if (x1 <= x0 || y1 <= y0) return;
        wound(x0, y0, x0, y1, x1, y1, scratch);
        wound(x0, y0, x1, y1, x1, y0, scratch);
    }

    // where the current triangle lies along a horizontal line at v
    private boolean spanMissing(boolean horizontal, double v) {
        double lo = Double.POSITIVE_INFINITY, hi = Double.NEGATIVE_INFINITY;
        for (int i = 0; i < 3; i++) {
            int j = (i + 1) % 3;
            double a1 = horizontal ? vy[i] : vx[i], a2 = horizontal ? vy[j] : vx[j];
            double b1 = horizontal ? vx[i] : vy[i], b2 = horizontal ? vx[j] : vy[j];
            if (a1 == a2) {
                if (v == a1) {
                    lo = Math.min(lo, Math.min(b1, b2));
                    hi = Math.max(hi, Math.max(b1, b2));
                }
                continue;
            }
            if (v < Math.min(a1, a2) || v > Math.max(a1, a2)) continue;
            double b = b1 + (v - a1) / (a2 - a1) * (b2 - b1);
            lo = Math.min(lo, b);
            hi = Math.max(hi, b);
        }
        span[0] = lo;
        span[1] = hi;
        return !(hi >= lo);
    }

    private static int clampAlpha(double a) {
        return (int) Math.round(Math.max(0, Math.min(255, a)));
    }

    private void drawPowerGlow(int r, int g, int b) {
        double pulse = 0.9 + 0.1 * Math.sin(time * 95);

        // the line, while stretching out and while the picture unfolds around it
        if (lineGlow > 0.01 && sx > 0.01) {
            double halfWidth = width / 2 * sx;
            double left = cx - halfWidth, right = cx + halfWidth;
            double strength = lineGlow * pulse;

            line(left, right, cy, strength, r, g, b);
        }

        // white-hot dot, alone at the very start/end
        if (dotGlow > 0.01) {
            double radius = unit * (2.5 + 4.5 * dotGlow) * (1 - 0.6 * sx);
            if (radius > 0.4) {
                double[] scale = {4.2, 2.6, 1.5, 1.0};
                int[] alpha = {26, 60, 140, 255};
                for (int i = 0; i < scale.length; i++) {
                    disc(cx, cy, radius * scale[i], toWhite(r, i == 3 ? 1 : 0.5 + 0.15 * i),
                        toWhite(g, i == 3 ? 1 : 0.5 + 0.15 * i), toWhite(b, i == 3 ? 1 : 0.5 + 0.15 * i),
                        alpha[i] * Math.min(1, dotGlow * 1.5) * pulse);
                }
            }
        }
    }

    // one glowing horizontal line: wide soft glow layers, tinted core, white-hot centre
    private void line(double x0, double x1, double y, double strength, int r, int g, int b) {
        double u = Math.min(unit, 2.5);
        double[] half = {7 * u, 4 * u, 2.2 * u, 1.2 * u, 0.55 * u};
        int[] alpha = {22, 45, 95, 210, 255};
        double[] white = {0, 0, 0, 0.6, 1};

        for (int i = 0; i < half.length; i++) {
            fill(x0, y - half[i], x1, y + half[i],
                toWhite(r, white[i]), toWhite(g, white[i]), toWhite(b, white[i]), alpha[i] * strength);
        }
    }

    // drawing helpers

    private void fill(double x0, double y0, double x1, double y1, int r, int g, int b, double a) {
        int alpha = (int) Math.round(Math.max(0, Math.min(255, a)));
        if (alpha <= 0 || x1 <= x0 || y1 <= y0) return;

        scratch.set(r, g, b, alpha);
        tri(x0, y0, x0, y1, x1, y1);
        tri(x0, y0, x1, y1, x1, y0);
    }

    // disc as a triangle fan
    private void disc(double dx, double dy, double radius, int r, int g, int b, double a) {
        int alpha = (int) Math.round(Math.max(0, Math.min(255, a)));
        if (alpha <= 0 || radius <= 0) return;

        scratch.set(r, g, b, alpha);
        int steps = 20;
        double px = dx + radius, py = dy;
        for (int i = 1; i <= steps; i++) {
            double angle = Math.PI * 2 * i / steps;
            double nx = dx + Math.cos(angle) * radius, ny = dy + Math.sin(angle) * radius;
            tri(dx, dy, px, py, nx, ny);
            px = nx;
            py = ny;
        }
    }

    // triangle in the scratch colour, same winding as Meteor's quads
    private void tri(double x1, double y1, double x2, double y2, double x3, double y3) {
        wound(x1, y1, x2, y2, x3, y3, scratch);
    }

    private void wound(double x1, double y1, double x2, double y2, double x3, double y3, Color color) {
        double cross = (x2 - x1) * (y3 - y1) - (y2 - y1) * (x3 - x1);
        if (cross > 0) sink.triangle(x1, y1, x3, y3, x2, y2, color);
        else sink.triangle(x1, y1, x2, y2, x3, y3, color);
    }

    private static double rnd(double seed) {
        double v = Math.sin(seed * 12.9898) * 43758.5453;
        return v - Math.floor(v);
    }

    private static double smooth(double u) {
        u = Math.max(0, Math.min(1, u));
        return u * u * (3 - 2 * u);
    }

    private static double easeOutCubic(double u) {
        double inv = 1 - Math.max(0, Math.min(1, u));
        return 1 - inv * inv * inv;
    }

    private static double easeOutBack(double u) {
        u = Math.max(0, Math.min(1, u));
        double c1 = 1.9, c3 = c1 + 1;
        return 1 + c3 * Math.pow(u - 1, 3) + c1 * Math.pow(u - 1, 2);
    }

    private static int toWhite(int from, double amount) {
        return (int) Math.round(from + (255 - from) * amount);
    }
}
