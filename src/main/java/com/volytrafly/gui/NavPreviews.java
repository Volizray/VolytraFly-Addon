package com.volytrafly.gui;

import meteordevelopment.meteorclient.utils.render.color.Color;
import meteordevelopment.meteorclient.utils.render.color.SettingColor;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.DoubleSupplier;
import java.util.function.Supplier;

/** Top-down map previews for Autohighway and Autonav, 100 blocks each way, north up */
public final class NavPreviews {
    // accent colours for the Autonav map, shared with the switches
    public static final PanelCanvas.Accent LAVA = PanelCanvas.Accent.WARNING, WATER = PanelCanvas.Accent.SECONDARY,
        HIGHWAY = PanelCanvas.Accent.SOFT;

    private static final double HALF = 100;
    private static final double DG = Math.sqrt(0.5);
    // four highway lines: axes + diagonals
    private static final double[][] LINES = {{1, 0}, {0, 1}, {DG, DG}, {DG, -DG}};
    // same four, either direction (what Autonav picks from)
    private static final double[][] DIRS = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}, {DG, DG}, {-DG, -DG}, {DG, -DG}, {-DG, DG}};
    // on-highway tolerance for Autohighway, and how far ahead it joins the line
    private static final double JOIN_DIST = 4, JOIN_AHEAD = 8;
    // Autonav needs a highway to keep pointing at the goal for at least this far
    private static final double MIN_FOLLOW = 96;

    private NavPreviews() {}

    // square map and block to pixel mapping
    private record Map(double cx, double cy, double half, double ppb) {
        double x(double wx) { return cx + wx * ppb; }
        double y(double wz) { return cy + wz * ppb; }
        // text starts right of the map
        double textX(double u) { return cx + half + u * 14; }
    }

    // square map on the left, centred vertically, fills the height but leaves room for the text
    private static Map map(double sx, double sy, double sw, double sh, double u) {
        double side = Math.max(u * 60, Math.min(sh - u * 8, sw - u * 170));
        double half = side / 2;
        return new Map(sx + u * 4 + half, sy + sh / 2, half, half / HALF);
    }

    // narrowest picture that fits captions beside the map, chars = longest caption
    static double stackWidth(double u, double th, double besideH, int chars) {
        return Math.max(u * 300, besideH - u * 8 + u * 26 + chars * th * 0.6);
    }

    // picture height with the captions beside the map (rows * 6 for the longest caption block)
    private static double besideHeight(double u, double th) {
        return u * 10 + 6 * (th + u * 5) + th + u * 8;
    }

    // height with captions under the map, map keeps its size if width allows
    static double stackedHeight(double u, double w, double besideH, double textH) {
        double side = Math.max(u * 60, Math.min(w - u * 8, besideH - u * 8));
        return side + u * 24 + textH;
    }

    // narrow: captions under map. returns {map centre x, centre y, side, caption top}
    static double[] stackedLayout(double sx, double sy, double sw, double sh, double u, double textH) {
        double side = Math.max(u * 60, Math.min(sw - u * 8, sh - u * 24 - textH));
        double top = sy + Math.max(u * 8, (sh - side - u * 8 - textH) / 2);
        return new double[] {sx + sw / 2, top + side / 2, side, top + side + u * 8};
    }

    private static Map mapFrom(double[] layout) {
        double half = layout[2] / 2;
        return new Map(layout[0], layout[1], half, half / HALF);
    }

    private static double smooth(double t) {
        t = Math.max(0, Math.min(1, t));
        return t * t * (3 - 2 * t);
    }

    private static boolean inside(Map m, double x, double y) {
        return Math.abs(x - m.cx) <= m.half - 1 && Math.abs(y - m.cy) <= m.half - 1;
    }

    private static String fit(PanelCanvas c, double width, String... options) {
        for (String o : options) if (c.textWidth(o) <= width) return o;
        // nothing fits: cut the shortest option with '..'
        String cut = options[options.length - 1];
        while (cut.length() > 1 && c.textWidth(cut + "..") > width) cut = cut.substring(0, cut.length() - 1);
        return cut.length() < options[options.length - 1].length() ? cut + ".." : cut;
    }

    private static void frame(PanelCanvas c, Map m) {
        c.outline(m.cx - m.half, m.cy - m.half, m.half * 2, m.half * 2, c.u, c.rgb(c.primary, 45));
    }

    // dotted line between two points in blocks
    private static void dots(PanelCanvas c, Map m, double ax, double az, double bx, double bz, double step, double size, Color col) {
        double dx = bx - ax, dz = bz - az, len = Math.hypot(dx, dz);
        if (len < 1e-6) return;
        for (double k = 0; k <= len; k += step / m.ppb) c.quad(m.x(ax + dx / len * k) - size / 2, m.y(az + dz / len * k) - size / 2, size, size, col);
    }

    private static void highwayLine(PanelCanvas c, Map m, double ux, double uz, Color col, double size) {
        double reach = HALF / Math.max(Math.abs(ux), Math.abs(uz));
        dots(c, m, -ux * reach, -uz * reach, ux * reach, uz * reach, c.u * 4, size, col);
    }

    // arrow head ">" tip at px, py pointing along dx, dy
    private static void chevron(PanelCanvas c, double px, double py, double dx, double dy, double s, Color col) {
        for (int j = 0; j < 4; j++) {
            double bx = px - dx * j * s, by = py - dy * j * s;
            for (int side = -1; side <= 1; side += 2) {
                if (j == 0 && side == 1) continue;
                c.quad(bx - dy * side * j * s - s * 0.45, by + dx * side * j * s - s * 0.45, s * 0.9, s * 0.9, col);
            }
        }
    }

    private static void ringClipped(PanelCanvas c, Map m, double wx, double wz, double blocks, double dot, Color col) {
        double r = blocks * m.ppb, cx = m.x(wx), cy = m.y(wz);
        int n = Math.max(24, (int) (r * 1.6));
        for (int i = 0; i < n; i++) {
            double a = i * 2 * Math.PI / n, x = cx + Math.cos(a) * r, y = cy + Math.sin(a) * r;
            if (inside(m, x, y)) c.quad(x - dot / 2, y - dot / 2, dot, dot, col);
        }
    }

    private static void discClipped(PanelCanvas c, Map m, double wx, double wz, double blocks, Color col) {
        double u = c.u, r = blocks * m.ppb, cx = m.x(wx), cy = m.y(wz);
        double left = m.cx - m.half + u, right = m.cx + m.half - u, top = m.cy - m.half + u, bottom = m.cy + m.half - u;
        for (double dy = -r; dy < r; dy += u) {
            double yy = cy + dy;
            if (yy < top || yy + u > bottom) continue;
            double half = Math.sqrt(Math.max(0, r * r - (dy + u / 2) * (dy + u / 2)));
            double x0 = Math.max(cx - half, left), x1 = Math.min(cx + half, right);
            if (x1 > x0) c.quad(x0, yy, x1 - x0, u, col);
        }
    }

    private static String heading(double ux, double uz) {
        String ns = uz < -0.1 ? "north" : uz > 0.1 ? "south" : "";
        String ew = ux > 0.1 ? "east" : ux < -0.1 ? "west" : "";
        if (ns.isEmpty()) return ew;
        if (ew.isEmpty()) return ns;
        return ns + "-" + ew;
    }


    // autohighway: joins the nearest highway, then follows it away or back to 0, 0
    // away/towards works like the flight code
    public static PanelSetting.Preview autohighway(BooleanSupplier towardsCentre) {
        return new PanelSetting.Preview() {
            private static final double[] ANGLES = {22, 118, 205, 296, 160, 337};
            private static final double RADIUS = 66, LOCK = 1.0, HOLD = 1.3, SPEED = 70;
            private int idx;
            private double t;
            private boolean lastTowards;

            @Override
            public double height(double u, double th) {
                // same size as the Autonav picture
                return besideHeight(u, th);
            }

            // five caption rows, the last one is the status
            private double textHeight(double u, double th) {
                return (th + u * 5) * 4.8 + th;
            }

            @Override
            public double minWidth(double u, double th) {
                return stackWidth(u, th, besideHeight(u, th), 26);
            }

            @Override
            public double height(double u, double th, double w) {
                return w < minWidth(u, th) ? stackedHeight(u, w, besideHeight(u, th), textHeight(u, th)) : besideHeight(u, th);
            }

            @Override
            public void draw(PanelCanvas c, double sx, double sy, double sw, double sh) {
                double u = c.u, th = c.th;
                SettingColor col = c.primary;
                // narrow: captions go under the map instead of squeezing it
                boolean below = sw < minWidth(u, th);
                double[] lay = below ? stackedLayout(sx, sy, sw, sh, u, textHeight(u, th)) : null;
                Map m = below ? mapFrom(lay) : map(sx, sy, sw, sh, u);
                boolean towards = towardsCentre.getAsBoolean();
                if (towards != lastTowards) { lastTowards = towards; t = 0; }   // changing it re-locks, like the real thing

                // start + nearest line
                double ang = Math.toRadians(ANGLES[idx]);
                double px = Math.cos(ang) * RADIUS, pz = Math.sin(ang) * RADIUS;
                double[] dir = LINES[0];
                double nearest = Double.MAX_VALUE;
                for (double[] l : LINES) {
                    double d = Math.abs(px * l[1] - pz * l[0]);
                    if (d < nearest) { nearest = d; dir = l; }
                }
                double dot = px * dir[0] + pz * dir[1];
                double sign = (dot >= 0) == !towards ? 1 : -1;
                double ux = dir[0] * sign, uz = dir[1] * sign;

                // already on it, or joins a bit ahead
                double along = px * ux + pz * uz;
                double fx = ux * along, fz = uz * along;
                double lateral = Math.hypot(px - fx, pz - fz);
                // stops short of the map edge so the elytra stays in view
                double edge = (HALF - 13) / Math.max(Math.abs(ux), Math.abs(uz));
                double entry = lateral <= JOIN_DIST ? along : along + lateral + JOIN_AHEAD;
                entry = towards ? Math.min(entry, 0) : Math.min(entry, edge - 6);
                double end = towards ? 0 : edge;
                double ex = ux * entry, ez = uz * entry;

                double runTime = Math.abs(end - entry) / SPEED;
                t += c.dt;
                int phase = t < LOCK ? 0 : t < LOCK + runTime ? 1 : 2;
                if (t > LOCK + runTime + HOLD) { idx = (idx + 1) % ANGLES.length; t = 0; phase = 0; }
                double ox, oz;   // elytra pos
                if (phase == 0) {
                    double k = smooth(t / LOCK);
                    ox = px + (ex - px) * k;
                    oz = pz + (ez - pz) * k;
                } else {
                    double reached = phase == 1 ? entry + (end - entry) * (t - LOCK) / Math.max(runTime, 1e-6) : end;
                    ox = ux * reached;
                    oz = uz * reached;
                }

                frame(c, m);
                // highways, locked one lit
                for (double[] l : LINES) {
                    boolean mine = l == dir;
                    highwayLine(c, m, l[0], l[1], mine ? c.whiten(col, 0.25, 190) : c.rgb(col, 38), mine ? u * 1.6 : u * 1.1);
                }
                // direction arrows
                double a0 = Math.min(entry, end), a1 = Math.max(entry, end), spacing = 26;
                double step = ((t * 22) % spacing);
                for (double a = a0 + (end > entry ? step : spacing - step); a > a0 + 2 && a < a1 - 2; a += spacing)
                    chevron(c, m.x(ux * a), m.y(uz * a), end >= entry ? ux : -ux, end >= entry ? uz : -uz, u * 1.3, c.whiten(col, 0.4, 150));
                // centre and start
                c.ring(m.x(0), m.y(0), u * 3.5, u * 1.2, c.rgb(col, 230));
                c.text("0, 0", m.x(0) + u * 6, m.y(0) + u * 2, c.rgb(col, 170));
                c.ring(m.x(px), m.y(pz), u * 2.5, u * 1, c.rgb(col, 90));
                dots(c, m, px, pz, ex, ez, u * 3.5, u * 1.1, c.rgb(col, 130));
                if (phase >= 1) dots(c, m, ex, ez, ox, oz, u * 3, u * 1.4, c.whiten(col, 0.4, 230));
                c.elytra(m.x(ox), m.y(oz), u * 1.5, col);

                double rowH = th + u * 5, tx = below ? sx + u * 10 : m.textX(u), room = sx + sw - u * 8 - tx;
                double ty = below ? lay[3] : sy + Math.max(u * 10, (sh - (rowH * 4.8 + th)) / 2);   // text centred vertically
                c.text(fit(c, room, "Highways run through 0, 0", "Highways cross at 0, 0", "Highways at 0, 0"), tx, ty, c.rgb(col, 150));
                c.text(fit(c, room, "along the axes and diagonals", "axes and diagonals", "axes + diagonals"), tx, ty + rowH, c.rgb(col, 150));
                String name = heading(ux, uz);
                c.text(fit(c, room, "Locked onto the " + name + " highway", "Locked onto: " + name, "Locked: " + name, name), tx, ty + rowH * 2.5, c.whiten(col, 0.5, 255));
                c.text(fit(c, room, towards ? "Flies towards the centre" : "Flies away from the centre", towards ? "Towards the centre" : "Away from centre", towards ? "To centre" : "From centre"),
                    tx, ty + rowH * 3.5, c.rgb(col, 210));
                String status = phase == 0 ? "Merging onto it"
                    : phase == 1 ? "Following the highway"
                    : towards ? "Arrived at the centre" : "Carries on to the world edge";
                c.text(fit(c, room, status, phase == 0 ? "Merging" : phase == 1 ? "Following it" : towards ? "Arrived" : "On to the edge", phase == 2 && !towards ? "To the edge" : "Following"), tx, ty + rowH * 4.8, phase == 2 ? c.whiten(c.zone(1), 0.3, 255) : c.whiten(col, 0.5, 255));
            }
        };
    }


    private static final double[] START = {-84, 30}, GOAL = {60, -34};
    // lava and water x, z, radius, both across the straight path
    private static final double[] LAVA_POOL = {-50, 18, 11}, WATER_POOL = {6, -15, 9};
    // route clearance from a pool edge
    private static final double CLEARANCE = 4;

    // closest approach of line a-b to pool centre
    private static double[] closest(double[] a, double[] b, double[] h) {
        double dx = b[0] - a[0], dz = b[1] - a[1], len2 = dx * dx + dz * dz;
        double k = len2 < 1e-9 ? 0 : Math.max(0, Math.min(1, ((h[0] - a[0]) * dx + (h[1] - a[1]) * dz) / len2));
        return new double[]{a[0] + dx * k, a[1] + dz * k};
    }

    // adds b to the route, bending round any pool the straight line would cross
    private static void addLeg(List<double[]> route, double[] b, List<double[]> pools) {
        double[] a = route.getLast();
        List<double[]> hit = new ArrayList<>();
        for (double[] h : pools) {
            double[] cp = closest(a, b, h);
            if (Math.hypot(cp[0] - h[0], cp[1] - h[1]) < h[2] + CLEARANCE) hit.add(h);
        }
        hit.sort(Comparator.comparingDouble(h -> Math.hypot(h[0] - a[0], h[1] - a[1])));
        for (double[] h : hit) {
            double[] cp = closest(a, b, h);
            double nx = cp[0] - h[0], nz = cp[1] - h[1], d = Math.hypot(nx, nz);
            if (d < 1e-6) { nx = -(b[1] - a[1]); nz = b[0] - a[0]; d = Math.hypot(nx, nz); }
            double reach = (h[2] + CLEARANCE) * 1.2;
            route.add(new double[]{h[0] + nx / d * reach, h[1] + nz / d * reach});
        }
        route.add(b);
    }

    // highway Autonav would take from the start, or null
    private static double[] pickHighway() {
        double toGoal = Math.hypot(GOAL[0] - START[0], GOAL[1] - START[1]);
        double best = Double.MAX_VALUE;
        double[] pick = null;
        for (double[] d : DIRS) {
            double along = START[0] * d[0] + START[1] * d[1];
            double lateral = Math.hypot(START[0] - d[0] * along, START[1] - d[1] * along);
            if (lateral >= toGoal || lateral >= best) continue;
            if (usable(d, d[0] * along, d[1] * along) < MIN_FOLLOW) continue;
            best = lateral;
            pick = d;
        }
        return pick;
    }

    // how far further along u from a point the highway stays within 45 deg of the goal
    private static double usable(double[] u, double fx, double fz) {
        double rx = GOAL[0] - fx, rz = GOAL[1] - fz;
        return (rx * u[0] + rz * u[1]) - Math.abs(rx * u[1] - rz * u[0]);
    }

    // planned route in blocks, start to the edge of the arrival circle
    private static List<double[]> plan(boolean lava, boolean water, double[] highway, double radius) {
        List<double[]> pools = new ArrayList<>();
        if (lava) pools.add(LAVA_POOL);
        if (water) pools.add(WATER_POOL);
        List<double[]> route = new ArrayList<>();
        route.add(START);
        if (highway != null) {
            double along = START[0] * highway[0] + START[1] * highway[1];
            double fx = highway[0] * along, fz = highway[1] * along;
            double lateral = Math.hypot(START[0] - fx, START[1] - fz);
            if (lateral > JOIN_DIST) addLeg(route, new double[]{fx, fz}, pools);
            // rides it until it's more than 45 deg off the goal
            double ride = usable(highway, fx, fz);
            addLeg(route, new double[]{fx + highway[0] * ride, fz + highway[1] * ride}, pools);
        }
        addLeg(route, GOAL, pools);

        // ends once inside the arrival radius
        List<double[]> cut = new ArrayList<>();
        cut.add(route.getFirst());
        for (int i = 1; i < route.size(); i++) {
            double[] a = route.get(i - 1), b = route.get(i);
            if (Math.hypot(b[0] - GOAL[0], b[1] - GOAL[1]) > radius) { cut.add(b); continue; }
            double dx = b[0] - a[0], dz = b[1] - a[1], fx = a[0] - GOAL[0], fz = a[1] - GOAL[1];
            double qa = dx * dx + dz * dz, qb = 2 * (fx * dx + fz * dz), qc = fx * fx + fz * fz - radius * radius;
            double disc = qb * qb - 4 * qa * qc;
            double k = qa < 1e-9 || qc <= 0 ? 0 : disc < 0 ? 1 : Math.max(0, Math.min(1, (-qb - Math.sqrt(disc)) / (2 * qa)));
            cut.add(new double[]{a[0] + dx * k, a[1] + dz * k});
            break;
        }
        return cut;
    }

    // autonav: start to coords, avoids lava/water if on, can ride a highway
    // mouse shows which button picks a map spot
    public static PanelSetting.Preview autonav(BooleanSupplier avoidLava, BooleanSupplier avoidWater, BooleanSupplier prioritiseHighways,
                                               DoubleSupplier arrivalRadius, Supplier<String> clickButton, BooleanSupplier closeMap) {
        return new PanelSetting.Preview() {
            private static final double SPEED = 60, HOLD = 1.3;
            private double travelled, hold;

            @Override
            public double height(double u, double th) {
                return besideHeight(u, th);
            }

            // legend + mouse + status rows, always counted so the size is fixed
            private double textHeight(double u, double th) {
                return (th + u * 5) * 4 + u + th + (th + u * 2) + u * 5 + th;
            }

            @Override
            public double minWidth(double u, double th) {
                return stackWidth(u, th, besideHeight(u, th), 25);
            }

            @Override
            public double height(double u, double th, double w) {
                return w < minWidth(u, th) ? stackedHeight(u, w, besideHeight(u, th), textHeight(u, th)) : besideHeight(u, th);
            }

            @Override
            public void draw(PanelCanvas c, double sx, double sy, double sw, double sh) {
                double u = c.u, th = c.th;
                SettingColor col = c.primary;
                SettingColor lavaCol = PanelCanvas.resolve(LAVA, c.primary, c.secondary);
                SettingColor waterCol = PanelCanvas.resolve(WATER, c.primary, c.secondary);
                SettingColor hwyCol = PanelCanvas.resolve(HIGHWAY, c.primary, c.secondary);
                // narrow: captions go under the map instead of squeezing it
                boolean below = sw < minWidth(u, th);
                double[] lay = below ? stackedLayout(sx, sy, sw, sh, u, textHeight(u, th)) : null;
                Map m = below ? mapFrom(lay) : map(sx, sy, sw, sh, u);
                boolean lava = avoidLava.getAsBoolean(), water = avoidWater.getAsBoolean(), hwyOn = prioritiseHighways.getAsBoolean();
                double radius = Math.max(1, arrivalRadius.getAsDouble());

                double[] highway = hwyOn ? pickHighway() : null;
                List<double[]> route = plan(lava, water, highway, radius);
                double[] cum = new double[route.size()];
                for (int i = 1; i < cum.length; i++) cum[i] = cum[i - 1] + Math.hypot(route.get(i)[0] - route.get(i - 1)[0], route.get(i)[1] - route.get(i - 1)[1]);
                double total = cum[cum.length - 1];

                if (travelled >= total) {
                    travelled = total;
                    hold += c.dt;
                    if (hold > HOLD) { travelled = 0; hold = 0; }
                } else {
                    travelled = Math.min(total, travelled + SPEED * c.dt);
                }
                double ex = START[0], ez = START[1];
                for (int i = 1; i < cum.length; i++) {
                    if (travelled > cum[i]) continue;
                    double k = (travelled - cum[i - 1]) / Math.max(cum[i] - cum[i - 1], 1e-6);
                    ex = route.get(i - 1)[0] + (route.get(i)[0] - route.get(i - 1)[0]) * k;
                    ez = route.get(i - 1)[1] + (route.get(i)[1] - route.get(i - 1)[1]) * k;
                    break;
                }
                if (travelled >= total) { ex = route.getLast()[0]; ez = route.getLast()[1]; }
                boolean arrived = travelled >= total;

                frame(c, m);

                // highways, only while searching, taken one lit
                if (hwyOn)
                    for (double[] l : LINES) {
                        boolean taken = highway != null && Math.abs(l[0] * highway[1] - l[1] * highway[0]) < 1e-6;
                        highwayLine(c, m, l[0], l[1], c.rgb(hwyCol, taken ? 200 : 55), taken ? u * 1.6 : u * 1.1);
                    }

                // pools, with a keep-out ring when avoided
                drawPool(c, m, LAVA_POOL, lavaCol, lava);
                drawPool(c, m, WATER_POOL, waterCol, water);

                // goal + arrival circle
                discClipped(c, m, GOAL[0], GOAL[1], radius, c.rgb(col, 20));
                ringClipped(c, m, GOAL[0], GOAL[1], radius, u * 1.2, c.rgb(col, 190));
                double gx = m.x(GOAL[0]), gy = m.y(GOAL[1]);
                c.quad(gx - u * 3, gy - u * 0.75, u * 6, u * 1.5, c.whiten(col, 0.5, 255));
                c.quad(gx - u * 0.75, gy - u * 3, u * 1.5, u * 6, c.whiten(col, 0.5, 255));

                // route faint, flown part bright
                for (int i = 1; i < route.size(); i++) {
                    double[] a = route.get(i - 1), b = route.get(i);
                    dots(c, m, a[0], a[1], b[0], b[1], u * 3.5, u * 1.1, c.rgb(col, 120));
                    if (travelled > cum[i - 1]) {
                        double k = Math.min(1, (travelled - cum[i - 1]) / Math.max(cum[i] - cum[i - 1], 1e-6));
                        dots(c, m, a[0], a[1], a[0] + (b[0] - a[0]) * k, a[1] + (b[1] - a[1]) * k, u * 3, u * 1.5, c.whiten(col, 0.4, 240));
                    }
                }
                c.ring(m.x(START[0]), m.y(START[1]), u * 2.5, u * 1, c.rgb(col, 110));
                c.elytra(m.x(ex), m.y(ez), u * 1.5, col);

                // text rows, one per thing
                double rowH = th + u * 5, tx = below ? sx + u * 10 : m.textX(u), room = sx + sw - u * 8 - tx - u * 12;
                // text centred above the status line
                double blockH = rowH * 4 + u + th + (closeMap.getAsBoolean() ? th + u * 2 : 0);
                double ty = below ? lay[3] : sy + Math.max(u * 8, (sh - th - u * 9 - blockH) / 2);
                double sw5 = u * 5;
                legendRow(c, tx, ty, th, lavaCol, lava,
                    fit(c, room, lava ? "Goes round lava" : "Ignores lava", lava ? "Avoids lava" : "Lava ok"));
                legendRow(c, tx, ty + rowH, th, waterCol, water,
                    fit(c, room, water ? "Goes round water" : "Ignores water", water ? "Avoids water" : "Water ok"));
                double hy = ty + rowH * 2;
                for (int i = 0; i < 3; i++) c.quad(tx + i * u * 2.2, hy + th / 2 - u * 0.6, u * 1.3, u * 1.3, c.rgb(hwyCol, hwyOn ? 255 : 90));
                c.text(fit(c, room, hwyOn ? "Rides highways" : "Ignores highways", hwyOn ? "Highways on" : "Highways off"), tx + u * 12, hy, hwyOn ? c.whiten(hwyCol, 0.45, 255) : c.rgb(hwyCol, 120));
                double ay = ty + rowH * 3;
                c.ring(tx + sw5 / 2 + u, ay + th / 2, u * 2.6, u * 1, c.rgb(col, 230));
                String blocks = PanelCanvas.number(radius) + (radius == 1 ? " block" : " blocks");
                c.text(fit(c, room, "Arrives within " + blocks, "Arrives " + blocks + " out", blocks),
                    tx + u * 12, ay, c.whiten(col, 0.45, 255));

                // mouse button for picking a spot
                double my = ty + rowH * 4 + u * 1;
                drawMouse(c, tx, my, clickButton.get());
                double mroom = room - u * 2;   // these start 14 u in, the legend rows 12
                c.text(fit(c, mroom, "Map click: " + clickButton.get(), "Click: " + clickButton.get(), clickButton.get()), tx + u * 14, my, c.rgb(col, 210));
                if (closeMap.getAsBoolean()) c.text(fit(c, mroom, "then closes the map", "then closes it", "closes map"), tx + u * 14, my + th + u * 2, c.rgb(col, 130));

                String status;
                SettingColor sc = col;
                if (arrived) {
                    status = "Arrived";
                    sc = c.zone(1);
                } else if (!lava && inPool(LAVA_POOL, ex, ez)) {
                    status = "Flying over lava";
                    sc = lavaCol;
                } else if (!water && inPool(WATER_POOL, ex, ez)) {
                    status = "Flying over water";
                    sc = waterCol;
                } else {
                    status = "Flying the route";
                }
                // beside the map the status sits at the bottom, under it right after the captions
                double statusY = below ? ty + rowH * 4 + u + th + (th + u * 2) + u * 5 : sy + sh - th - u * 5;
                c.text(fit(c, room + u * 12, status, status.replace("Flying over ", "Over ").replace("Flying the route", "Flying")), tx, statusY, c.whiten(sc, 0.4, 255));
            }
        };
    }

    private static boolean inPool(double[] h, double x, double z) {
        return Math.hypot(x - h[0], z - h[1]) <= h[2];
    }

    private static void drawPool(PanelCanvas c, Map m, double[] pool, SettingColor col, boolean avoided) {
        double u = c.u;
        discClipped(c, m, pool[0], pool[1], pool[2], c.rgb(col, avoided ? 80 : 55));
        ringClipped(c, m, pool[0], pool[1], pool[2], u * 1.3, c.rgb(col, avoided ? 255 : 150));
        if (avoided) ringClipped(c, m, pool[0], pool[1], pool[2] + CLEARANCE, u * 0.9, c.rgb(col, 110));
    }

    // coloured square + text
    private static void legendRow(PanelCanvas c, double x, double y, double th, SettingColor col, boolean on, String text) {
        double u = c.u;
        c.quad(x, y + th / 2 - u * 3, u * 6, u * 6, c.rgb(col, on ? 255 : 90));
        c.text(text, x + u * 12, y, on ? c.whiten(col, 0.45, 255) : c.rgb(col, 120));
    }

    // mouse from above, chosen button lit
    private static void drawMouse(PanelCanvas c, double x, double y, String button) {
        double u = c.u, w = u * 10, h = u * 13, top = u * 5;
        SettingColor col = c.primary;
        boolean left = button.equals("Left"), mid = button.equals("Middle"), right = button.equals("Right");
        c.quad(x, y, u * 4, top, left ? c.whiten(col, 0.4, 255) : c.rgb(col, 40));
        c.quad(x + u * 4, y, u * 2, top, mid ? c.whiten(col, 0.4, 255) : c.rgb(col, 70));
        c.quad(x + u * 6, y, u * 4, top, right ? c.whiten(col, 0.4, 255) : c.rgb(col, 40));
        c.quad(x, y + top, w, h - top, c.rgb(col, 25));
        c.outline(x, y, w, h, u * 0.8, c.rgb(col, 190));
    }
}
