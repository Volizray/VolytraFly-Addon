package com.volytrafly.hud;

import com.volytrafly.modules.movement.volytrafly.AutonavVisualState;
import com.volytrafly.modules.movement.volytrafly.VolytraFly;
import meteordevelopment.meteorclient.events.render.Render2DEvent;
import meteordevelopment.meteorclient.renderer.Renderer2D;
import meteordevelopment.meteorclient.systems.modules.Modules;
import meteordevelopment.meteorclient.utils.render.NametagUtils;
import meteordevelopment.meteorclient.utils.render.color.Color;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3d;

import java.util.ArrayList;
import java.util.List;

import static meteordevelopment.meteorclient.MeteorClient.mc;

/** Autonav route line */
public final class AutonavRouteVisual {
    private static final int CORE_ALPHA = 235;
    private static final double HIGHLIGHT_HALF = 0.5;
    private static final int HIGHLIGHT_ALPHA = 200;
    private static final double HIGHLIGHT_WHITEN = 0.6; // how far the highlight is pulled towards white
    private static final double MIN_POINT_GAP = 0.75;
    private static final double MAX_MITER = 2.0;

    // shaping: the planner already straightened the route nodes
    private static final double MIN_NODE_SPACING = 2.5;
    private static final double CORNER_RADIUS = 3.0;
    private static final double CORNER_FRACTION = 0.4;
    private static final int CORNER_SUBDIVISIONS = 5;

    private static final double NEAR_DEPTH = 0.35;
    private static final double FAR_DEPTH = 300.0;

    // arrow spacing and speed along the route, blocks
    private static final double ARROW_SPACING = 24.0;
    private static final double ARROW_SPEED = 24.0;
    private static final double ARROW_RANGE = 220.0;
    private static final double ARROW_WORLD_SIZE = 1.5;
    private static final double ARROW_MIN_PIXELS = 4.5;
    private static final double ARROW_MAX_PIXELS = 15.0;
    private static final double ARROW_FADE_BLOCKS = 6.0;
    private static final int MAX_ARROWS = 80;

    // destination ring
    private static final double MARKER_WORLD_RADIUS = 2.5;
    private static final double MARKER_MIN_PIXELS = 6.0;
    private static final double MARKER_MAX_PIXELS = 26.0;
    private static final int MARKER_SEGMENTS = 28;

    // waiting (not being flown)
    private static final double WAITING_MIN_ALPHA = 0.25;
    private static final double WAITING_MAX_ALPHA = 0.6;
    private static final double PULSE_SPEED = 3.0;
    private static final int NO_ROUTE_RED = 255, NO_ROUTE_GREEN = 70, NO_ROUTE_BLUE = 70;

    // this frame's strength of everything drawn
    private double alphaScale = 1.0;

    private final CrtEffect crt = new CrtEffect();
    // targeted schematic block edges get their own CRT on/off
    private final CrtEffect blockCrt = new CrtEffect();
    // block whose edges are drawn
    private BlockPos shownBlock;
    private final List<List<double[]>> blockStrips = new ArrayList<>();
    // which of the two effects the helpers send triangles through
    private CrtEffect fx = crt;
    private final Color scratch = new Color(255, 255, 255, 255);
    private long lastFrameNanos;

    // last live route, kept
    private final List<Vec3> route = new ArrayList<>();
    private final List<Vec3> fresh = new ArrayList<>();

    // this frame's world-space line (start, smoothed route, destination)
    private final List<Vec3> poly = new ArrayList<>();
    private double[] cum = new double[0];

    // this frame's screen-space pieces
    private final List<List<double[]>> strips = new ArrayList<>();

    // camera for this frame
    private double camX, camY, camZ, fwdX, fwdY, fwdZ, rightX, rightZ;

    private final double[] screenA = new double[2];
    private final double[] screenB = new double[2];

