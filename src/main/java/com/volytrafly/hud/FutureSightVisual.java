package com.volytrafly.hud;

import com.volytrafly.modules.movement.volytrafly.FutureSightMode;
import com.volytrafly.modules.movement.volytrafly.VolytraFly;
import meteordevelopment.meteorclient.events.render.Render2DEvent;
import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.renderer.Renderer2D;
import meteordevelopment.meteorclient.systems.friends.Friends;
import meteordevelopment.meteorclient.systems.modules.Modules;
import meteordevelopment.meteorclient.utils.render.NametagUtils;
import meteordevelopment.meteorclient.utils.render.color.Color;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3d;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static meteordevelopment.meteorclient.MeteorClient.mc;

/** Future Sight, rotating ring drawn where each player will be in a second */
public final class FutureSightVisual {
    private static final int CIRCLE_SEGMENTS = 28;
    private static final double STUB_FRACTION = 0.55;       // stub length as a fraction of the radius
    private static final int LOOKAHEAD_TICKS = 20;          // 1 second
    private static final double VELOCITY_SMOOTHING = 0.4;
    private static final double MIN_LINE_PIXELS = 2.0;
    // vanilla player fall physics once per tick: vy = (vy - GRAVITY) * DRAG
    private static final double GRAVITY = 0.08;
    private static final double VERTICAL_DRAG = 0.98;

    private static final int MAX_RINGS = 32;
    private static final double COLLISION_RANGE = 64.0;
    // how far off screen things still get drawn
    private static final double SCREEN_MARGIN = 48.0;
    private static final int MAX_DASHES = 60;
    private static final int MIN_CIRCLE_SEGMENTS = 12;

    private final List<Player> tracked = new ArrayList<>();
    private final Set<UUID> present = new HashSet<>();
    private final Vector3d ringCentre = new Vector3d();
    private final Vector3d edge = new Vector3d();
    private final Vector3d playerScreen = new Vector3d();
    private final double[] clip = new double[2];
    private final double[] clipP = new double[4], clipQ = new double[4];

    // each player's recent movement per tick, smoothed
    private final Map<UUID, Vec3> velocity = new HashMap<>();

    // where each player should be one second from now
    private final Map<UUID, Vec3> predictedOffset = new HashMap<>();

    // fixed ring look
    private static final double RANGE = 256.0;
    private static final double SIZE_MULTIPLIER = 1.3;
    private static final double THICKNESS = 3.0;
    private static final double DASH_LENGTH = 8.0;
    private static final double ROTATION_SPEED = 90.0;
    private static final double PULSE_PERIOD = 3.0;

    private final CrtEffect crt = new CrtEffect();
    private final Color scratch = new Color(255, 255, 255, 255);
    private long lastFrameNanos;

    // true while Future Sight should be on: module running and setting enabled
    private static boolean live(VolytraFly module) {
        return module != null && module.isActive() && module.futureSight.get() != FutureSightMode.Off;
    }

    @SuppressWarnings("unused") // called by Meteor's event bus
    @EventHandler
    private void onTick(TickEvent.Post event) {
        VolytraFly module = Modules.get().get(VolytraFly.class);
        ClientLevel world = mc.level;
        Player self = mc.player;
        if (world == null || self == null || !(live(module) || crt.visible())) {
            velocity.clear();
            predictedOffset.clear();
            tracked.clear();
            return;
        }

        boolean ignoreFriends = module != null && module.futureSight.get() == FutureSightMode.IgnoreFriends;
        double rangeSq = RANGE * RANGE;
        tracked.clear();
        for (Player player : world.players()) {
            if (player == self) continue;
            if (self.distanceToSqr(player) > rangeSq) continue;
            if (ignoreFriends && Friends.get().isFriend(player)) continue;
            tracked.add(player);
        }
        if (tracked.size() > MAX_RINGS) {
            tracked.sort(Comparator.comparingDouble(self::distanceToSqr));
            tracked.subList(MAX_RINGS, tracked.size()).clear();
        }

        present.clear();
        for (Player player : tracked) {
            UUID id = player.getUUID();
            present.add(id);

            Vec3 moved = new Vec3(player.getX() - player.xo, player.getY() - player.yo, player.getZ() - player.zo);
            Vec3 smoothed = velocity.compute(id, (key, previous) -> previous == null
                ? moved
                : previous.scale(1 - VELOCITY_SMOOTHING).add(moved.scale(VELOCITY_SMOOTHING)));
            predictedOffset.put(id, predictOffset(world, self, player, smoothed));
        }
        velocity.keySet().retainAll(present);
        predictedOffset.keySet().retainAll(present);
    }

