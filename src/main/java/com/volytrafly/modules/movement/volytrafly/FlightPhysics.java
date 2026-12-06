/*
 * This file is part of the Meteor Client distribution (https://github.com/MeteorDevelopment/meteor-client).
 * Copyright (c) Meteor Development.
 */

package com.volytrafly.modules.movement.volytrafly;

import static meteordevelopment.meteorclient.MeteorClient.mc;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

// elytra physics: speed ramps, rubberband handling, anti-slam landing
final class FlightPhysics {
    private final VolytraFly fly;

    FlightPhysics(VolytraFly fly) {
        this.fly = fly;
    }

    // ticks to hold speed before accelerating again
    static final int ACCELERATION_DELAY_TICKS = 1;
    double velX, velY, velZ;
    Vec3 forward, right;
    double acceleration;
    boolean atMaxSpeed;
    // last glide tick's position and movement
    Vec3 lastGlidePos;
    double lastGlideIntendedSpeed;
    int accelerationDelayTicks;
    int bypassAccelerationDelayTicks;
    double verticalAcceleration;
    boolean atMaxVerticalSpeed;
    int verticalAccelerationDelayTicks;
    boolean surveyDriving;
    boolean schematicDriving;
    // ramp counts as topped out at this fraction of max horizontal speed
    private static final double OVERDRIVE_MULTIPLIER = 50.0;
    static final double OVERDRIVE_OFF_FRACTION = 0.995;
    private static final double OVERDRIVE_REARM_SPEED = 2.999;
    boolean overdriveSpent; // set once the speed ramp has nothing left to give


    boolean overdriveExtraTick;
    // set when a movement packet was dropped during an extra tick because the player state was invalid
    boolean overdriveInsane;
    // singleplayer: the integrated server kicks the player for extra move packets
    boolean overdriveDropPackets;

    // after auto launch
    private static final double LAUNCH_MIN_SPEED = 1.0;
    private static final int LAUNCH_SLOW_FLIGHT_TICKS = 20;
    boolean launchSlowActive;
    int launchSlowFlightTicks;
    // rubberband loop breaker
    int unstickTicksLeft;
    private static final double UNSTICK_MIN_SPEED = 1.0;

    // leftover fraction of an extra tick so multipliers like 2.5 average out
    double overdriveCarry;
    // bypass mode has no atMaxSpeed latch, track whether the ramp is still climbing
    boolean bypassRamping;
    int rubberbandCapTicksLeft;
    double rubberbandCapSpeed;

    boolean buildingModeEngaged;
    private double buildingModeEntryHorizontalSpeed;
    private double buildingModeEntryVerticalSpeed;
    private int buildingModeTicksElapsed;
    private static final int BUILDING_MODE_SLOWDOWN_TICKS = 5;

    boolean avoidanceSteering;
    double highwayTargetY = Double.NaN;

    // min horizontal speed right now: the setting, or 1 while breaking a rubberband loop
    double minHorizontalSpeed() {
        double speed = fly.startSpeed.get();
        if (fly.flightDurability.endlessActive()) speed = Math.min(speed, FlightDurability.ENDLESS_MAX_SPEED);
        // launching: 1, or max speed if lower (never above the setting)
        if (launchSlowActive) speed = Math.min(speed, Math.min(LAUNCH_MIN_SPEED, fly.horizontalSpeed.get()));
        if (unstickTicksLeft > 0) speed = Math.min(UNSTICK_MIN_SPEED, speed);
        return speed;
    }

    void beginLaunchSlow() {
        launchSlowActive = true;
        launchSlowFlightTicks = 0;
        resetHorizontalAcceleration();
    }

    void updateLaunchSlow(Player player) {
        if (!launchSlowActive) return;
        if (!player.isFallFlying()) {
            launchSlowFlightTicks = 0;
            return;
        }
        if (++launchSlowFlightTicks < LAUNCH_SLOW_FLIGHT_TICKS) return;

        launchSlowActive = false;
        launchSlowFlightTicks = 0;
        if (!atMaxSpeed && acceleration < fly.startSpeed.get()) {
            acceleration = Math.min(fly.startSpeed.get(), horizontalSpeedCap());
            if (acceleration >= fly.horizontalSpeed.get()) atMaxSpeed = true;
        }
    }