    @SuppressWarnings("unused") // called by Meteor's event bus
    @EventHandler
    private void onRender2D(Render2DEvent event) {
        long now = System.nanoTime();
        double dt = lastFrameNanos == 0 ? 0 : (now - lastFrameNanos) / 1.0e9;
        lastFrameNanos = now;

        VolytraFly module = Modules.get().get(VolytraFly.class);
        Player self = mc.player;
        ClientLevel world = mc.level;
        if (module == null || self == null || world == null) return;

        BlockPos targetBlock = module.isActive() ? module.getSchematicTargetBlock() : null;
        boolean live = module.isActive() && (module.autonavRoute.get() || targetBlock != null) && module.getAutonavRoute(fresh);
        boolean pending = live && !route.isEmpty() && module.isAutonavRoutePending();
        if (live && !pending) {
            route.clear();
            route.addAll(fresh);
        }
        crt.update(dt, live, module.crtOverlay.get());
        if (!crt.visible()) {
            // power-off finished, forget the old route
            route.clear();
        }

        if (targetBlock != null) shownBlock = targetBlock;
        blockCrt.update(dt, targetBlock != null, module.crtOverlay.get());
        if (!blockCrt.visible()) shownBlock = null;

        boolean drawRoute = crt.visible() && !route.isEmpty();
        boolean drawBlock = blockCrt.visible() && shownBlock != null;
        if (!drawRoute && !drawBlock) return;

        Entity cameraEntity = mc.getCameraEntity() != null ? mc.getCameraEntity() : self;
        double yaw = Math.toRadians(cameraEntity.getViewYRot(event.tickDelta));
        double pitch = Math.toRadians(cameraEntity.getViewXRot(event.tickDelta));
        Vec3 eye = cameraEntity.getEyePosition(event.tickDelta);
        camX = eye.x();
        camY = eye.y();
        camZ = eye.z();
        fwdX = -Math.sin(yaw) * Math.cos(pitch);
        fwdY = -Math.sin(pitch);
        fwdZ = Math.cos(yaw) * Math.cos(pitch);
        rightX = -Math.cos(yaw);
        rightZ = -Math.sin(yaw);

        Color setting = module.speedometerColor.get();

        Renderer2D.COLOR.begin();
        if (drawRoute) drawRoute(module, self, event.tickDelta, live, now, setting.r, setting.g, setting.b);
        if (drawBlock) drawBlockEdges(setting.r, setting.g, setting.b);
        Renderer2D.COLOR.render();
    }

    private void drawRoute(VolytraFly module, Player self, double tickDelta, boolean live, long now, int r, int g, int b) {
        // starts at the player, low so it's not on top of the view
        Vec3 start = new Vec3(
            self.xo + (self.getX() - self.xo) * tickDelta,
            self.yo + (self.getY() - self.yo) * tickDelta + 0.1,
            self.zo + (self.getZ() - self.zo) * tickDelta
        );
        buildPolyline(start);
        if (poly.size() < 2) return;

        buildStrips();
        if (strips.isEmpty()) return;

        double[] box = boundsOf(strips);

        AutonavVisualState state = live ? module.getAutonavVisualState() : AutonavVisualState.FLYING;
        boolean flying = state == AutonavVisualState.FLYING;
        if (flying) {
            alphaScale = 1.0;
        } else {
            double pulse = 0.5 + 0.5 * Math.sin(now / 1.0e9 * PULSE_SPEED);
            alphaScale = WAITING_MIN_ALPHA + (WAITING_MAX_ALPHA - WAITING_MIN_ALPHA) * pulse;
        }
        if (state == AutonavVisualState.NO_ROUTE) {
            r = NO_ROUTE_RED;
            g = NO_ROUTE_GREEN;
            b = NO_ROUTE_BLUE;
        }

        fx = crt;
        crt.begin(Renderer2D.COLOR::triangle, box[0], box[1], box[2] - box[0], box[3] - box[1]);

        for (List<double[]> strip : strips) drawNeonLine(dedupe(strip), r, g, b);
        if (flying) drawArrows(r, g, b, now / 1.0e9);
        drawMarker(r, g, b);

        crt.end(r, g, b);
    }

