/*
 * This file is part of the Meteor Client distribution (https://github.com/MeteorDevelopment/meteor-client).
 * Copyright (c) Meteor Development.
 */

package com.volytrafly.modules.movement.volytrafly;

import static meteordevelopment.meteorclient.MeteorClient.mc;
import com.volytrafly.building.SchematicTargets;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

// hitbox clearance guard + route helpers shared by autonav flight
final class FlightHighway {
    private final VolytraFly fly;

    FlightHighway(VolytraFly fly) {
        this.fly = fly;
    }

    // closest the flight lets the hitbox get to any block
    static final double HWY_BLOCK_CLEARANCE = 0.1;

    // hitbox as the server sees it
    static final double HWY_TRUE_MARGIN = -0.001;
    boolean lastForwardPressed;
    // schematic whose blocks we must stay out of (see highestBlockingY), or null
    volatile Level schematicAvoid;
    double schematicStopY;
    // blocks of air under the picked hover spot (0 = on ground)
    int schematicStopGap;

    // take-off after an accidental landing while autohighway was flying
    boolean highwayRelaunchArmed;
    // where this tick's movement should aim
    Vec3 highwaySteerTarget;
    static final double HIGHWAY_STUCK_MOVE_EPSILON = 0.05;
    static final double HWY_NODE_HEIGHT = 0.2;
    // whatever clearance is set to, hitbox never gets closer than this
    private static final double HWY_HARD_MARGIN = 0.02;
    // height error up to this is closed in one vertical step
    private static final double HWY_HEIGHT_BAND = 0.3;
    static final int HWY_MAX_LOOKAHEAD_NODES = 48;
    private static final double LAVA_MARGIN = 1.5;
    private static final double MAP_WATER_MARGIN = 0.75;
    // closest the guard lets the hitbox get to an avoided fluid
    private static final double FLUID_HARD_MARGIN = 0.15;
    // set by the guard each tick
    private boolean mapInLava, inWater;
    // line between two points
    private static final int LINE_MIN_GROUND_GAP = 1;
    static final int AUTONAV_GROUND_CLEARANCE = 1;
    // line starting on the ground can skim it this far horizontally while climbing away
    static final double LOW_START_EXIT_DIST = 2.0;

    // hitbox grown by margin fits here without touching a block
    boolean highwayPointFree(ClientLevel world, Player player, Vec3 p, double margin) {
        return highestBlockingY(world, highwayHitboxBox(player, p.x(), p.y(), p.z(), margin), null) == Integer.MIN_VALUE;
    }

    boolean highwayLineBlocked(ClientLevel world, Player player, Vec3 from, Vec3 to) {
        Vec3 delta = to.subtract(from);
        int steps = Math.max(1, (int) Math.ceil(delta.length() / 0.5));
        for (int k = 1; k <= steps; k++) {
            double t = (double) k / steps;
            if (!highwayPointFree(world, player, from.add(delta.scale(t)), HWY_TRUE_MARGIN)) return true;
        }
        return false;
    }

    // is flying to the waypoint clear the way it'll really be flown, also staying off avoided fluids and the ground
    boolean highwayRouteClear(ClientLevel world, Player player, Vec3 from, Vec3 to, AABB startBox) {
        if (Math.abs(to.y() - from.y()) > HWY_HEIGHT_BAND) return highwaySweepClear(world, player, from, to, startBox);

        Vec3 above = new Vec3(from.x(), to.y(), from.z());
        return highwaySweepClear(world, player, from, above, startBox)
            && highwaySweepClear(world, player, above, to, startBox);
    }

