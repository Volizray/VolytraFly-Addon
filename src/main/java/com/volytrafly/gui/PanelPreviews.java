package com.volytrafly.gui;

import meteordevelopment.meteorclient.settings.Setting;
import meteordevelopment.meteorclient.utils.render.color.Color;
import meteordevelopment.meteorclient.utils.render.color.SettingColor;
import com.volytrafly.survey.SurveyPath;
import net.minecraft.world.entity.EntityType;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

/** Animated panel previews from live settings. Distances to scale, speed isn't */
public final class PanelPreviews {
    // one colour per avoidable thing, shared by circles, legend and the sliders (from the mod palette)
    public static final PanelCanvas.Accent PLAYER = PanelCanvas.Accent.PRIMARY, SKULL = PanelCanvas.Accent.WARNING,
        ARROW = PanelCanvas.Accent.SOFT, BLOCK = PanelCanvas.Accent.SECONDARY, OTHER = PanelCanvas.Accent.OTHER;

    private PanelPreviews() {}

    // landing: speed capped like anti-slam between the two slow-down distances
    // no text, lines + reading are enough
    public static PanelSetting.Preview landing(Setting<Double> startDist, Setting<Double> minDist, Setting<Double> minSpeed, Supplier<Double> diveSpeed) {
        return new PanelSetting.Preview() {
            private double h = -1, hold, scroll;

            @Override
            public void draw(PanelCanvas c, double sx, double sy, double sw, double sh) {
                double u = c.u;
                SettingColor col = c.primary;
                double start = Math.max(0.1, startDist.get());
                double min = Math.max(0, Math.min(minDist.get(), start));
                double slow = minSpeed.get();
                double dive = Math.max(0.01, diveSpeed.get());

                double groundY = sy + sh - u * 10;
                double base = groundY - u * 8;      // where the elytra rests on the ground
                double top = sy + u * 8;
                double span = Math.max(start * 1.5, 3);
                double ppb = (base - top) / span;   // px per block
                if (h < 0 || h > span) h = span;

                double allowed = dive <= slow || h >= start ? dive
                    : h <= min ? slow
                    : slow + (h - min) / Math.max(start - min, 1e-4) * (dive - slow);
                double frac = Math.max(0, Math.min(1, allowed / dive));
                SettingColor gc = c.zone(frac);

                if (h <= 0) {
                    h = 0;
                    hold += c.dt;
                    if (hold > 0.9) { h = span; hold = 0; }
                } else {
                    h = Math.max(0, h - span / 1.7 * (0.12 + 0.88 * frac) * c.dt);
                }

                double yStart = base - start * ppb, yMin = base - min * ppb;

                c.quad(sx + u, yStart, sw - 2 * u, yMin - yStart, c.rgb(col, 14));
                c.quad(sx + u, yMin, sw - 2 * u, groundY - yMin, c.rgb(col, 26));
                c.quad(sx + u, groundY, sw - 2 * u, sy + sh - groundY - u, c.rgb(col, 50));
                c.quad(sx + u, groundY, sw - 2 * u, u, c.rgb(col, 170));
                c.dashedH(sx + u * 6, yStart, sw - u * 12, u * 4, u * 3, u, c.rgb(col, 130));
                c.dashedH(sx + u * 6, yMin, sw - u * 12, u * 4, u * 3, u, c.rgb(col, 130));

                // speed lines go up past the elytra
                double ex = sx + sw * 0.5;                       // centred
                double spread = Math.min(u * 64, sw * 0.4);       // speed lines fan out wider than before
                scroll += c.dt * frac * u * 520;
                double lane0 = groundY - top - u * 4;
                for (int i = 0; i < 16; i++) {
                    double lx2 = ex - spread + ((i * 0.618034) % 1.0) * spread * 2;
                    double rate = 0.6 + (i % 3) * 0.3;
                    double yy = top + lane0 - (((i * 0.37) % 1.0) * lane0 + scroll * rate) % lane0;
                    double len = Math.min(groundY - u - yy, u * (5 + (i % 3) * 3) + frac * u * 40);
                    if (len > 0) c.quad(lx2, yy, u * 1.2, len, c.rgb(gc, 70 + (i % 3) * 25));
                }
                c.elytra(ex, base - h * ppb, u * 3, gc);

                c.reading(PanelCanvas.bps(allowed), "blocks/s", sx + sw - u * 8, sy + u * 6, gc);
            }
        };
    }