    private static double[] boundsOf(List<List<double[]>> pieces) {
        double minX = Double.MAX_VALUE, minY = Double.MAX_VALUE, maxX = -Double.MAX_VALUE, maxY = -Double.MAX_VALUE;
        for (List<double[]> strip : pieces) {
            for (double[] p : strip) {
                minX = Math.min(minX, p[0]);
                minY = Math.min(minY, p[1]);
                maxX = Math.max(maxX, p[0]);
                maxY = Math.max(maxY, p[1]);
            }
        }
        double screenW = mc.getWindow().getGuiScaledWidth();
        double screenH = mc.getWindow().getGuiScaledHeight();
        double pad = 40;
        minX = Math.max(0, minX - pad);
        minY = Math.max(0, minY - pad);
        maxX = Math.min(screenW, maxX + pad);
        maxY = Math.min(screenH, maxY + pad);
        if (maxX - minX < 8 || maxY - minY < 8) {
            minX = 0;
            minY = 0;
            maxX = screenW;
            maxY = screenH;
        }
        return new double[]{minX, minY, maxX, maxY};
    }

    // targeted block

    // 12 edges of the targeted schematic block as neon lines, same style as the route
    private void drawBlockEdges(int r, int g, int b) {
        BlockPos bp = shownBlock;
        double x0 = bp.getX(), y0 = bp.getY(), z0 = bp.getZ();
        double x1 = x0 + 1, y1 = y0 + 1, z1 = z0 + 1;

        blockStrips.clear();
        // four edges per axis
        for (int i = 0; i < 4; i++) {
            double u = (i & 1) == 0 ? 0 : 1, v = (i & 2) == 0 ? 0 : 1;
            addBlockEdge(new Vec3(x0, y0 + u, z0 + v), new Vec3(x1, y0 + u, z0 + v));
            addBlockEdge(new Vec3(x0 + u, y0, z0 + v), new Vec3(x0 + u, y1, z0 + v));
            addBlockEdge(new Vec3(x0 + u, y0 + v, z0), new Vec3(x0 + u, y0 + v, z1));
        }
        if (blockStrips.isEmpty()) return;

        double[] box = boundsOf(blockStrips);
        alphaScale = 1.0;
        blockCrt.begin(Renderer2D.COLOR::triangle, box[0], box[1], box[2] - box[0], box[3] - box[1]);
        fx = blockCrt;
        for (List<double[]> edge : blockStrips) drawNeonLine(edge, r, g, b);
        blockCrt.end(r, g, b);
    }

    // projects one block edge (cut to the depth range) and keeps it if visible
    private void addBlockEdge(Vec3 a, Vec3 b) {
        double dA = depth(a), dB = depth(b);
        if ((dA < NEAR_DEPTH && dB < NEAR_DEPTH) || (dA > FAR_DEPTH && dB > FAR_DEPTH)) return;
        if (dA < NEAR_DEPTH) a = a.add(b.subtract(a).scale((NEAR_DEPTH - dA) / (dB - dA)));
        else if (dB < NEAR_DEPTH) b = b.add(a.subtract(b).scale((NEAR_DEPTH - dB) / (dA - dB)));

        double[] pa = new double[2], pb = new double[2];
        if (projectFails(a, pa) || projectFails(b, pb)) return;
        ArrayList<double[]> edge = new ArrayList<>(2);
        edge.add(pa);
        edge.add(pb);
        List<double[]> clean = dedupe(edge);
        if (clean.size() >= 2) blockStrips.add(clean);
    }

    // world-space line