    private boolean highwaySweepClear(ClientLevel world, Player player, Vec3 from, Vec3 to, AABB startBox) {
        AABB trueStart = highwayHitboxBox(player, from.x(), from.y(), from.z(), HWY_TRUE_MARGIN);
        // autonav lines keep off the ground too: full gap wanted along the whole line. lines
        // starting on the ground used to skip the guard entirely, which let routes hug the ground from the start
        boolean lowStart = groundGap(world, player, from, LINE_MIN_GROUND_GAP) < LINE_MIN_GROUND_GAP;
        Vec3 delta = to.subtract(from);
        int steps = Math.max(1, (int) Math.ceil(delta.length() / 0.5));
        for (int i = 1; i <= steps; i++) {
            double t = (double) i / steps;
            Vec3 point = new Vec3(from.x() + delta.x() * t, from.y() + delta.y() * t, from.z() + delta.z() * t);
            AABB box = highwayHitboxBox(player, point.x(), point.y(), point.z(), HWY_BLOCK_CLEARANCE);
            if (highestBlockingY(world, box, startBox) != Integer.MIN_VALUE) return false;
            if (highestBlockingY(world, highwayHitboxBox(player, point.x(), point.y(), point.z(), HWY_TRUE_MARGIN), trueStart) != Integer.MIN_VALUE) return false;
            if (fluidNear(world, player, point, from)) return false;
            if (groundTooLow(world, player, point, LINE_MIN_GROUND_GAP)) {
                // leaving the ground is ok for the first stretch only, then it has to be airborne
                boolean leavingGround = lowStart && Math.hypot(point.x() - from.x(), point.z() - from.z()) <= LOW_START_EXIT_DIST;
                if (!leavingGround) return false;
            }
        }
        return true;
    }

    // p is lower over ground than needed, where it could be higher
    boolean groundTooLow(ClientLevel world, Player player, Vec3 p, int needed) {
        if (needed <= 0 || groundGap(world, player, p, needed) >= needed) return false;
        return !climbBlockedNear(world, player, p);
    }

    // no room to rise from p, or p is at the mouth of a roofed passage
    // the air under the player is only wanted where they could have it: 1-high passages
    // get flown low, same for the last bit going in and out
    boolean climbBlockedNear(ClientLevel world, Player player, Vec3 p) {
        if (!highwayPointFree(world, player, p.add(0, 1, 0), HWY_TRUE_MARGIN)) return true;
        for (double dist : PASSAGE_MOUTH_REACH) {
            for (double[] dir : PASSAGE_MOUTH_DIRS) {
                Vec3 q = p.add(dir[0] * dist, 0, dir[1] * dist);
                // open at player height, roofed just above
                if (highwayPointFree(world, player, q, HWY_BLOCK_CLEARANCE)
                    && !highwayPointFree(world, player, q.add(0, 1, 0), HWY_TRUE_MARGIN)) return true;
            }
        }
        return false;
    }
    // how far horizontally a ceiling still counts as in/at the mouth of a passage
    private static final double[] PASSAGE_MOUTH_REACH = {1.5, 3.0};
    private static final double[][] PASSAGE_MOUTH_DIRS = {
        {1, 0}, {-1, 0}, {0, 1}, {0, -1},
        {0.7071, 0.7071}, {0.7071, -0.7071}, {-0.7071, 0.7071}, {-0.7071, -0.7071}
    };

    // whole blocks the hitbox at p could drop before hitting something
    int groundGap(ClientLevel world, Player player, Vec3 p, int max) {
        if (max <= 0) return 0;
        AABB base = highwayHitboxBox(player, p.x(), p.y(), p.z(), HWY_TRUE_MARGIN);
        for (int d = max; d > 0; d--) {
            if (highestBlockingY(world, base.expandTowards(0, -d, 0), null) == Integer.MIN_VALUE) return d;
        }
        return 0;
    }

    // drop distance (~0.1 precision) capped at max, 0 if already touching
    double groundDistance(ClientLevel world, Player player, Vec3 p, double max) {
        if (max <= 0) return 0;
        AABB base = highwayHitboxBox(player, p.x(), p.y(), p.z(), HWY_TRUE_MARGIN);
        if (highestBlockingY(world, base.expandTowards(0, -max, 0), null) == Integer.MIN_VALUE) return max;
        if (highestBlockingY(world, base, null) != Integer.MIN_VALUE) return 0;
        double free = 0, blocked = max;
        for (int i = 0; i < 6; i++) {
            double mid = (free + blocked) / 2;
            if (highestBlockingY(world, base.expandTowards(0, -mid, 0), null) == Integer.MIN_VALUE) free = mid;
            else blocked = mid;
        }
        return free;
    }