    // building side view: slows inside the dashed shell around the house
    // schematic targeting: fly to a missing block, place it, repeat
    // out of blocks: shulker seek or wait for restock
    public static PanelSetting.Preview building(Setting<Double> distance, Setting<Double> minSpeed, Supplier<Double> cruiseSpeed,
                                                BooleanSupplier schematic, BooleanSupplier shulkerSeek) {
        return new PanelSetting.Preview() {
            // X = block, inner blocks of the top row are the ones the schematic still needs
            private final String[] house = {
                "XXXXXXXX",
                "X......X",
                "X......X",
                "X......X",
                "XXX..XXX"
            };
            private static final int COLS = 8, ROWS = 5, CARRY = 3;
            private static final int FLY = 0, DONE = 1, GO = 2, PLACE = 3, EMPTY_WAIT = 4, TO_SHULKER = 5, RESTOCK = 6;
            private static final double PLACE_AT = 0.55, REACH = 2;   // seconds to place / blocks from the elytra to the block

            private final boolean[][] placed = new boolean[ROWS][COLS];
            private int scen = -1, phase, carried, tr, tc, wi;
            private double fx, fy, v, timer, flash, flashR, flashC, scroll, lid;
            private boolean fromShulker;
            private double[][] wp = new double[0][];

            // current frame layout in px
            private double bx, by, bw, bh, hx, hy, hw, gy, cell, shX, shY, shS, shell, areaTop;

            @Override
            public double height(double u, double th) {
                return th * 4 + u * 110;
            }

            private boolean ghost(int r, int k) {
                return r == 0 && k >= 1 && k <= COLS - 2;
            }

            private void reset(int s) {
                scen = s;
                phase = s == 0 ? FLY : GO;
                carried = CARRY;
                tr = -1;
                wi = 0;
                wp = new double[0][];
                timer = 0;
                flash = 0;
                lid = 0;
                fromShulker = false;
                v = -1;
                fx = 0.08;
                fy = Double.NaN;
                for (int r = 0; r < ROWS; r++)
                    for (int k = 0; k < COLS; k++) placed[r][k] = house[r].charAt(k) == 'X' && !(s > 0 && ghost(r, k));
            }

            private boolean hitsHouse(double x0, double y0, double x1, double y1) {
                for (int i = 0; i <= 24; i++) {
                    double t = i / 24.0, x = x0 + (x1 - x0) * t, y = y0 + (y1 - y0) * t;
                    if (x > hx - cell * 0.4 && x < hx + hw + cell * 0.4 && y > hy - cell * 0.4) return true;
                }
                return false;
            }

            // nearest spot at distance from (tx, ty) that is in open air and inside the picture
            private double[] spot(double tx, double ty, double reach, double ex, double ey, double u) {
                double best = Double.MAX_VALUE;
                double[] out = null;
                for (int i = 0; i < 24; i++) {
                    double a = i * Math.PI * 2 / 24, px = tx + Math.cos(a) * reach, py = ty + Math.sin(a) * reach;
                    if (px < bx + u * 12 || px > bx + bw - u * 12 || py < areaTop || py > gy - cell * 0.9) continue;
                    if (px > hx - cell * 0.3 && px < hx + hw + cell * 0.3 && py > hy - cell * 0.3) continue;
                    double d = Math.hypot(px - ex, py - ey);
                    if (d < best) { best = d; out = new double[]{px, py}; }
                }
                return out != null ? out : new double[]{tx, Math.max(areaTop, hy - reach)};
            }

            // route to (gx, gy), straight or up and over the house
            private void route(double ex, double ey, double gx, double gy) {
                List<double[]> pts = new ArrayList<>();
                if (hitsHouse(ex, ey, gx, gy)) {
                    double top = hy - cell * 1.8;
                    if (ey > top) pts.add(new double[]{ex, top});
                    pts.add(new double[]{gx, Math.min(top, gy)});
                }
                pts.add(new double[]{gx, gy});
                wp = new double[pts.size()][];
                for (int i = 0; i < wp.length; i++) wp[i] = new double[]{(pts.get(i)[0] - bx) / bw, (pts.get(i)[1] - by) / bh};
                wi = 0;
            }

            // walks the route, true when done
            private boolean follow(double speed, double dt, double u) {
                if (wi >= wp.length) return true;
                double ex = bx + fx * bw, ey = by + fy * bh, gx = bx + wp[wi][0] * bw, gyy = by + wp[wi][1] * bh;
                double d = Math.hypot(gx - ex, gyy - ey);
                double sp = wi == wp.length - 1 ? Math.min(speed, d * 3 + u * 3) : speed;   // eases in at the end
                double step = sp * dt;
                if (d <= Math.max(step, u * 0.8)) {
                    ex = gx;
                    ey = gyy;
                    wi++;
                } else {
                    ex += (gx - ex) / d * step;
                    ey += (gyy - ey) / d * step;
                }
                fx = (ex - bx) / bw;
                fy = (ey - by) / bh;
                return wi >= wp.length;
            }

            private boolean inShell(double x, double y) {
                if (x >= hx - shell && x <= hx + hw + shell && y >= hy - shell) return true;
                return scen == 2 && x >= shX - shell && x <= shX + shS + shell && y >= shY - shell;
            }

            @Override
            public void draw(PanelCanvas c, double sx, double sy, double sw, double sh) {
                double u = c.u, th = c.th, dt = c.dt;
                SettingColor col = c.primary;
                SettingColor shulkerCol = PanelCanvas.resolve(PanelCanvas.Accent.SOFT, c.primary, c.secondary);
                int s = !schematic.getAsBoolean() ? 0 : shulkerSeek.getAsBoolean() ? 2 : 1;
                if (s != scen) reset(s);
                double cruise = Math.max(0.01, cruiseSpeed.get());
                double slow = Math.min(minSpeed.get(), cruise);
                double dist = distance.get();
                if (v < 0) v = cruise;

                // speed on top, two text lines at the bottom, ground above those
                bx = sx; by = sy; bw = sw; bh = sh;
                areaTop = sy + c.tth + u * 10;
                gy = sy + sh - th * 2 - u * 14;
                cell = Math.max(u * 3, Math.min(u * 12, Math.min(sw * 0.30 / COLS, (gy - areaTop) / (ROWS + 4.5))));
                hw = COLS * cell;
                hx = sx + sw * 0.55 - hw / 2;
                hy = gy - ROWS * cell;
                shS = cell * 1.3;
                shX = sx + u * 14;
                shY = gy - shS;
                // shell is to scale up to 3 blocks, after that it stretches to fit
                double maxShell = Math.max(cell * 3.2, Math.min((sw - hw) / 2 - u * 20, hy - areaTop - cell * 0.5));
                shell = Math.min(dist <= 3 ? dist * cell : cell * 3 + (maxShell - cell * 3) * Math.min(1, (dist - 3) / 27), maxShell);

                double ex = sx + fx * sw, ey = Double.isNaN(fy) ? hy - cell * (s == 0 ? 1.2 : 3.2) : sy + fy * sh;
                if (Double.isNaN(fy)) fy = (ey - sy) / sh;

                boolean holding = phase == PLACE || phase == EMPTY_WAIT || phase == RESTOCK || phase == DONE;
                boolean near = inShell(ex, ey);
                boolean slowing = holding || near;
                v += ((slowing ? slow : cruise) - v) * (1 - Math.exp(-(slowing ? 3.2 : 1.3) * dt));
                double frac = Math.max(0, Math.min(1, v / cruise));
                SettingColor gc = c.zone(frac);
                double speed = sw * 0.4 * (0.3 + 0.7 * frac);

                switch (phase) {
                    case FLY -> {
                        double goalY = hy - cell * 1.2;
                        fy = (goalY - sy) / sh;
                        fx += speed * dt / sw;
                        if (sx + fx * sw >= sx + sw - u * 10) { phase = DONE; timer = 0; }
                    }
                    case DONE -> {
                        timer += dt;
                        if (timer > 1.6) reset(scen);
                    }
                    case GO -> {
                        if (tr < 0) {
                            double best = Double.MAX_VALUE;
                            boolean any = false;
                            for (int r = 0; r < ROWS; r++)
                                for (int k = 0; k < COLS; k++) {
                                    if (house[r].charAt(k) != 'X' || placed[r][k]) continue;
                                    any = true;
                                    double d = Math.hypot(hx + (k + 0.5) * cell - ex, hy + (r + 0.5) * cell - ey);
                                    if (d < best) { best = d; tr = r; tc = k; }
                                }
                            if (!any) { phase = DONE; timer = 0; tr = -1; }
                            else if (carried <= 0) {
                                tr = -1;
                                if (scen == 2) {
                                    double[] sp = spot(shX + shS / 2, shY + shS / 2, cell * 3 + shS / 2, ex, ey, u);
                                    route(ex, ey, sp[0], sp[1]);
                                    phase = TO_SHULKER;
                                } else { phase = EMPTY_WAIT; timer = 0; }
                            } else {
                                double[] sp = spot(hx + (tc + 0.5) * cell, hy + (tr + 0.5) * cell, cell * REACH, ex, ey, u);
                                route(ex, ey, sp[0], sp[1]);
                            }
                        }
                        if (phase == GO && tr >= 0 && follow(speed, dt, u)) { phase = PLACE; timer = 0; }
                    }
                    case PLACE -> {
                        timer += dt;
                        if (timer >= PLACE_AT && tr >= 0) {
                            placed[tr][tc] = true;
                            flashR = tr; flashC = tc; flash = 0.5;
                            tr = -1;
                            carried--;
                            fromShulker = false;
                        }
                        if (timer >= PLACE_AT + 0.35) { phase = GO; timer = 0; }
                    }
                    case EMPTY_WAIT -> {
                        timer += dt;
                        if (timer > 2.2) carried = CARRY;   // restock
                        if (timer > 3.2) { phase = GO; timer = 0; }
                    }
                    case TO_SHULKER -> {
                        if (follow(speed, dt, u)) { phase = RESTOCK; timer = 0; }
                    }
                    case RESTOCK -> {
                        timer += dt;
                        double open = 0.4, fill = open + CARRY * 0.3, close = fill + 0.6;
                        lid = timer < open ? timer / open : timer < close ? 1 : Math.max(0, 1 - (timer - close) / 0.3);
                        if (timer > close + 0.3) { carried = CARRY; lid = 0; fromShulker = true; phase = GO; timer = 0; }
                        else if (timer > open) carried = Math.min(CARRY, (int) ((timer - open) / 0.3));
                    }
                    default -> { }
                }
                if (flash > 0) flash -= dt;
                if (Double.isNaN(fy)) fy = (hy - cell * (scen == 0 ? 1.2 : 3.2) - sy) / sh;   // picture just restarted
                if (v < 0) v = cruise;
                ex = sx + fx * sw;
                ey = sy + fy * sh;
                boolean still = phase == PLACE || phase == EMPTY_WAIT || phase == RESTOCK || phase == DONE;
                double drawY = ey + (still ? Math.sin(c.clock * 2.4) * u * 1.2 : Math.sin(c.clock * 2.2) * u * 0.8);

                c.quad(sx, gy, sw, u, c.rgb(col, 110));

                scroll += dt * frac * u * 420;
                for (int i = 0; i < 10; i++) {
                    double ly = areaTop + u * 6 + ((i * 0.618034) % 1.0) * Math.max(u, gy - areaTop - u * 14);
                    double rate = 0.6 + (i % 3) * 0.3;
                    double xp = sw - ((i * 0.37 % 1.0) * sw + scroll * rate) % sw;
                    double len = Math.min(sw - xp, u * (5 + (i % 3) * 3) + frac * u * 40);
                    if (len > 0) c.quad(sx + xp, ly, len, u * 1.1, c.rgb(gc, 40 + (i % 3) * 18));
                }

                // slowdown shell, elytra eases down while inside
                double shL = hx - shell, shT = hy - shell, shW = hw + shell * 2;
                c.quad(shL, shT, shW, gy - shT, c.rgb(col, near && inShellHouse(ex, ey) ? 30 : 15));
                c.dashedH(shL, shT, shW, u * 4, u * 3, u, c.rgb(col, 150));
                c.dashedV(shL, shT, gy - shT, u * 4, u * 3, u, c.rgb(col, 150));
                c.dashedV(shL + shW - u, shT, gy - shT, u * 4, u * 3, u, c.rgb(col, 150));

                // house: placed = solid, still needed = outline, target glows
                for (int r = 0; r < ROWS; r++)
                    for (int k = 0; k < COLS; k++) {
                        if (house[r].charAt(k) != 'X') continue;
                        double qx = hx + k * cell, qy = hy + r * cell;
                        if (placed[r][k]) {
                            c.quad(qx, qy, cell, cell, c.rgb(col, 70 + ((r + k) % 2) * 22));
                            c.outline(qx, qy, cell, cell, u, c.rgb(col, 160));
                        } else {
                            boolean target = r == tr && k == tc;
                            double pulse = target ? 0.5 + 0.5 * Math.sin(c.clock * 6) : 0;
                            SettingColor gcol = target ? c.secondary : col;
                            c.quad(qx, qy, cell, cell, c.rgb(gcol, target ? (int) (40 + 70 * pulse) : 10));
                            c.outline(qx, qy, cell, cell, u, c.rgb(gcol, target ? 255 : 80));
                        }
                    }
                if (flash > 0) {
                    double t = 1 - flash / 0.5, grow = t * cell * 0.9;
                    c.outline(hx + flashC * cell - grow, hy + flashR * cell - grow, cell + grow * 2, cell + grow * 2, u, c.rgb(c.secondary, (int) (255 * (1 - t))));
                }

                // shulker box + its own shell
                if (scen == 2) {
                    double sl = shX - shell, st = shY - shell, swd = shS + shell * 2;
                    c.dashedH(sl, st, swd, u * 4, u * 3, u, c.rgb(shulkerCol, 90));
                    c.dashedV(sl, st, gy - st, u * 4, u * 3, u, c.rgb(shulkerCol, 90));
                    c.dashedV(sl + swd - u, st, gy - st, u * 4, u * 3, u, c.rgb(shulkerCol, 90));
                    double lift = lid * shS * 0.5, lidH = shS * 0.32;
                    c.quad(shX, shY + lidH, shS, shS - lidH, c.rgb(shulkerCol, 80));
                    c.outline(shX, shY + lidH, shS, shS - lidH, u, c.rgb(shulkerCol, 220));
                    c.quad(shX, shY - lift, shS, lidH, c.rgb(shulkerCol, 120));
                    c.outline(shX, shY - lift, shS, lidH, u, c.rgb(shulkerCol, 255));
                    if (lid > 0.2) c.quad(shX + shS * 0.2, shY + lidH, shS * 0.6, u * 1.5, c.rgb(c.secondary, 200));
                }

                if (tr >= 0 && (phase == PLACE || (phase == GO && wi >= wp.length - 1))) {
                    double tx = hx + (tc + 0.5) * cell, ty = hy + (tr + 0.5) * cell, len = Math.hypot(tx - ex, ty - ey);
                    for (double d = u * 4; d < len - u * 2; d += u * 3.5)
                        c.quad(ex + (tx - ex) * d / len - u * 0.5, drawY + (ty - drawY) * d / len - u * 0.5, u, u, c.rgb(c.secondary, 220));
                    if (phase == PLACE) c.text("2 blocks", ex + (tx - ex) / 2 + u * 5, drawY + (ty - drawY) / 2 - th / 2, c.whiten(c.secondary, 0.4, 255));
                }

                c.elytra(ex, drawY, Math.max(u * 1.5, Math.min(u * 2.4, cell * 0.2)), gc);

                c.reading(PanelCanvas.bps(v), "blocks/s", sx + sw - u * 8, sy + u * 6, gc);
                if (scen > 0) {
                    c.text("Blocks", sx + u * 8, sy + u * 7, c.whiten(col, 0.5, 235));
                    double px0 = sx + u * 8 + c.textWidth("Blocks") + u * 6, py0 = sy + u * 7 + (th - u * 6) / 2;
                    for (int i = 0; i < CARRY; i++) {
                        if (i < carried) c.quad(px0 + i * u * 9, py0, u * 6, u * 6, c.whiten(c.secondary, 0.3, 255));
                        else c.outline(px0 + i * u * 9, py0, u * 6, u * 6, u, c.rgb(c.secondary, 130));
                    }
                }

                String slowText = "Slows to " + PanelCanvas.bps(slow) + " blocks/s within " + PanelCanvas.number(dist) + " blocks of a block";
                String rule = scen == 0 ? shortest(c, sw - u * 16, slowText, "Slows within " + PanelCanvas.number(dist) + " blocks of a block", "Slows near blocks")
                    : shortest(c, sw - u * 16, "Goes for the nearest block you carry, stops about 2 blocks away",
                        "Nearest block you carry, stops about 2 blocks away", "Nearest block, stops ~2 blocks away");
                String status = switch (phase) {
                    case GO -> fromShulker ? "Restocked: back to the schematic" : "Flying to the nearest schematic block";
                    case PLACE -> timer < PLACE_AT ? "In reach: placing the block" : "Placed: on to the next one";
                    case EMPTY_WAIT -> timer < 2.2 ? "Out of blocks: nothing to place" : "You restocked: carrying on";
                    case TO_SHULKER -> "Out of blocks: flying to the shulker box";
                    case RESTOCK -> "Shulker open: waits while you restock";
                    case DONE -> scen == 0 ? (near ? "Close to a block: slowed down" : "Clear of blocks: full speed") : "Schematic complete";
                    default -> near ? "Close to a block: slowing down" : "Clear of blocks: full speed";
                };
                SettingColor sc = phase == EMPTY_WAIT && timer < 2.2 ? c.zone(1) : phase == RESTOCK || phase == PLACE ? c.secondary : col;
                c.text(rule, sx + u * 8, sy + sh - th * 2 - u * 8, c.rgb(col, 150));
                c.text(shortest(c, sw - u * 16, status), sx + u * 8, sy + sh - th - u * 5, c.whiten(sc, 0.5, 255));
            }

            private boolean inShellHouse(double x, double y) {
                return x >= hx - shell && x <= hx + hw + shell && y >= hy - shell;
            }
        };
    }