    // player + route points + destination into one world polyline
    private void buildPolyline(Vec3 start) {
        poly.clear();
        Vec3 dest = route.getLast();

        ArrayList<Vec3> pts = new ArrayList<>();
        pts.add(start);
        int nodeCount = route.size() - 1;
        for (int i = 0; i < nodeCount; i++) {
            boolean last = i == nodeCount - 1;
            Vec3 node = route.get(i);
            double gap = node.distanceTo(pts.getLast());
            if (last ? gap < 0.5 : gap < MIN_NODE_SPACING) continue;
            pts.add(node);
        }
        if (pts.size() > 2 && pts.get(pts.size() - 2).distanceTo(dest) < 0.05) pts.remove(pts.size() - 2);
        pts.add(dest);

        poly.add(pts.getFirst());
        for (int i = 1; i < pts.size() - 1; i++) {
            Vec3 prev = pts.get(i - 1), corner = pts.get(i), next = pts.get(i + 1);
            double inLength = corner.distanceTo(prev), outLength = next.distanceTo(corner);
            double radius = Math.min(CORNER_RADIUS, CORNER_FRACTION * Math.min(inLength, outLength));
            if (radius < 0.05) {
                poly.add(corner);
                continue;
            }
            // quadratic curve from just before the corner to just after, bent towards it
            Vec3 a = corner.add(prev.subtract(corner).scale(radius / inLength));
            Vec3 b = corner.add(next.subtract(corner).scale(radius / outLength));
            for (int k = 0; k <= CORNER_SUBDIVISIONS; k++) {
                double t = (double) k / CORNER_SUBDIVISIONS, u = 1 - t;
                poly.add(a.scale(u * u).add(corner.scale(2 * u * t)).add(b.scale(t * t)));
            }
        }
        poly.add(pts.getLast());
        computeLengths();
    }

    private void computeLengths() {
        if (cum.length < poly.size()) cum = new double[poly.size() * 2];
        cum[0] = 0;
        for (int i = 1; i < poly.size(); i++) cum[i] = cum[i - 1] + poly.get(i).distanceTo(poly.get(i - 1));
    }

    private Vec3 pointAt(double s) {
        int n = poly.size();
        if (s <= 0) return poly.getFirst();
        if (s >= cum[n - 1]) return poly.get(n - 1);
        int lo = 0, hi = n - 1;
        while (hi - lo > 1) {
            int mid = (lo + hi) >>> 1;
            if (cum[mid] <= s) lo = mid;
            else hi = mid;
        }
        double span = cum[hi] - cum[lo];
        double t = span < 1.0E-9 ? 0 : (s - cum[lo]) / span;
        Vec3 a = poly.get(lo), b = poly.get(hi);
        return a.add(b.subtract(a).scale(t));
    }

    private double depth(Vec3 p) {
        return (p.x() - camX) * fwdX + (p.y() - camY) * fwdY + (p.z() - camZ) * fwdZ;
    }

    private static boolean projectFails(Vec3 p, double[] out) {
        Vector3d v = new Vector3d(p.x(), p.y(), p.z());
        if (!NametagUtils.to2D(v, 1, false, false)) return true;
        out[0] = v.x;
        out[1] = v.y;
        return false;
    }

    // px per block at a world point, NaN if it can't be projected
    private double pixelsPerBlock(Vec3 p) {
        if (projectFails(p, screenA)) return Double.NaN;
        if (projectFails(p.add(rightX, 0, rightZ), screenB)) return Double.NaN;
        return Math.hypot(screenB[0] - screenA[0], screenB[1] - screenA[1]);
    }

    private void buildStrips() {
        strips.clear();
        List<double[]> current = null;
        boolean continues = false; // previous segment ended uncut

        for (int i = 0; i < poly.size() - 1; i++) {
            Vec3 a = poly.get(i), b = poly.get(i + 1);
            double dA = depth(a), dB = depth(b);

            double t0, t1;
            if (Math.abs(dB - dA) < 1.0E-9) {
                if (dA < NEAR_DEPTH || dA > FAR_DEPTH) { continues = false; continue; }
                t0 = 0;
                t1 = 1;
            } else {
                double tNear = (NEAR_DEPTH - dA) / (dB - dA);
                double tFar = (FAR_DEPTH - dA) / (dB - dA);
                t0 = Math.max(0, Math.min(tNear, tFar));
                t1 = Math.min(1, Math.max(tNear, tFar));
                if (t0 >= t1) { continues = false; continue; }
            }

            Vec3 ca = t0 > 0 ? a.add(b.subtract(a).scale(t0)) : a;
            Vec3 cb = t1 < 1 ? a.add(b.subtract(a).scale(t1)) : b;
            double[] pa = new double[2], pb = new double[2];
            if (projectFails(ca, pa) || projectFails(cb, pb)) { continues = false; continue; }

            if (current == null || !continues || t0 > 0) {
                current = new ArrayList<>();
                strips.add(current);
                current.add(pa);
            }
            current.add(pb);
            continues = t1 >= 1;
        }

        strips.removeIf(strip -> strip.size() < 2);
    }