    // whole blocks it could rise
    int airAbove(ClientLevel world, Player player, Vec3 p, int max) {
        AABB base = highwayHitboxBox(player, p.x(), p.y(), p.z(), HWY_TRUE_MARGIN);
        for (int d = max; d > 0; d--) {
            if (highestBlockingY(world, base.expandTowards(0, d, 0), null) == Integer.MIN_VALUE) return d;
        }
        return 0;
    }

    // hitbox at p is within margin of an avoided fluid
    boolean fluidNear(ClientLevel world, Player player, Vec3 p, Vec3 start) {
        boolean lava = fly.avoidLava.get(), water = fly.avoidWater.get();
        if (!lava && !water) return false;

        if (lava && touchesFluid(world, highwayHitboxBox(player, p.x(), p.y(), p.z(), LAVA_MARGIN),
            start == null ? null : highwayHitboxBox(player, start.x(), start.y(), start.z(), LAVA_MARGIN), true)) return true;
        return water && touchesFluid(world, highwayHitboxBox(player, p.x(), p.y(), p.z(), MAP_WATER_MARGIN),
            start == null ? null : highwayHitboxBox(player, start.x(), start.y(), start.z(), MAP_WATER_MARGIN), false);
    }

    boolean touchesAvoidedFluid(ClientLevel world, Player player, double x, double y, double z, boolean lava) {
        if (!(lava ? fly.avoidLava.get() : fly.avoidWater.get())) return false;
        return touchesFluid(world, highwayHitboxBox(player, x, y, z, FLUID_HARD_MARGIN), null, lava);
    }

    // hitbox at this point grown by margin stays clear of lava (ignores the avoid-lava setting)
    boolean clearOfLava(ClientLevel world, Player player, double x, double y, double z, double margin) {
        return !touchesFluid(world, highwayHitboxBox(player, x, y, z, margin), null, true);
    }

    // direction away from lava around pos, horizontal unit vector weighted to the nearest lava,
    // null if none in reach or it's all around
    Vec3 lavaAwayVector(ClientLevel world, Vec3 pos) {
        final int reach = 3;
        BlockPos.MutableBlockPos block = new BlockPos.MutableBlockPos();
        int cx = (int) Math.floor(pos.x()), cy = (int) Math.floor(pos.y() + 0.5), cz = (int) Math.floor(pos.z());
        double ax = 0, az = 0;
        boolean found = false;
        for (int bx = cx - reach; bx <= cx + reach; bx++) {
            for (int by = cy - 2; by <= cy + 2; by++) {
                for (int bz = cz - reach; bz <= cz + reach; bz++) {
                    block.set(bx, by, bz);
                    var fluid = world.getFluidState(block);
                    if (fluid.isEmpty() || !fluid.is(FluidTags.LAVA)) continue;
                    found = true;
                    double dx = pos.x() - (bx + 0.5), dz = pos.z() - (bz + 0.5);
                    double d2 = dx * dx + dz * dz;
                    // block under the player pushes nowhere sideways, only the ones around
                    if (d2 < 1.0E-4) continue;
                    double weight = 1.0 / (d2 + 0.5);
                    double len = Math.sqrt(d2);
                    ax += dx / len * weight;
                    az += dz / len * weight;
                }
            }
        }
        if (!found) return null;
        double length = Math.hypot(ax, az);
        if (length < 1.0E-3) return new Vec3(0, 0, 0);
        return new Vec3(ax / length, 0, az / length);
    }

    private boolean touchesFluid(ClientLevel world, AABB box, AABB ignoreBox, boolean lava) {
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        int maxX = (int) Math.floor(box.maxX), maxY = (int) Math.floor(box.maxY), maxZ = (int) Math.floor(box.maxZ);
        for (int bx = (int) Math.floor(box.minX); bx <= maxX; bx++) {
            for (int by = (int) Math.floor(box.minY); by <= maxY; by++) {
                for (int bz = (int) Math.floor(box.minZ); bz <= maxZ; bz++) {
                    pos.set(bx, by, bz);
                    var fluid = world.getFluidState(pos);
                    if (fluid.isEmpty() || !fluid.is(lava ? FluidTags.LAVA : FluidTags.WATER)) continue;
                    if (ignoreBox != null && ignoreBox.intersects(bx, by, bz, bx + 1, by + 1, bz + 1)) continue;
                    return true;
                }
            }
        }
        return false;
    }