    // min vertical speed right now, same deal
    double minVerticalSpeed() {
        return unstickTicksLeft > 0 ? Math.min(UNSTICK_MIN_SPEED, fly.verticalStartSpeed.get()) : fly.verticalStartSpeed.get();
    }

    void runOverdrive() {
        LocalPlayer player = mc.player;

        updateOverdriveSpent(player);

        if (!fly.overdrive.get() || player == null || mc.level == null || mc.getConnection() == null
            || mc.isPaused() || fly.bypassMode.get() || fly.flightBase.navPathfinding() || fly.flightBase.autohighwayPathfinding() || avoidanceSteering
            || surveyDriving || schematicDriving
            || unstickTicksLeft > 0 || fly.flightDurability.swapActive() || isHorizontalRampStalled(player)) {
            overdriveCarry = 0;
            return;
        }

        overdriveCarry += OVERDRIVE_MULTIPLIER - 1.0;
        int extraTicks = (int) overdriveCarry;
        overdriveCarry -= extraTicks;

        double budget = horizontalSpeedCap();
        double movedThisGameTick = lastGlideIntendedSpeed;

        // singleplayer: integrated server kicks the player
        overdriveDropPackets = mc.hasSingleplayerServer();

        for (int i = 0; i < extraTicks; i++) {
            if (isHorizontalRampStalled(player)) {
                overdriveCarry = 0;
                // ramp maxed out part-way through the extra ticks, more of them won't help
                if (overdriveSpeed() >= fly.horizontalSpeed.get() * OVERDRIVE_OFF_FRACTION) overdriveSpent = true;
                break;
            }

            double currentSpeed = fly.flightBase.isBypassActive() ? lastGlideIntendedSpeed : acceleration;
            double nextTickSpeed = nextSpeedFor(currentSpeed, fly.accelerationStep.get(), fly.accelerationPlateau.get(), budget);
            if (movedThisGameTick + nextTickSpeed > budget) {
                overdriveCarry = 0;
                break;
            }

            double savedVelocityY = player.getDeltaMovement().y();
            // bad state from the last tick: don't tick on, the server kicks on NaN/huge movement values
            if (!FlightBase.isOverdrivePacketSane(player)) {
                overdriveCarry = 0;
                break;
            }
            overdriveInsane = false;
            overdriveExtraTick = true;
            try {
                player.tickCount++;
                // 26.1.2: tick() sends the position packet itself, onPacketSend drops it where needed
                player.tick();
            } finally {
                overdriveExtraTick = false;
            }
            if (overdriveInsane || !FlightBase.isOverdrivePacketSane(player)) {
                // invalid state, stop the timer this tick, no message
                overdriveCarry = 0;
                break;
            }
            Vec3 after = player.getDeltaMovement();
            player.setDeltaMovement(after.x(), savedVelocityY, after.z());
            movedThisGameTick += lastGlideIntendedSpeed;
        }
    }

    private double overdriveSpeed() {
        return fly.flightBase.isBypassActive() ? lastGlideIntendedSpeed : acceleration;
    }

    private void updateOverdriveSpent(Player player) {
        if (player == null || !player.isFallFlying()) {
            overdriveSpent = false;
            return;
        }

        double speed = overdriveSpeed();
        double top = fly.horizontalSpeed.get();

        if (speed <= OVERDRIVE_REARM_SPEED) overdriveSpent = false;
        else if (top > 0 && speed >= top * OVERDRIVE_OFF_FRACTION) overdriveSpent = true;
    }

    private boolean isHorizontalRampStalled(Player player) {
        if (!player.isAlive() || !player.isFallFlying()) return true;
        if (noMovementKeyPressed() && !fly.flightBase.inCobweb) return true;
        if (fly.flightAssistant.mappingWaitingForChunks || buildingModeEngaged || rubberbandCapTicksLeft > 0) return true;

        if (overdriveSpent) return true;

        if (fly.flightBase.isBypassActive()) return forwardKeyNotPressed() || !bypassRamping;

        if (atMaxSpeed) return true;
        if (accelerationDelayTicks < ACCELERATION_DELAY_TICKS) return true;
        return acceleration >= fly.horizontalSpeed.get() * OVERDRIVE_OFF_FRACTION;
    }