    private Vec3 predictOffset(ClientLevel world, Player self, Player player, Vec3 perTick) {
        boolean nearby = self.distanceToSqr(player) <= COLLISION_RANGE * COLLISION_RANGE;
        boolean falling = nearby && !player.onGround() && !player.isFallFlying() && !player.isInWater()
            && !player.isInLava() && !player.onClimbable() && !player.isNoGravity();
        if (!falling) return perTick.scale(LOOKAHEAD_TICKS);

        AABB box = player.getBoundingBox();
        double vx = perTick.x(), vy = perTick.y(), vz = perTick.z();
        double dx = 0, dy = 0, dz = 0;

        for (int i = 0; i < LOOKAHEAD_TICKS; i++) {
            // gravity on last tick's vertical movement gives this tick's
            vy = (vy - GRAVITY) * VERTICAL_DRAG;

            // horizontal, one axis at a time so you slide along walls
            if (vx != 0) {
                if (world.noCollision(player, box.move(dx + vx, dy, dz))) dx += vx;
                else vx = 0;
            }
            if (vz != 0) {
                if (world.noCollision(player, box.move(dx, dy, dz + vz))) dz += vz;
                else vz = 0;
            }

            // vertical: floor or ceiling stops it
            if (world.noCollision(player, box.move(dx, dy + vy, dz))) dy += vy;
            else vy = 0;
        }

        return new Vec3(dx, dy, dz);
    }

    @SuppressWarnings("unused")
    @EventHandler
    private void onRender2D(Render2DEvent event) {
        long now = System.nanoTime();
        double dt = lastFrameNanos == 0 ? 0 : (now - lastFrameNanos) / 1.0e9;
        lastFrameNanos = now;

        VolytraFly module = Modules.get().get(VolytraFly.class);
        if (module == null) return;

        crt.update(dt, live(module), module.crtOverlay.get());
        if (!crt.visible()) return;

        Player self = mc.player;
        ClientLevel world = mc.level;
        if (self == null || world == null) return;

        if (tracked.isEmpty()) return;

        // same neon colour as speedometer and switches
        Color setting = module.speedometerColor.get();
        scratch.set(setting.r, setting.g, setting.b, setting.a);
        double thickness = THICKNESS;

        double nowSeconds = now / 1_000_000_000.0;
        double rotation = (nowSeconds * ROTATION_SPEED) % 360.0;
        // oscillates -12.5% to +12.5% of base size (25% swing)
        double pulse = 1 + 0.125 * Math.sin((2 * Math.PI * nowSeconds) / PULSE_PERIOD);

        // camera's true horizontal right vector
        Entity cameraEntity = mc.getCameraEntity() != null ? mc.getCameraEntity() : self;
        double yawRad = Math.toRadians(cameraEntity.getViewYRot(event.tickDelta));
        double rightX = -Math.cos(yawRad);
        double rightZ = -Math.sin(yawRad);

        // screen box (NametagUtils.to2D pixels) anything drawn has to touch
        double minX = -SCREEN_MARGIN, minY = -SCREEN_MARGIN;
        double maxX = mc.getWindow().getWidth() + SCREEN_MARGIN, maxY = mc.getWindow().getHeight() + SCREEN_MARGIN;

        CrtEffect.Sink sink = Renderer2D.COLOR::triangle;
        Renderer2D.COLOR.begin();

        for (Player player : tracked) {
            if (player.isRemoved()) continue;

            double x = player.xo + (player.getX() - player.xo) * event.tickDelta;
            double y = player.yo + (player.getY() - player.yo) * event.tickDelta;
            double z = player.zo + (player.getZ() - player.zo) * event.tickDelta;
            y += player.getBbHeight() / 2.0;

            Vec3 offset = predictedOffset.getOrDefault(player.getUUID(), Vec3.ZERO);
            double futureX = x + offset.x();
            double futureY = y + offset.y();
            double futureZ = z + offset.z();

            ringCentre.set(futureX, futureY, futureZ);
            if (!NametagUtils.to2D(ringCentre, 1, false, false)) continue;

            // project a second point half a body width to the camera's side of the predicted spot
            double halfWidth = player.getBbWidth() / 2.0;
            edge.set(futureX + rightX * halfWidth, futureY, futureZ + rightZ * halfWidth);
            if (!NametagUtils.to2D(edge, 1, false, false)) continue;

            double centreX = ringCentre.x, centreY = ringCentre.y;
            double bodyPixelRadius = Math.hypot(edge.x - centreX, edge.y - centreY);
            double radius = bodyPixelRadius * SIZE_MULTIPLIER * pulse;

            double half = radius * (1 + STUB_FRACTION) + thickness;

            boolean ringOnScreen = centreX + half >= minX && centreX - half <= maxX
                && centreY + half >= minY && centreY - half <= maxY;

            // dashed line from the player's screen pos to the ring edge
            boolean drawLine = false;
            double lineX1 = 0, lineY1 = 0, lineX2 = 0, lineY2 = 0;
            playerScreen.set(x, y, z);
            if (NametagUtils.to2D(playerScreen, 1, false, false)) {
                double dx = playerScreen.x - centreX;
                double dy = playerScreen.y - centreY;
                double distance = Math.hypot(dx, dy);
                if (distance - radius > MIN_LINE_PIXELS) {
                    double ux = dx / distance, uy = dy / distance;
                    lineX1 = playerScreen.x;
                    lineY1 = playerScreen.y;
                    lineX2 = centreX + ux * radius;
                    lineY2 = centreY + uy * radius;
                    drawLine = clipToBox(lineX1, lineY1, lineX2, lineY2, minX, minY, maxX, maxY);
                }
            }

            // nothing of this player on screen, skip early
            if (!ringOnScreen && !drawLine) continue;

            crt.begin(sink, centreX - half, centreY - half, half * 2, half * 2);
            if (drawLine) drawDashedLine(lineX1, lineY1, lineX2, lineY2, thickness);
            if (ringOnScreen) drawRing(centreX, centreY, radius, rotation, thickness);
            crt.end(scratch.r, scratch.g, scratch.b);
        }

        Renderer2D.COLOR.render();
    }