    // not steerTowardsDirection() on purpose
    void holdHighwayDrivingKeys() {
        if (!fly.flightAvoidance.isKeyPhysicallyPressed(mc.options.keyUp)) mc.options.keyUp.setDown(true);
        if (!fly.flightAvoidance.isKeyPhysicallyPressed(mc.options.keyDown)) mc.options.keyDown.setDown(false);
        if (!fly.flightAvoidance.isKeyPhysicallyPressed(mc.options.keyLeft)) mc.options.keyLeft.setDown(false);
        if (!fly.flightAvoidance.isKeyPhysicallyPressed(mc.options.keyRight)) mc.options.keyRight.setDown(false);
        lastForwardPressed = mc.options.keyUp.isDown();
    }

    // how far down counts as near the ground while holding at a schematic spot
    private static final double SCHEM_NEAR_GROUND_DIST = 0.35;

    private boolean nearGroundBelow(Player player) {
        ClientLevel world = mc.level;
        if (world == null) return false;
        AABB base = highwayHitboxBox(player, player.getX(), player.getY(), player.getZ(), HWY_TRUE_MARGIN);
        return highestBlockingY(world, base.expandTowards(0, -SCHEM_NEAR_GROUND_DIST, 0), null) != Integer.MIN_VALUE;
    }

    void applyHighwayVerticalHold(Player player, double targetY) {
        // above the limit is unreachable (handleMaxHeight stops the climb)
        if (fly.limitMaxHeight.get()) targetY = Math.min(targetY, fly.maxHeight.get());
        fly.flightPhysics.highwayTargetY = targetY;

        double verticalError = targetY - player.getY();
        mc.options.keyJump.setDown(verticalError > HWY_HEIGHT_BAND);
        // flying to / holding at a schematic spot
        boolean dive = verticalError < -HWY_HEIGHT_BAND
            && !(fly.flightAssistant.schematicNav && schematicStopGap >= 1 && player.getY() > schematicStopY - 0.5 && nearGroundBelow(player));
        mc.options.keyShift.setDown(dive);
        if (Math.abs(verticalError) <= HWY_HEIGHT_BAND) {
            // close enough, no climb or dive
            fly.flightPhysics.velY = verticalError;
        }
    }

    // repoint horizontal speed at highwaySteerTarget
    void applyHighwaySteering() {
        if (highwaySteerTarget == null || mc.player == null) return;

        double speed = Math.hypot(fly.flightPhysics.velX, fly.flightPhysics.velZ);
        if (speed < 1.0E-6) return;

        Vec3 pos = mc.player.position();
        double dx = highwaySteerTarget.x() - pos.x();
        double dz = highwaySteerTarget.z() - pos.z();
        double horizontalDistance = Math.hypot(dx, dz);
        if (horizontalDistance < 1.0E-3) {
            // target straight above/below, vertical only
            fly.flightPhysics.velX = 0;
            fly.flightPhysics.velZ = 0;
            return;
        }

        double step = Math.min(speed, horizontalDistance);
        fly.flightPhysics.velX = dx / horizontalDistance * step;
        fly.flightPhysics.velZ = dz / horizontalDistance * step;
    }

    void applyHighwaySlopeCoupling() {
        if (highwaySteerTarget == null || mc.player == null) return;

        Vec3 pos = mc.player.position();
        double dy = (Double.isNaN(fly.flightPhysics.highwayTargetY) ? highwaySteerTarget.y() : fly.flightPhysics.highwayTargetY) - pos.y();
        if (Math.abs(dy) <= HWY_HEIGHT_BAND || Math.abs(fly.flightPhysics.velY) < 1.0E-6) return;

        double horizontalSpeed = Math.hypot(fly.flightPhysics.velX, fly.flightPhysics.velZ);
        if (horizontalSpeed < 1.0E-6) return;

        double horizontalDistance = Math.hypot(highwaySteerTarget.x() - pos.x(), highwaySteerTarget.z() - pos.z());
        double share = Math.min(1.0, Math.abs(fly.flightPhysics.velY) / Math.abs(dy));
        double allowed = horizontalDistance * share;
        if (allowed < horizontalSpeed) {
            double scale = allowed / horizontalSpeed;
            fly.flightPhysics.velX *= scale;
            fly.flightPhysics.velZ *= scale;
        }
    }