    // first text that fits, else the last
    private static String shortest(PanelCanvas c, double width, String... options) {
        for (String o : options) if (c.textWidth(o) <= width) return o;
        return options[options.length - 1];
    }

    private static double clamp(double v, double lo, double hi) {
        return Math.max(lo, Math.min(hi, v));
    }

    // mapping: chunks load middle out, then flies on
    // exploration shows the survey spiral, lanes one render circle wide
    public static PanelSetting.Preview mapping(Setting<Integer> radius, Setting<Boolean> exploration) {
        return new PanelSetting.Preview() {
            private static final double LOAD = 2.6, FLY = 1.4, SURVEY_SECONDS = 10;
            private static final int CORNERS = 17;
            private double t, along, hold, bob;
            private SurveyPath path;
            private int pathRadius = -1;
            private double[] px, py, cum;

            // room for the five text rows
            @Override
            public double height(double u, double th) {
                return u * 10 + 5 * (th + u * 5) + th + u * 8;
            }

            @Override
            public double minWidth(double u, double th) {
                return NavPreviews.stackWidth(u, th, height(u, th), 25);
            }

            // narrow: the text goes under the map, which keeps its size
            @Override
            public double height(double u, double th, double w) {
                return w < minWidth(u, th) ? NavPreviews.stackedHeight(u, w, height(u, th), 5 * (th + u * 5) + th) : height(u, th);
            }

            @Override
            public void draw(PanelCanvas c, double sx, double sy, double sw, double sh) {
                double u = c.u, th = c.th;
                SettingColor col = c.primary;
                int rad = Math.max(1, radius.get());
                double rowH = th + u * 5;
                double side, mcx, mcy, tx, ty;
                if (sw < minWidth(u, th)) {
                    // too narrow to keep the map its size with the text beside it: text under the map
                    double[] lay = NavPreviews.stackedLayout(sx, sy, sw, sh, u, rowH * 5 + th);
                    mcx = lay[0];
                    mcy = lay[1];
                    side = lay[2];
                    tx = sx + u * 10;
                    ty = lay[3];
                } else {
                    // map fills the height but leaves room for the text (picture can be much taller than wide)
                    side = Math.max(u * 60, Math.min(sh - u * 8, sw - u * 180));
                    mcx = sx + u * 4 + side / 2;
                    mcy = sy + sh / 2;
                    tx = mcx + side / 2 + u * 14;
                    ty = sy + Math.max(u * 10, (sh - (rowH * 5 + th)) / 2);   // text centred vertically
                }
                c.outline(mcx - side / 2, mcy - side / 2, side, side, u, c.rgb(col, 45));

                if (exploration.get()) {
                    drawSurvey(c, rad, mcx, mcy, side, tx, ty, rowH);
                    return;
                }

                // whole units from a grid origin so cells come out square
                double cell = Math.max(u, Math.floor(clamp(side / (2 * rad + 1), u * 1.2, u * 7) / u) * u);
                mcx = Math.round((mcx - (rad + 0.5) * cell) / u) * u + (rad + 0.5) * cell;
                mcy = Math.round((mcy - (rad + 0.5) * cell) / u) * u + (rad + 0.5) * cell;
                t += c.dt;
                if (t > LOAD + FLY) t = 0;
                boolean done = t >= LOAD;
                double lr = rad * smooth(t / LOAD);   // how far out chunks have loaded

                int total = 0, loaded = 0;
                for (int dz = -rad; dz <= rad; dz++) {
                    int half = (int) Math.floor(Math.sqrt(rad * rad - dz * dz));
                    double rowY = mcy + (dz - 0.5) * cell;
                    c.quad(mcx - (half + 0.5) * cell, rowY, (2 * half + 1) * cell, cell, c.rgb(col, 20));
                    total += 2 * half + 1;
                    if (Math.abs(dz) > lr) continue;
                    int lh = Math.min(half, (int) Math.floor(Math.sqrt(Math.max(0, lr * lr - dz * dz))));
                    c.quad(mcx - (lh + 0.5) * cell, rowY, (2 * lh + 1) * cell, cell, c.rgb(col, 85));
                    loaded += 2 * lh + 1;
                }
                if (cell >= u * 2.5) {   // chunk edges only if cells are big enough
                    for (int i = -rad; i <= rad + 1; i++) {
                        int hz = (int) Math.floor(Math.sqrt(Math.max(0, rad * rad - Math.min(i * i, (i - 1) * (i - 1)))));
                        double gx = mcx + (i - 0.5) * cell;
                        c.quad(gx, mcy - (hz + 0.5) * cell, u, (2 * hz + 1) * cell, c.rgb(col, 26));
                        c.quad(mcx - (hz + 0.5) * cell, mcy + (i - 0.5) * cell, (2 * hz + 1) * cell, u, c.rgb(col, 26));
                    }
                }
                c.ring(mcx, mcy, (rad + 0.5) * cell, u * 1.2, c.rgb(col, 200));
                if (!done) c.ring(mcx, mcy, (lr + 0.5) * cell, u * 1.2, c.whiten(col, 0.6, 230));

                double move = done ? smooth((t - LOAD) / FLY) * Math.min(rad * cell * 0.6, u * 14) : 0;
                bob += c.dt;
                if (done) for (int i = 0; i < 5; i++) c.quad(mcx + move - u * (8 + i * 5), mcy - u * 6 + i * u * 3, u * (4 + i), u, c.rgb(col, 120 - i * 18));
                c.elytra(mcx + move, mcy + (done ? 0 : Math.sin(bob * 2.2) * u * 1.5), u * 2, done ? col : c.zone(1));

                c.text("Render radius " + rad + " chunks", tx, ty, c.whiten(col, 0.5, 255));
                c.text("= " + rad * 16 + " blocks around you", tx, ty + rowH, c.rgb(col, 170));
                c.text("Chunks loaded " + loaded + " / " + total, tx, ty + rowH * 2.5, c.rgb(col, 200));
                double barW = Math.min(u * 120, sx + sw - u * 8 - tx), barY = ty + rowH * 3.5;
                c.quad(tx, barY, barW, u * 3, c.rgb(col, 40));
                c.quad(tx, barY, barW * loaded / Math.max(1, total), u * 3, c.whiten(col, 0.4, 255));
                c.text(done ? "All loaded: flying on" : "Waiting: movement paused", tx, barY + rowH, done ? c.whiten(col, 0.5, 255) : c.whiten(c.zone(1), 0.3, 255));
            }

            private void drawSurvey(PanelCanvas c, int rad, double mcx, double mcy, double side, double tx, double ty, double rowH) {
                double u = c.u;
                SettingColor col = c.primary;
                if (path == null || pathRadius != rad) {
                    path = new SurveyPath(rad);
                    pathRadius = rad;
                    px = new double[CORNERS];
                    py = new double[CORNERS];
                    cum = new double[CORNERS];
                    for (int i = 0; i < CORNERS; i++) {
                        int[] k = path.corner(i);
                        px[i] = k[0];
                        py[i] = k[1];
                        cum[i] = i == 0 ? 0 : cum[i - 1] + Math.hypot(px[i] - px[i - 1], py[i] - py[i - 1]);
                    }
                    along = 0;
                    hold = 0;
                }
                double extent = 0;
                for (int i = 0; i < CORNERS; i++) extent = Math.max(extent, Math.max(Math.abs(px[i]), Math.abs(py[i])));
                double ppc = clamp((side / 2 - u * 3) / (extent + rad), 0.05, u * 7);   // px per chunk
                double total = cum[CORNERS - 1];
                if (hold > 0) { hold -= c.dt; if (hold <= 0) along = 0; }
                else {
                    along += total / SURVEY_SECONDS * c.dt;
                    if (along >= total) { along = total; hold = 1.2; }
                }

                double lane = 2 * rad * ppc;
                double ex = mcx, ey = mcy;
                for (int i = 1; i < CORNERS; i++) {
                    if (cum[i - 1] >= along) break;
                    double f = Math.min(1, (along - cum[i - 1]) / Math.max(1e-6, cum[i] - cum[i - 1]));
                    double ax = mcx + px[i - 1] * ppc, ay = mcy + py[i - 1] * ppc;
                    double bx = ax + (mcx + px[i] * ppc - ax) * f, by = ay + (mcy + py[i] * ppc - ay) * f;
                    ex = bx; ey = by;
                    if (Math.abs(ax - bx) > 1e-6 && Math.abs(ay - by) < 1e-6) c.quad(Math.min(ax, bx) - lane / 2, ay - lane / 2, Math.abs(bx - ax) + lane, lane, c.rgb(col, 38));
                    else if (Math.abs(ay - by) > 1e-6 && Math.abs(ax - bx) < 1e-6) c.quad(ax - lane / 2, Math.min(ay, by) - lane / 2, lane, Math.abs(by - ay) + lane, c.rgb(col, 38));
                }
                for (int i = 1; i < CORNERS; i++) {
                    double ax = mcx + px[i - 1] * ppc, ay = mcy + py[i - 1] * ppc, bx = mcx + px[i] * ppc, by = mcy + py[i] * ppc;
                    double len = Math.hypot(bx - ax, by - ay);
                    boolean done = cum[i] <= along;
                    for (double k = 0; k < len; k += u * 4)
                        c.quad(ax + (bx - ax) * k / len - u * 0.5, ay + (by - ay) * k / len - u * 0.5, u, u, c.rgb(col, done ? 230 : 80));
                }
                c.ring(ex, ey, rad * ppc, u * 1.2, c.rgb(col, 170));
                c.elytra(ex, ey, u * 2, col);
                c.ring(mcx, mcy, u * 2.5, u * 1.2, c.rgb(c.secondary, 255));

                c.text("Exploration: spirals out", tx, ty, c.whiten(col, 0.5, 255));
                c.text("from where you start", tx, ty + rowH, c.rgb(col, 170));
                c.text("Lanes are " + rad * 2 + " chunks apart,", tx, ty + rowH * 2.5, c.rgb(col, 200));
                c.text("so no chunk is missed", tx, ty + rowH * 3.5, c.rgb(col, 200));
                c.text("Render radius " + rad + " chunks", tx, ty + rowH * 5, c.rgb(col, 130));
            }
        };
    }