    // strokes one screen strip as a neon tube
    private void drawNeonLine(List<double[]> pts, int r, int g, int b) {
        if (pts.size() < 2) return;

        double half = Glow.LINE_THICKNESS / 2;
        for (int i = 0; i < Glow.RADII.length; i++) ribbon(pts, half + Glow.RADII[i], r, g, b, Glow.ALPHA[i]);
        ribbon(pts, half, r, g, b, CORE_ALPHA);
        ribbon(pts, HIGHLIGHT_HALF, whiten(r), whiten(g), whiten(b), HIGHLIGHT_ALPHA);
    }

    private static List<double[]> dedupe(List<double[]> strip) {
        ArrayList<double[]> out = new ArrayList<>(strip.size());
        for (double[] p : strip) {
            if (out.isEmpty() || Math.hypot(p[0] - out.getLast()[0], p[1] - out.getLast()[1]) >= MIN_POINT_GAP) out.add(p);
        }
        return out;
    }

    // band of half-width along the points, mitred joints
    private void ribbon(List<double[]> pts, double half, int r, int g, int b, int a) {
        int n = pts.size();
        double[] lx = new double[n], ly = new double[n], rx = new double[n], ry = new double[n];

        for (int i = 0; i < n; i++) {
            double[] p = pts.get(i);
            double nx0 = 0, ny0 = 0, nx1 = 0, ny1 = 0;
            boolean hasPrev = i > 0, hasNext = i < n - 1;
            if (hasPrev) {
                double[] q = pts.get(i - 1);
                double dx = p[0] - q[0], dy = p[1] - q[1];
                double len = Math.hypot(dx, dy);
                nx0 = -dy / len;
                ny0 = dx / len;
            }
            if (hasNext) {
                double[] q = pts.get(i + 1);
                double dx = q[0] - p[0], dy = q[1] - p[1];
                double len = Math.hypot(dx, dy);
                nx1 = -dy / len;
                ny1 = dx / len;
            }
            double nx, ny, scale = 1;
            if (hasPrev && hasNext) {
                double mx = nx0 + nx1, my = ny0 + ny1;
                double mlen = Math.hypot(mx, my);
                if (mlen < 1.0E-6) {
                    nx = nx1;
                    ny = ny1;
                } else {
                    nx = mx / mlen;
                    ny = my / mlen;
                    scale = Math.min(MAX_MITER, 1.0 / Math.max(0.5, nx * nx0 + ny * ny0));
                }
            } else if (hasNext) {
                nx = nx1;
                ny = ny1;
            } else {
                nx = nx0;
                ny = ny0;
            }
            lx[i] = p[0] + nx * half * scale;
            ly[i] = p[1] + ny * half * scale;
            rx[i] = p[0] - nx * half * scale;
            ry[i] = p[1] - ny * half * scale;
        }

        scratch.set(r, g, b, (int) Math.round(a * alphaScale));
        for (int i = 0; i < n - 1; i++) {
            fx.triangle(lx[i], ly[i], rx[i], ry[i], rx[i + 1], ry[i + 1], scratch);
            fx.triangle(lx[i], ly[i], rx[i + 1], ry[i + 1], lx[i + 1], ly[i + 1], scratch);
        }
    }