    // Y of the highest block whose collision shape overlaps box
    int highestBlockingY(ClientLevel world, AABB box, AABB ignoreBox) {
        int top = Integer.MIN_VALUE;
        Level schematic = schematicAvoid;
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        int maxX = (int) Math.floor(box.maxX), maxY = (int) Math.floor(box.maxY), maxZ = (int) Math.floor(box.maxZ);
        for (int bx = (int) Math.floor(box.minX); bx <= maxX; bx++) {
            for (int by = (int) Math.floor(box.minY) - 1; by <= maxY; by++) {
                for (int bz = (int) Math.floor(box.minZ); bz <= maxZ; bz++) {
                    pos.set(bx, by, bz);
                    var shape = world.getBlockState(pos).getCollisionShape(world, pos);
                    if (!shape.isEmpty()) {
                        AABB blockBox = shape.bounds().move(pos);
                        if (box.intersects(blockBox) && (ignoreBox == null || !ignoreBox.intersects(blockBox))) top = Math.max(top, by);
                    }
                    if (schematic != null && SchematicTargets.occupies(schematic, pos)) {
                        AABB cube = new AABB(bx, by, bz, bx + 1, by + 1, bz + 1);
                        if (box.intersects(cube) && (ignoreBox == null || !ignoreBox.intersects(cube))) top = Math.max(top, by);
                    }
                }
            }
        }
        return top;
    }

    void limitHighwayVerticalStep() {
        if (Double.isNaN(fly.flightPhysics.highwayTargetY) || !(fly.flightAssistant.autonavActive || fly.flightPhysics.surveyDriving || fly.flightPhysics.schematicDriving) || mc.player == null) return;

        double error = fly.flightPhysics.highwayTargetY - mc.player.getY();
        if (fly.flightPhysics.velY > 0) fly.flightPhysics.velY = Math.min(fly.flightPhysics.velY, Math.max(0, error));
        else if (fly.flightPhysics.velY < 0) fly.flightPhysics.velY = Math.max(fly.flightPhysics.velY, Math.min(0, error));
    }

    // last line of defence for highway-block-clearance
    void applyHighwayClearanceGuard(Player player) {
        if (!fly.flightAssistant.autonavActive && !fly.flightPhysics.surveyDriving && !fly.flightPhysics.schematicDriving) return;
        ClientLevel world = mc.level;
        if (world == null) return;
        if (Math.abs(fly.flightPhysics.velX) + Math.abs(fly.flightPhysics.velY) + Math.abs(fly.flightPhysics.velZ) < 1.0E-6) return;

        double x = player.getX(), y = player.getY(), z = player.getZ();
        AABB start = highwayHitboxBox(player, x, y, z, HWY_BLOCK_CLEARANCE);
        AABB hardStart = highwayHitboxBox(player, x, y, z, HWY_HARD_MARGIN);
        mapInLava = fly.flightAssistant.autonavActive && touchesAvoidedFluid(world, player, x, y, z, true);
        inWater = fly.flightAssistant.autonavActive && touchesAvoidedFluid(world, player, x, y, z, false);
        double horizontalBefore = Math.hypot(fly.flightPhysics.velX, fly.flightPhysics.velZ);

        double allowedY = clampHighwayAxis(world, player, x, y, z, 1, fly.flightPhysics.velY, start, hardStart);
        y += allowedY;
        // Y first, then the longer horizontal axis, then the other
        double allowedX, allowedZ;
        if (Math.abs(fly.flightPhysics.velX) < Math.abs(fly.flightPhysics.velZ)) {
            allowedZ = clampHighwayAxis(world, player, x, y, z, 2, fly.flightPhysics.velZ, start, hardStart);
            z += allowedZ;
            allowedX = clampHighwayAxis(world, player, x, y, z, 0, fly.flightPhysics.velX, start, hardStart);
        } else {
            allowedX = clampHighwayAxis(world, player, x, y, z, 0, fly.flightPhysics.velX, start, hardStart);
            x += allowedX;
            allowedZ = clampHighwayAxis(world, player, x, y, z, 2, fly.flightPhysics.velZ, start, hardStart);
        }

        fly.flightPhysics.velX = allowedX;
        fly.flightPhysics.velY = allowedY;
        fly.flightPhysics.velZ = allowedZ;

        double horizontalAfter = Math.hypot(fly.flightPhysics.velX, fly.flightPhysics.velZ);
        if (horizontalAfter < horizontalBefore - 1.0E-3) {
            double kept = Math.max(fly.flightPhysics.minHorizontalSpeed(), horizontalAfter);
            if (kept < fly.flightPhysics.acceleration) fly.flightPhysics.acceleration = kept;
            fly.flightPhysics.atMaxSpeed = fly.flightPhysics.acceleration >= fly.horizontalSpeed.get();
            fly.flightPhysics.accelerationDelayTicks = 0;
        }
    }