    private record Ring(int kind, String name, PanelCanvas.Accent accent, double radius) {}

    private static double smooth(double t) {
        t = Math.max(0, Math.min(1, t));
        return t * t * (3 - 2 * t);
    }

    // player avoidance top-down, one nested circle per avoided thing
    // one threat at a time flies in, arrow = steer direction
    // predictive adds a spear flyer: dodge early if their path crosses the circle
    public static PanelSetting.Preview avoidance(Setting<Double> playerRadius,
                                                 Setting<Boolean> skullOn, Setting<Double> skullRadius,
                                                 Setting<Boolean> arrowOn, Setting<Double> arrowRadius,
                                                 Setting<Boolean> blockOn, Setting<Double> blockRadius,
                                                 Setting<Set<EntityType<?>>> otherList, Setting<Double> otherRadius,
                                                 Setting<Boolean> sidestep, Setting<Boolean> predictive) {
        return new PanelSetting.Preview() {
            private static final double PHASE = 4.0;   // seconds per thing
            private double offX, offY;                 // offset from the middle, eased
            private double dirX, dirY, pushS, arrowA;  // steering arrow, eased: dir, strength, visibility

            private int legendRows() {
                int n = 0;
                if (playerRadius.get() > 0) n++;
                if (skullOn.get() && skullRadius.get() > 0) n++;
                if (arrowOn.get() && arrowRadius.get() > 0) n++;
                if (blockOn.get() && blockRadius.get() > 0) n++;
                if (!otherList.get().isEmpty() && otherRadius.get() > 0) n++;
                if (predictive.get() && playerRadius.get() > 0) n++;
                return n;
            }

            // legend = heading + a row per thing + status line, picture grows with it
            @Override
            public double height(double u, double th) {
                return (legendRows() + 2) * (th + u * 5) + u * 16;
            }

            @Override
            public double minWidth(double u, double th) {
                return Math.max(u * 300, 2 * (u * 34 + 26 * th * 0.6));
            }

            // narrow: radar on top at its usual size (as far as the width allows), legend under it
            @Override
            public double height(double u, double th, double w) {
                if (!(w < minWidth(u, th))) return height(u, th);
                double radar = Math.max(u * 20, Math.min(w / 2 - u * 8, u * 52));
                return u * 18 + radar * 2.4 + (legendRows() + 2) * (th + u * 5);
            }

            @Override
            public void draw(PanelCanvas c, double sx, double sy, double sw, double sh) {
                double u = c.u, th = c.th;
                SettingColor col = c.primary;

                List<Ring> rings = new ArrayList<>();
                if (playerRadius.get() > 0) rings.add(new Ring(0, "Players", PLAYER, playerRadius.get()));
                if (skullOn.get() && skullRadius.get() > 0) rings.add(new Ring(1, "Wither skulls", SKULL, skullRadius.get()));
                if (arrowOn.get() && arrowRadius.get() > 0) rings.add(new Ring(2, "Arrows", ARROW, arrowRadius.get()));
                if (blockOn.get() && blockRadius.get() > 0) rings.add(new Ring(3, "Blocks", BLOCK, blockRadius.get()));
                if (!otherList.get().isEmpty() && otherRadius.get() > 0) rings.add(new Ring(5, "Other entities", OTHER, otherRadius.get()));

                boolean below = sw < minWidth(u, th);
                double rowH = th + u * 5, legendH = (legendRows() + 2) * rowH;
                double cx, cy, radar, legendTop = 0;
                if (below) {
                    // too narrow for radar and legend side by side: radar centred on top, legend under it
                    radar = Math.max(u * 20, Math.min(Math.min(sw / 2 - u * 8, u * 52), (sh - u * 18 - legendH) / 2.4));
                    double region = radar * 2.4, top = sy + Math.max(u * 6, (sh - region - u * 6 - legendH) / 2);
                    cx = sx + sw / 2;
                    cy = top + region / 2;
                    legendTop = top + region + u * 6;
                } else {
                    cx = sx + sw * 0.25;
                    cy = sy + sh / 2;
                    radar = Math.min(sh / 2 - u * 7, cx - sx - u * 5);   // keeps the radar from getting wider than its half on tall pictures
                }

                if (rings.isEmpty()) {
                    if (below) {
                        String none = "Nothing to avoid";
                        c.elytra(cx, sy + sh / 2 - th, u * 2, col);
                        c.text(none, sx + (sw - c.textWidth(none)) / 2, sy + sh / 2 + th / 2, c.rgb(col, 150));
                        return;
                    }
                    c.elytra(cx, cy, u * 2, col);
                    c.text("Nothing to avoid", sx + sw * 0.5, cy - th / 2, c.rgb(col, 150));
                    return;
                }
                // spear holders get 1.5x the player radius while predictive avoidance is on
                Ring spear = predictive.get() && playerRadius.get() > 0
                    ? new Ring(4, "Spear holders", PLAYER, playerRadius.get() * 1.5) : null;

                double maxR = spear != null ? spear.radius() : 0;
                for (Ring r : rings) maxR = Math.max(maxR, r.radius());

                // keep circle order but never smaller than the elytra
                // biggest stops short of the edge for the spear path
                double minR = Math.min(radar * 0.5, u * 14), topR = Math.max(minR, radar * 0.78);
                double[] ringR = new double[6];
                for (Ring r : rings) ringR[r.kind()] = minR + (r.radius() / maxR) * (topR - minR);

                if (spear != null) ringR[4] = minR + (spear.radius() / maxR) * (topR - minR);

                int phases = rings.size() + (spear != null ? 1 : 0);
                double cycle = c.clock / PHASE;
                int cur = ((int) Math.floor(cycle)) % phases;
                double local = cycle - Math.floor(cycle);
                boolean predicting = spear != null && cur >= rings.size();
                Ring active = predicting ? spear : rings.get(cur);
                double rr = ringR[active.kind()];
                double visible = Math.min(1, Math.min(local / 0.06, (1 - local) / 0.1));

                double tx, ty;           // thing position
                double bx, by;           // heading
                double ax, ay;           // steer direction
                double push;             // 0..1
                boolean hot;             // steering now?
                boolean engaged = false, inside = false, approaching = true;
                double pathPx = 0, pathPy = 0, pathEx = 0, pathEy = 0, closeX = 0, closeY = 0;

                if (predicting) {
                    // spear flyer at constant speed, closest point is `miss` away inside the circle
                    double miss = rr * 0.45;
                    double pa = 2.45;
                    double vx = Math.cos(pa), vy = Math.sin(pa);
                    double nx = -vy;                                           // sideways to their path (ny is vx)
                    double r0 = radar * 1.04, half = Math.sqrt(Math.max(1, r0 * r0 - miss * miss));
                    closeX = nx * miss; closeY = vx * miss;                   // closest point to you
                    double along = -half + 2 * half * Math.min(1, local / 0.9);
                    tx = cx + closeX + vx * along; ty = cy + closeY + vy * along;
                    approaching = along < 0;                                   // closest point still ahead of them
                    pathPx = tx; pathPy = ty;
                    pathEx = cx + closeX; pathEy = cy + closeY;
                    bx = vx; by = vy;

                    double d = Math.hypot(tx - cx, ty - cy);
                    inside = d < rr;
                    engaged = approaching;

                    double fx = 0, fy = 0, strength = 0;
                    if (sidestep.get() && (engaged || inside) && d > 0) {
                        // sidestep: push turned 80 deg to strafe past, until they're gone
                        double rot = Math.toRadians(-80), awx = (cx - tx) / d, awy = (cy - ty) / d;
                        fx = awx * Math.cos(rot) - awy * Math.sin(rot);
                        fy = awx * Math.sin(rot) + awy * Math.cos(rot);
                        strength = inside ? 1 - d / rr : Math.max(0.25, 1 - miss / rr);
                    } else if (inside && d > 0) {
                        // sidestep off, inside the circle: straight away
                        fx = (cx - tx) / d; fy = (cy - ty) / d;
                        strength = 1 - d / rr;
                    } else if (engaged) {
                        // sidestep off, not inside yet: dodge to the far side of the path
                        fx = -nx; fy = -vx;
                        strength = Math.max(0.25, 1 - miss / rr);
                    }
                    double fl = Math.hypot(fx, fy);
                    hot = fl > 1e-6;
                    ax = hot ? fx / fl : 0;
                    ay = hot ? fy / fl : 0;
                    push = hot ? strength : 0;
                } else {
                    double start = radar * 1.04, end = Math.min(rr * 0.8, Math.max(rr * 0.4, u * 11));
                    double d = start + (end - start) * smooth(local / 0.55);
                    hot = d <= rr;
                    double ang = -0.55 + cur * 1.9;
                    double ux = Math.cos(ang), uy = Math.sin(ang);          // from you to the threat
                    tx = cx + ux * d; ty = cy + uy * d;
                    bx = -ux; by = -uy;
                    // straight away normally, with sidestep the flight code turns it ~80 deg (keeps the side it picked)
                    ax = -ux; ay = -uy;
                    if (sidestep.get()) {
                        double rot = Math.toRadians(80);
                        ax = -ux * Math.cos(rot) + uy * Math.sin(rot);
                        ay = -ux * Math.sin(rot) - uy * Math.cos(rot);
                    }
                    push = hot ? 1 - d / rr : 0;
                }
                boolean side = sidestep.get();

                // biggest first so small ones end up on top, only the active one is bright
                List<Ring> bySize = new ArrayList<>(rings);
                if (spear != null) bySize.add(spear);
                bySize.sort(Comparator.comparingDouble(Ring::radius).reversed());
                for (Ring r : bySize) {
                    SettingColor rc = PanelCanvas.resolve(r.accent(), c.primary, c.secondary);
                    boolean isActive = r == active;
                    c.disc(cx, cy, ringR[r.kind()], c.rgb(rc, isActive ? (hot ? 55 : 28) : 9));
                    c.ring(cx, cy, ringR[r.kind()], u * (isActive ? 1.8 : 1.2), c.rgb(rc, isActive ? 255 : 95));
                }

                SettingColor ac = PanelCanvas.resolve(active.accent(), c.primary, c.secondary);

                // path to closest point, faint line = how far that is from you
                if (predicting) {
                    if (approaching) {
                        double pdx = pathEx - pathPx, pdy = pathEy - pathPy, plen = Math.hypot(pdx, pdy);
                        for (double k = u * 8; k < plen; k += u * 5)
                            c.quad(pathPx + pdx / plen * k - u * 0.75, pathPy + pdy / plen * k - u * 0.75, u * 1.5, u * 1.5, c.rgb(ac, (int) (150 * visible)));
                    }
                    double mlen = Math.hypot(closeX, closeY);
                    for (double k = u * 4; k < mlen - u * 3; k += u * 4)
                        c.quad(cx + closeX / mlen * k - u * 0.5, cy + closeY / mlen * k - u * 0.5, u, u, c.rgb(ac, (int) (70 * visible)));
                    c.ring(cx + closeX, cy + closeY, u * 2.5, u * 1.2, c.rgb(ac, (int) ((approaching ? 255 : 110) * visible)));
                }

                // steer arrow, longer = harder push
                // spear dodge moves you well clear, normal push only nudges
                double mag = !hot ? 0 : predicting ? u * 14 * Math.max(0.5, push) : u * 5 * push;
                double ease = Math.min(1, c.dt * 3.5);
                offX += (ax * mag - offX) * ease;
                offY += (ay * mag - offY) * ease;
                c.elytra(cx + offX, cy + offY, u * 2, col);

                // arrow grows from the elytra, eased so it doesn't snap
                double fadeRate = Math.min(1, c.dt * 8);
                if (hot) {
                    if (arrowA < 0.05) { dirX = ax; dirY = ay; pushS = push; }
                    double turn = Math.min(1, c.dt * 6);
                    dirX += (ax - dirX) * turn;
                    dirY += (ay - dirY) * turn;
                    double dl = Math.hypot(dirX, dirY);
                    if (dl > 1e-6) { dirX /= dl; dirY /= dl; }
                    pushS += (push - pushS) * turn;
                }
                arrowA += ((hot ? 1 : 0) - arrowA) * fadeRate;
                if (arrowA > 0.03) {
                    double ex = cx + offX, ey = cy + offY;
                    double from = u * 13, reach = Math.max(from + u * 4, radar - u * 2 - Math.hypot(offX, offY));
                    double len = Math.min(from + u * 6 + pushS * (radar - u * 20) * 0.6, reach);
                    int a = (int) (255 * visible * arrowA);
                    for (double k = from; k < len; k += u * 1.5)
                        c.quad(ex + dirX * k - u * 1.5, ey + dirY * k - u * 1.5, u * 3, u * 3, c.whiten(ac, 0.35, a));
                    for (int k = 0; k < 6; k++) {          // head
                        double hx = ex + dirX * (len - k * u * 1.6), hy = ey + dirY * (len - k * u * 1.6);
                        for (int j = -k; j <= k; j++)
                            c.quad(hx - dirY * j * u * 1.2 - u * 0.75, hy + dirX * j * u * 1.2 - u * 0.75, u * 1.5, u * 1.5, c.whiten(ac, 0.35, a));
                    }
                }

                for (int k = 1; k <= 4; k++)
                    c.quad(tx - bx * k * u * 4 - u, ty - by * k * u * 4 - u, u * 2, u * 2, c.rgb(ac, (int) ((70 - k * 14) * visible)));
                drawThreat(c, active.kind(), tx, ty, bx, by,
                    hot ? c.whiten(ac, 0.6, (int) (255 * visible)) : c.rgb(ac, (int) (235 * visible)));

                // legend uses the same shapes as the circles, names take the room they need, distances right aligned
                List<Ring> rows = new ArrayList<>(rings);
                if (spear != null) rows.add(spear);
                double lx = below ? sx + u * 10 : sx + sw * 0.5, edge = sx + sw - u * 8;
                double total = (rows.size() + 2) * rowH;
                double ly = below ? legendTop : cy - total / 2;
                c.text("Steers you away from:", lx, ly, c.rgb(col, 130));
                for (int i = 0; i < rows.size(); i++) {
                    Ring r = rows.get(i);
                    SettingColor rc = PanelCanvas.resolve(r.accent(), c.primary, c.secondary);
                    boolean on = r == active;
                    double yy = ly + (i + 1) * rowH;
                    if (on) {
                        c.quad(lx - u * 3, yy - u * 2, edge + u * 4 - lx + u * 3, th + u * 4, c.rgb(rc, 32));
                        c.quad(lx - u * 3, yy - u * 2, u * 1.5, th + u * 4, c.rgb(rc, 255));
                    }
                    drawThreat(c, r.kind(), lx + u * 6, yy + th / 2, 1, 0, c.rgb(rc, on ? 255 : 170));
                    c.text(r.name(), lx + u * 16, yy, on ? c.whiten(rc, 0.45, 255) : c.rgb(rc, 170));
                    String dist = PanelCanvas.number(r.radius()) + " blocks";
                    c.text(dist, edge - c.textWidth(dist), yy, c.rgb(rc, on ? 230 : 150));
                }
                double sy2 = ly + (rows.size() + 1) * rowH;
                String status;
                if (predicting) {
                    status = inside ? (side ? "In range: sidestepping" : "In range: steering away")
                        : engaged ? "Path crosses circle: dodging" : "Passed by: carries on";
                } else {
                    status = hot ? (side ? "In range: sidestepping" : "In range: steering away") : "Out of range: ignored";
                }
                c.text(status, lx, sy2, hot ? c.whiten(ac, 0.45, 255) : c.rgb(col, 110));
            }
        };
    }