    void handleHorizontalSpeed() {
        boolean a = false;
        boolean b = false;

        if (mc.options.keyUp.isDown()) {
            velX += forward.x() * acceleration * 10;
            velZ += forward.z() * acceleration * 10;
            a = true;
        } else if (mc.options.keyDown.isDown()) {
            velX -= forward.x() * acceleration * 10;
            velZ -= forward.z() * acceleration * 10;
            a = true;
        }

        if (mc.options.keyRight.isDown()) {
            velX += right.x() * acceleration * 10;
            velZ += right.z() * acceleration * 10;
            b = true;
        } else if (mc.options.keyLeft.isDown()) {
            velX -= right.x() * acceleration * 10;
            velZ -= right.z() * acceleration * 10;
            b = true;
        }

        if (a && b) {
            double diagonal = 1 / Math.sqrt(2);
            velX *= diagonal;
            velZ *= diagonal;
        }
    }

    // mapping mode: hold horizontal at 0 until all chunks in mapping-render-radius are loaded
    void handleMappingMode() {
        if (fly.mappingMode.get()) {
            fly.flightAssistant.mappingWaitingForChunks = !areChunksLoadedInRadius(fly.mappingRenderRadius.get());

            if (fly.flightAssistant.mappingWaitingForChunks) {
                fly.flightAssistant.assistantFlag(FlightAssistant.AssistantSituation.CHUNKS);
                velX = 0;
                velZ = 0;

                resetHorizontalAcceleration();
                bypassAccelerationDelayTicks = 0;
            }
        } else {
            fly.flightAssistant.mappingWaitingForChunks = false;
        }
    }

    private boolean areChunksLoadedInRadius(int radius) {
        if (mc.player == null || mc.level == null) return false;

        int centerX = (int) Math.floor(mc.player.getX()) >> 4;
        int centerZ = (int) Math.floor(mc.player.getZ()) >> 4;
        int radiusSq = radius * radius;

        for (int dx = -radius; dx <= radius; dx++) {
            for (int dz = -radius; dz <= radius; dz++) {
                if (dx * dx + dz * dz > radiusSq) continue;
                if (!mc.level.getChunkSource().hasChunk(centerX + dx, centerZ + dz)) return false;
            }
        }

        return true;
    }

    void handleVerticalSpeed() {
        if (mc.options.keyJump.isDown()) velY += 0.5 * verticalAcceleration;
        else if (mc.options.keyShift.isDown()) velY -= 0.5 * verticalAcceleration;
    }

    void handleFallMultiplier() {
        if (velY < 0) velY *= fly.fallMultiplier.get();
        else if (velY > 0) velY = 0;
    }

    void handleAntiSlam() {
        if (!fly.antiSlam.get() || velY >= 0) return;
        // autonav dives end exactly on a mid-air point
        if (fly.flightAssistant.autonavActive && !Double.isNaN(highwayTargetY)) return;

        double currentSpeed = -velY;
        double minSpeed = fly.antiSlamMinSpeed.get();
        if (currentSpeed <= minSpeed) return;

        double startDist = fly.antiSlamDistance.get();
        double minDist = Math.min(fly.antiSlamMinDistance.get(), startDist);

        double distanceToGround = distanceToGroundBelow(startDist);
        if (distanceToGround >= startDist) return;

        double allowedSpeed;
        if (distanceToGround <= minDist) {
            allowedSpeed = minSpeed;
        } else {
            double t = (distanceToGround - minDist) / Math.max(startDist - minDist, 0.0001);
            allowedSpeed = minSpeed + t * (currentSpeed - minSpeed);
        }

        if (allowedSpeed < currentSpeed) {
            velY = -allowedSpeed;
            fly.flightAssistant.assistantFlag(FlightAssistant.AssistantSituation.LANDING);
        }
    }