    private boolean clipToBox(double x1, double y1, double x2, double y2, double minX, double minY, double maxX, double maxY) {
        double dx = x2 - x1, dy = y2 - y1;
        double t0 = 0, t1 = 1;
        double[] p = clipP, q = clipQ;
        p[0] = -dx; p[1] = dx; p[2] = -dy; p[3] = dy;
        q[0] = x1 - minX; q[1] = maxX - x1; q[2] = y1 - minY; q[3] = maxY - y1;
        for (int i = 0; i < 4; i++) {
            if (p[i] == 0) {
                if (q[i] < 0) return false;
            } else {
                double r = q[i] / p[i];
                if (p[i] < 0) {
                    if (r > t1) return false;
                    if (r > t0) t0 = r;
                } else {
                    if (r < t0) return false;
                    if (r < t1) t1 = r;
                }
            }
        }
        clip[0] = t0;
        clip[1] = t1;
        return t1 > t0;
    }

    private void drawRing(double cx, double cy, double radius, double rotationDegrees, double thickness) {
        double rot = Math.toRadians(rotationDegrees);

        // small far rings don't need a smooth circle
        int segments = (int) Math.max(MIN_CIRCLE_SEGMENTS, Math.min(CIRCLE_SEGMENTS, radius / 2));

        double prevX = 0, prevY = 0;
        for (int i = 0; i <= segments; i++) {
            double angle = rot + (2 * Math.PI * i) / segments;
            double px = cx + Math.cos(angle) * radius;
            double py = cy + Math.sin(angle) * radius;

            if (i > 0) thickLine(prevX, prevY, px, py, thickness);
            prevX = px;
            prevY = py;
        }

        double stubLength = radius * STUB_FRACTION;
        for (int i = 0; i < 4; i++) {
            double angle = rot + (Math.PI / 2) * i;
            double dx = Math.cos(angle), dy = Math.sin(angle);

            thickLine(
                cx + dx * radius, cy + dy * radius,
                cx + dx * (radius + stubLength), cy + dy * (radius + stubLength),
                thickness
            );
        }
    }

    // dashed line (x1, y1) to (x2, y2)
    private void drawDashedLine(double x1, double y1, double x2, double y2, double thickness) {
        double dx = x2 - x1, dy = y2 - y1;
        double length = Math.hypot(dx, dy);
        if (length < 1.0e-6) return;

        double from = clip[0] * length, to = clip[1] * length;
        double dash = Math.max(DASH_LENGTH, (to - from) / (MAX_DASHES * 2.0));
        double period = dash * 2;

        double ux = dx / length, uy = dy / length;
        for (double start = Math.floor(from / period) * period; start < to; start += period) {
            double a = Math.max(start, from);
            double b = Math.min(start + dash, to);
            if (b <= a) continue;
            thickLine(x1 + ux * a, y1 + uy * a, x1 + ux * b, y1 + uy * b, thickness);
        }
    }

    // line as a thickness-wide rect (2 triangles) instead of a 1px GL line
    private void thickLine(double x1, double y1, double x2, double y2, double thickness) {
        double dx = x2 - x1, dy = y2 - y1;
        double length = Math.hypot(dx, dy);
        if (length < 1.0e-6) return;

        double half = thickness / 2.0;
        double perpX = -dy / length * half;
        double perpY = dx / length * half;

        crt.triangle(x1 + perpX, y1 + perpY, x2 + perpX, y2 + perpY, x2 - perpX, y2 - perpY, scratch);
        crt.triangle(x1 + perpX, y1 + perpY, x2 - perpX, y2 - perpY, x1 - perpX, y1 - perpY, scratch);
    }
}