    private void drawArrows(int r, int g, int b, double timeSeconds) {
        double length = cum[poly.size() - 1];
        if (length < 2) return;

        double phase = (timeSeconds * ARROW_SPEED) % ARROW_SPACING;
        // arrow k sits (k * spacing - phase) blocks short of the destination
        int kMin = Math.max(0, (int) Math.ceil((length - ARROW_RANGE + phase) / ARROW_SPACING));
        int kMax = (int) Math.floor((length + phase) / ARROW_SPACING);
        if (kMax - kMin + 1 > MAX_ARROWS) kMin = kMax - MAX_ARROWS + 1;

        for (int k = kMin; k <= kMax; k++) {
            double fromDest = k * ARROW_SPACING - phase;
            if (fromDest < 0) continue;
            double s = length - fromDest;
            if (s < 0) continue;

            double fade = Math.min(1, Math.min(s / ARROW_FADE_BLOCKS, fromDest / ARROW_FADE_BLOCKS));
            if (fade <= 0.02) continue;

            Vec3 here = pointAt(s);
            Vec3 next = pointAt(Math.min(length, s + ARROW_WORLD_SIZE));
            if (depth(here) < NEAR_DEPTH + 0.5 || depth(here) > FAR_DEPTH || depth(next) < NEAR_DEPTH) continue;

            double ppb = pixelsPerBlock(here);
            if (Double.isNaN(ppb)) continue;
            double[] p = {screenA[0], screenA[1]};
            if (projectFails(next, screenB)) continue;

            double dx = screenB[0] - p[0], dy = screenB[1] - p[1];
            double len = Math.hypot(dx, dy);
            if (len < 0.25) continue;
            dx /= len;
            dy /= len;

            double size = Math.max(ARROW_MIN_PIXELS, Math.min(ARROW_MAX_PIXELS, ppb * ARROW_WORLD_SIZE));
            drawChevron(p[0], p[1], dx, dy, size, r, g, b, fade);
        }
    }

    // chevron at (cx, cy) pointing along (dx, dy), neon layering
    private void drawChevron(double cx, double cy, double dx, double dy, double size, int r, int g, int b, double fade) {
        for (int i = 0; i < Glow.RADII.length; i++) {
            chevron(cx, cy, dx, dy, size + Glow.RADII[i], r, g, b, (int) Math.round(Glow.ALPHA[i] * fade));
        }
        chevron(cx, cy, dx, dy, size, r, g, b, (int) Math.round(CORE_ALPHA * fade));
        chevron(cx, cy, dx, dy, size * 0.45, whiten(r), whiten(g), whiten(b),
            (int) Math.round(HIGHLIGHT_ALPHA * fade));
    }

    private void chevron(double cx, double cy, double dx, double dy, double size, int r, int g, int b, int a) {
        a = (int) Math.round(a * alphaScale);
        if (a <= 0) return;
        double px = -dy;

        double tipX = cx + dx * size, tipY = cy + dy * size;
        double leftX = cx - dx * size * 0.7 + px * size * 0.85, leftY = cy - dy * size * 0.7 + dx * size * 0.85;
        double wingX = cx - dx * size * 0.7 - px * size * 0.85, wingY = cy - dy * size * 0.7 - dx * size * 0.85;
        double notchX = cx - dx * size * 0.1, notchY = cy - dy * size * 0.1;

        scratch.set(r, g, b, a);
        fx.triangle(tipX, tipY, leftX, leftY, notchX, notchY, scratch);
        fx.triangle(tipX, tipY, notchX, notchY, wingX, wingY, scratch);
    }

    // neon ring on the destination when in range and in front of the camera
    private void drawMarker(int r, int g, int b) {
        Vec3 dest = poly.getLast();
        double d = depth(dest);
        if (d < NEAR_DEPTH || d > FAR_DEPTH) return;

        double ppb = pixelsPerBlock(dest);
        if (Double.isNaN(ppb)) return;
        double cx = screenA[0], cy = screenA[1];
        double radius = Math.max(MARKER_MIN_PIXELS, Math.min(MARKER_MAX_PIXELS, ppb * MARKER_WORLD_RADIUS));

        ArrayList<double[]> ring = new ArrayList<>();
        for (int i = 0; i <= MARKER_SEGMENTS; i++) {
            double angle = 2 * Math.PI * i / MARKER_SEGMENTS;
            ring.add(new double[]{cx + Math.cos(angle) * radius, cy + Math.sin(angle) * radius});
        }
        drawNeonLine(ring, r, g, b);
    }

    private static int whiten(int channel) {
        return (int) Math.round(channel + (255 - channel) * HIGHLIGHT_WHITEN);
    }
}