    private double distanceToGroundBelow(double maxDistance) {
        Player player = mc.player;
        ClientLevel world = mc.level;
        if (player == null || world == null) return maxDistance;

        AABB box = player.getBoundingBox();
        double y = player.getY();

        double[] xs = {box.minX, (box.minX + box.maxX) / 2.0, box.maxX};
        double[] zs = {box.minZ, (box.minZ + box.maxZ) / 2.0, box.maxZ};

        double nearest = maxDistance;

        for (double x : xs) {
            for (double z : zs) {
                Vec3 start = new Vec3(x, y, z);
                Vec3 end = start.add(0, -maxDistance, 0);

                ClipContext raycastContext = new ClipContext(start, end, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player);
                BlockHitResult hitResult = world.clip(raycastContext);

                if (hitResult.getType() != HitResult.Type.BLOCK) continue;

                double distance = y - hitResult.getLocation().y();
                if (distance < nearest) nearest = distance;
            }
        }

        return nearest;
    }

    void handleBuildingMode() {
        if (!fly.buildingMode.get() || !isNearAnyBlock(fly.buildingModeDistance.get())) {
            buildingModeEngaged = false;
            return;
        }

        zeroAcceleration();

        double minSpeed = fly.buildingModeMinSpeed.get();
        double verticalTarget = minSpeed * 1.5;

        double horizontalSpeed = Math.hypot(velX, velZ);
        double verticalSpeed = Math.abs(velY);

        if (!buildingModeEngaged) {
            // just entered range, remember entry speed (never below target)
            buildingModeEntryHorizontalSpeed = Math.max(horizontalSpeed, minSpeed);
            buildingModeEntryVerticalSpeed = Math.max(verticalSpeed, verticalTarget);
            buildingModeTicksElapsed = 0;
            buildingModeEngaged = true;
        } else {
            buildingModeTicksElapsed++;
        }

        fly.flightAssistant.assistantFlag(FlightAssistant.AssistantSituation.BUILDING);

        double t = Math.min(1.0, buildingModeTicksElapsed / (double) BUILDING_MODE_SLOWDOWN_TICKS);
        double buildingModeHorizontalCap = buildingModeEntryHorizontalSpeed + (minSpeed - buildingModeEntryHorizontalSpeed) * t;
        double buildingModeVerticalCap = buildingModeEntryVerticalSpeed + (verticalTarget - buildingModeEntryVerticalSpeed) * t;

        if (horizontalSpeed > buildingModeHorizontalCap) {
            double scale = buildingModeHorizontalCap / horizontalSpeed;
            velX *= scale;
            velZ *= scale;
        }

        if (verticalSpeed > buildingModeVerticalCap) {
            velY = Math.signum(velY) * buildingModeVerticalCap;
        }
    }

    // bounding box grown by distance on every axis
    private boolean isNearAnyBlock(double distance) {
        Player player = mc.player;
        ClientLevel world = mc.level;
        if (player == null || world == null) return false;

        AABB box = player.getBoundingBox().inflate(distance);
        return world.getBlockCollisions(player, box).iterator().hasNext();
    }

    void handleMaxHeight() {
        if (!fly.limitMaxHeight.get() || velY <= 0) return;

        Player player = mc.player;
        if (player == null) return;

        double limit = fly.maxHeight.get();
        double currentY = player.getY();

        if (currentY >= limit) {
            velY = 0;
            fly.flightAssistant.assistantFlag(FlightAssistant.AssistantSituation.HEIGHT_LIMIT);
        } else if (currentY + velY > limit) {
            velY = limit - currentY;
            fly.flightAssistant.assistantFlag(FlightAssistant.AssistantSituation.HEIGHT_LIMIT);
        }
    }

    // bypass mode only reacts to the forward key, in a cobweb it carries you out itself
    boolean forwardKeyNotPressed() {
        return !fly.flightBase.inCobweb && !mc.options.keyUp.isDown();
    }

    boolean noMovementKeyPressed() {
        return !(mc.options.keyUp.isDown() || mc.options.keyDown.isDown()
            || mc.options.keyLeft.isDown() || mc.options.keyRight.isDown());
    }