    // how far along one axis we can move before the grown hitbox hits a new block
    private double clampHighwayAxis(ClientLevel world, Player player, double x, double y, double z, int axis, double delta, AABB start, AABB hardStart) {
        if (Math.abs(delta) < 1.0E-9) return delta;

        int steps = Math.max(1, (int) Math.ceil(Math.abs(delta) / 0.25));
        for (int i = 1; i <= steps; i++) {
            if (!highwayAxisMoveSafe(world, player, x, y, z, axis, delta * i / steps, start, hardStart)) {
                double lo = (double) (i - 1) / steps, hi = (double) i / steps;
                for (int k = 0; k < 6; k++) {
                    double mid = (lo + hi) / 2;
                    if (highwayAxisMoveSafe(world, player, x, y, z, axis, delta * mid, start, hardStart)) lo = mid;
                    else hi = mid;
                }
                return delta * lo;
            }
        }
        return delta;
    }

    private boolean highwayAxisMoveSafe(ClientLevel world, Player player, double x, double y, double z, int axis, double move, AABB start, AABB hardStart) {
        double nx = x + (axis == 0 ? move : 0), ny = y + (axis == 1 ? move : 0), nz = z + (axis == 2 ? move : 0);
        if (highestBlockingY(world, highwayHitboxBox(player, nx, ny, nz, HWY_BLOCK_CLEARANCE), start) != Integer.MIN_VALUE) return false;

        // never into avoided lava/water either
        if (fly.flightAssistant.autonavActive && (fly.avoidLava.get() || fly.avoidWater.get())) {
            AABB fluidBox = highwayHitboxBox(player, nx, ny, nz, FLUID_HARD_MARGIN);
            if (fly.avoidLava.get() && !mapInLava && touchesFluid(world, fluidBox, start, true)) return false;
            if (fly.avoidWater.get() && !inWater && touchesFluid(world, fluidBox, start, false)) return false;
        }

        // blocks we're already inside the clearance of are skipped above
        if (highestBlockingY(world, highwayHitboxBox(player, nx, ny, nz, HWY_HARD_MARGIN), hardStart) != Integer.MIN_VALUE) return false;

        // ...but never into or through one
        AABB trueStart = highwayHitboxBox(player, x, y, z, HWY_TRUE_MARGIN);
        return highestBlockingY(world, highwayHitboxBox(player, nx, ny, nz, HWY_TRUE_MARGIN), trueStart) == Integer.MIN_VALUE;
    }

    AABB highwayHitboxBox(Player player, double x, double y, double z, double margin) {
        AABB base = player.getBoundingBox();
        double halfWidth = (base.maxX - base.minX) / 2;
        double halfDepth = (base.maxZ - base.minZ) / 2;
        double height = base.maxY - base.minY;
        return new AABB(x - halfWidth, y, z - halfDepth, x + halfWidth, y + height, z + halfDepth).inflate(margin);
    }

    // release keys autohighway drives (WASD + jump/sneak)
    void releaseHighwayKeys() {
        fly.flightAvoidance.releaseHorizontalKeys();
        releaseVerticalKeys();
    }

    // let go of jump/sneak from the vertical hold, unless the user is holding them
    void releaseVerticalKeys() {
        if (!fly.flightAvoidance.isKeyPhysicallyPressed(mc.options.keyJump)) mc.options.keyJump.setDown(false);
        if (!fly.flightAvoidance.isKeyPhysicallyPressed(mc.options.keyShift)) mc.options.keyShift.setDown(false);
    }
}