    // one avoidable thing at px, py, dx/dy = heading (arrow only)
    private static void drawThreat(PanelCanvas c, int kind, double px, double py, double dx, double dy, Color color) {
        double u = c.u;
        double len = Math.max(0.001, Math.hypot(dx, dy)), ux = dx / len, uy = dy / len;
        switch (kind) {
            case 0 -> {   // player
                c.quad(px - u * 1.5, py - u * 5, u * 3, u * 3, color);
                c.quad(px - u * 1.5, py - u * 1.5, u * 3, u * 5, color);
            }
            case 1 -> {   // wither skull
                c.quad(px - u * 3, py - u * 3, u * 6, u * 6, color);
                c.quad(px - u * 1.8, py - u * 1.2, u * 1.4, u * 1.4, c.rgb(0, 0, 0, 220));
                c.quad(px + u * 0.4, py - u * 1.2, u * 1.4, u * 1.4, c.rgb(0, 0, 0, 220));
            }
            case 2 -> {   // arrow
                for (int i = -2; i <= 1; i++) c.quad(px + ux * i * u * 3 - u * 0.75, py + uy * i * u * 3 - u * 0.75, u * 1.5, u * 1.5, color);
                c.quad(px + ux * u * 5 - u * 1.5, py + uy * u * 5 - u * 1.5, u * 3, u * 3, color);
            }
            case 4 -> {   // player with spear
                c.quad(px - u * 1.5, py - u * 5, u * 3, u * 3, color);
                c.quad(px - u * 1.5, py - u * 1.5, u * 3, u * 5, color);
                for (int i = 0; i < 3; i++) c.quad(px + ux * (u * 3 + i * u * 2.2) - u * 0.6, py + uy * (u * 3 + i * u * 2.2) - u * 0.6, u * 1.2, u * 1.2, color);
                c.quad(px + ux * u * 8.5 - u * 1.2, py + uy * u * 8.5 - u * 1.2, u * 2.4, u * 2.4, color);
            }
            case 5 -> {   // other entity
                c.quad(px - u * 3, py - u, u * 6, u * 2, color);
                c.quad(px - u, py - u * 3, u * 2, u * 6, color);
            }
            default -> {   // block
                c.quad(px - u * 3, py - u * 3, u * 6, u * 6, color);
                c.outline(px - u * 3, py - u * 3, u * 6, u * 6, u, c.rgb(0, 0, 0, 120));
            }
        }
    }
}