    // last tick's move hit a block and clearly lost horizontal speed
    void resetRampOnCollision(Player player) {
        if (lastGlidePos == null) return;
        if (!player.horizontalCollision) return;
        if (lastGlideIntendedSpeed < 1.0E-3) return;

        Vec3 now = player.position();
        double moved = Math.hypot(now.x() - lastGlidePos.x(), now.z() - lastGlidePos.z());
        if (moved >= lastGlideIntendedSpeed - 1.0E-3) return;

        double kept = Math.max(minHorizontalSpeed(), moved);
        if (kept < acceleration) acceleration = kept;
        atMaxSpeed = acceleration >= fly.horizontalSpeed.get();
        accelerationDelayTicks = 0;
    }

    void handleAcceleration() {
        if (noMovementKeyPressed()) {
            resetHorizontalAcceleration();
            return;
        }

        if (atMaxSpeed) return; // already at horizontal-speed

        if (accelerationDelayTicks < ACCELERATION_DELAY_TICKS) {
            // in the delay window, hold at start-speed
            accelerationDelayTicks++;
            return;
        }

        // curve shape: steep gain per tick at low speed
        double cap = horizontalSpeedCap();
        acceleration = nextSpeedFor(acceleration, fly.accelerationStep.get(), fly.accelerationPlateau.get(), cap);

        // hit top speed, lock in
        if (acceleration >= fly.horizontalSpeed.get()) {
            atMaxSpeed = true;
        }
    }

    private static double curveGain(double currentSpeed, double step, double plateau) {
        if (plateau <= 0) return 0;
        double remainingToPlateau = Math.max(0, plateau - currentSpeed);
        return step * (remainingToPlateau / plateau);
    }

    static double nextSpeedFor(double currentSpeed, double step, double plateau, double cap) {
        return Math.min(currentSpeed + curveGain(currentSpeed, step, plateau), cap);
    }

    // rewind currentSpeed along the plateau curve by rewind-ticks steps
    static double rewindSpeedFor(double currentSpeed, double step, double plateau, double floor, int ticks) {
        double speed = currentSpeed;
        for (int i = 0; i < ticks && speed > floor; i++) {
            speed = Math.max(floor, speed - curveGain(speed, step, plateau));
        }
        return speed;
    }

    void zeroAcceleration() {
        resetHorizontalAcceleration();
        resetVerticalAcceleration();
    }

    void resetVerticalAcceleration() {
        atMaxVerticalSpeed = false;
        verticalAccelerationDelayTicks = 0;
        verticalAcceleration = minVerticalSpeed();
    }

    private void resetHorizontalAcceleration() {
        atMaxSpeed = false;
        accelerationDelayTicks = 0;
        acceleration = minHorizontalSpeed();
        bypassAccelerationDelayTicks = 0;
    }

    // horizontal speed (b/t) to accelerate toward right now
    double horizontalSpeedCap() {
        double cap = fly.horizontalSpeed.get();
        if (fly.flightDurability.endlessActive()) cap = Math.min(cap, FlightDurability.ENDLESS_MAX_SPEED);
        if (rubberbandCapTicksLeft > 0) cap = Math.min(cap, rubberbandCapSpeed);
        return cap;
    }

    void handleVerticalAcceleration() {
        boolean movingUp = mc.options.keyJump.isDown();
        boolean movingDown = mc.options.keyShift.isDown();

        if (!movingUp && !movingDown) {
            // no vertical key held, back to the start of the sequence
            resetVerticalAcceleration();
            return;
        }

        if (movingUp && !fly.accelerateUpward.get()) {
            // keep resetting so a later downward press starts fresh
            resetVerticalAcceleration();
            return;
        }

        if (atMaxVerticalSpeed) return;

        if (verticalAccelerationDelayTicks < ACCELERATION_DELAY_TICKS) {
            // in the delay window, hold at start-speed
            verticalAccelerationDelayTicks++;
            return;
        }

        // same plateau curve as horizontal via nextSpeedFor()
        verticalAcceleration = nextSpeedFor(verticalAcceleration, fly.verticalAccelerationStep.get(), fly.verticalAccelerationPlateau.get(), fly.verticalSpeed.get());

        // hit top speed, lock in
        if (verticalAcceleration >= fly.verticalSpeed.get()) {
            atMaxVerticalSpeed = true;
        }
    }
}
