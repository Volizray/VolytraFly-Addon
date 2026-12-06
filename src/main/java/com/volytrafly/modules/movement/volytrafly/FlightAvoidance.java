/*
 * This file is part of the Meteor Client distribution (https://github.com/MeteorDevelopment/meteor-client).
 * Copyright (c) Meteor Development.
 */

package com.volytrafly.modules.movement.volytrafly;

import static meteordevelopment.meteorclient.MeteorClient.mc;
import meteordevelopment.meteorclient.systems.friends.Friends;

import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.arrow.Arrow;
import net.minecraft.world.entity.projectile.hurtingprojectile.WitherSkull;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Player Avoidance: finds nearby threats and steers away from them */
final class FlightAvoidance {
    private final VolytraFly fly;

    FlightAvoidance(VolytraFly fly) {
        this.fly = fly;
    }

    // ticks stuck against a wall before stepping up/down
    private static final int AVOIDANCE_STUCK_TICKS = 3;
    private Vec3 avoidanceLateralDir;

    private int avoidanceStuckTicksCount;
    private static final int VERTICAL_STEP_TIMEOUT_TICKS = 40;
    private boolean verticalStepActive;
    private boolean verticalStepUp;
    private double verticalStepStartY;
    private int verticalStepTicks;

    // predictive avoidance
    // seconds ahead to predict spear holders' paths
    private static final double PREDICTION_TIME_SECONDS = 3.0;
    private static final double SPEAR_RADIUS_MULTIPLIER = 1.5;       // spear holders get a wider player radius
    private static final double PREDICTION_MIN_SPEED = 0.2;          // blocks per tick; slower players aren't "flying at" anyone
    private static final double PREDICTION_RELEASE_FACTOR = 1.25;    // hysteresis so the dodge doesn't flicker on and off
    private static final double PREDICTION_TELEPORT_DISTANCE = 20.0;
    private static final double PREDICTION_VELOCITY_SMOOTHING = 0.5;
    private static final long PREDICTION_MAX_TICK_GAP = 5;
    private final Map<UUID, Vec3> trackedPositions = new HashMap<>();
    private final Map<UUID, Vec3> trackedVelocities = new HashMap<>();
    private final Set<UUID> predictedThreats = new HashSet<>();
    private long trackedGameTime = Long.MIN_VALUE;
    // current avoidance is only from a predicted spear path
    private boolean avoidanceFromPrediction;

    // pushes the user away from nearby players through our own flight pipeline (WASD key state)
    void updatePlayerAvoidance() {
        if (!fly.playerAvoidance.get()) {
            resetPrediction();
            releaseAvoidance();
            releaseVerticalStep();
            return;
        }

        if (fly.predictiveAvoidance.get()) updateMotionTracking();
        else resetPrediction();

        if (isMovementKeyPhysicallyPressed() || isKeyPhysicallyPressed(mc.options.keyShift)) {
            // user is moving horizontally or down, don't fight input
            releaseAvoidance();
            releaseVerticalStep();
            return;
        }

        Vec3 away = findAvoidanceAwayVector();
        if (away == null) {
            releaseAvoidance();
            releaseVerticalStep();
            return;
        }

        Player player = mc.player;
        if (player == null || !player.isFallFlying()) return;

        if (verticalStepActive) {
            // step maneuver has full control
            fly.flightPhysics.avoidanceSteering = true;
            fly.flightAssistant.assistantFlag(avoidanceFromPrediction ? FlightAssistant.AssistantSituation.SPEAR_PATH : FlightAssistant.AssistantSituation.AVOIDANCE);
            stepVerticalStep();
            return;
        }

        // leave yaw alone, work out which WASD combo instead
        steerTowardsDirection(away);
        fly.flightPhysics.avoidanceSteering = true;
        fly.flightAssistant.assistantFlag(avoidanceFromPrediction ? FlightAssistant.AssistantSituation.SPEAR_PATH : FlightAssistant.AssistantSituation.AVOIDANCE);

        updateAvoidanceStuckDetection();
    }

    // WASD to direct the user, no yaw change
    void steerTowardsDirection(Vec3 dir) {
        Player player = mc.player;
        if (player == null) return;

        double targetYaw = Math.toDegrees(Math.atan2(-dir.x(), dir.z()));
        double relative = FlightBase.wrapDegrees(targetYaw - player.getYRot());

        // snap to nearest of the 8 directions a keyboard can do
        int octant = ((int) Math.round(relative / 45.0) % 8 + 8) % 8;

        mc.options.keyUp.setDown(octant == 0 || octant == 1 || octant == 7);
        mc.options.keyDown.setDown(octant == 3 || octant == 4 || octant == 5);
        mc.options.keyRight.setDown(octant == 1 || octant == 2 || octant == 3);
        mc.options.keyLeft.setDown(octant == 5 || octant == 6 || octant == 7);
    }

    private Vec3 findAvoidanceAwayVector() {
        Player self = mc.player;
        ClientLevel world = mc.level;
        if (self == null || world == null) return null;

        double[] acc = {0, 0};
        boolean foundThreat = false;

        for (Player player : world.players()) {
            if (player == self) continue;
            if (fly.avoidanceIgnoreFriends.get() && Friends.get().isFriend(player)) continue;

            if (accumulateThreat(player.position(), playerRadius(player), acc)) foundThreat = true;
        }

        Set<EntityType<?>> otherEntities = fly.otherAvoidedEntities.get();
        if (fly.avoidWitherSkulls.get() || fly.avoidArrows.get() || !otherEntities.isEmpty()) {
            for (Entity entity : world.entitiesForRendering()) {
                if (fly.avoidWitherSkulls.get() && entity instanceof WitherSkull) {
                    if (accumulateThreat(entity.position(), fly.witherSkullRadius.get(), acc)) foundThreat = true;
                } else if (fly.avoidArrows.get() && entity instanceof Arrow) {
                    if (accumulateThreat(entity.position(), fly.arrowRadius.get(), acc)) foundThreat = true;
                } else if (!otherEntities.isEmpty() && entity != self && otherEntities.contains(entity.getType())) {
                    if (accumulateThreat(entity.position(), fly.otherEntitiesRadius.get(), acc)) foundThreat = true;
                }
            }
        }

        boolean normalThreat = foundThreat;
        Vec3 predicted = findPredictiveDodge();
        avoidanceFromPrediction = predicted != null && !normalThreat;

        if (fly.avoidBlocks.get() && (predicted != null || isBlockAvoidanceTriggered())) {
            if (accumulateNearbyBlockThreats(fly.blockAvoidanceRadius.get(), acc)) foundThreat = true;
        }

        if (!foundThreat && predicted == null) return null;

        Vec3 direction = new Vec3(acc[0], 0, acc[1]);
        if (direction.lengthSqr() > 0) {
            direction = direction.normalize();

            // sidestep only suits threats coming from a spot
            if (fly.avoidanceLateral.get() && normalThreat) {
                direction = lateralize(direction);
            } else {
                avoidanceLateralDir = null;
            }
        } else {
            direction = Vec3.ZERO;
        }

        if (predicted != null) direction = direction.add(predicted);
        if (direction.lengthSqr() == 0) return null;

        return direction.normalize();
    }

    private Vec3 findPredictiveDodge() {
        Player self = mc.player;
        ClientLevel world = mc.level;
        double radius = fly.avoidanceRadius.get();
        if (!fly.predictiveAvoidance.get() || self == null || world == null || radius <= 0) {
            predictedThreats.clear();
            return null;
        }

        Vec3 selfPos = self.position();
        Vec3 selfVel = trackedVelocities.getOrDefault(self.getUUID(), Vec3.ZERO);
        double horizonTicks = PREDICTION_TIME_SECONDS * 20.0;

        Set<UUID> engaged = new HashSet<>();
        Vec3 total = Vec3.ZERO;

        for (Player other : world.players()) {
            if (other == self || other.isSpectator() || other.isRemoved()) continue;
            if (fly.avoidanceIgnoreFriends.get() && Friends.get().isFriend(other)) continue;
            if (!other.isFallFlying() || !isHoldingSpear(other)) continue;

            Vec3 otherVel = trackedVelocities.get(other.getUUID());
            if (otherVel == null || otherVel.lengthSqr() < PREDICTION_MIN_SPEED * PREDICTION_MIN_SPEED) continue;

            // their position relative to the user and how it changes per tick
            Vec3 relPos = other.position().subtract(selfPos);
            Vec3 relVel = otherVel.subtract(selfVel);
            double relVelSq = relVel.lengthSqr();
            if (relVelSq < 1.0E-6) continue;

            double t = -relPos.dot(relVel) / relVelSq;
            if (t <= 0) continue;
            t = Math.min(t, horizonTicks);

            Vec3 atClosest = relPos.add(relVel.scale(t));
            double miss = atClosest.length();
            double spearRadius = playerRadius(other);
            double limit = predictedThreats.contains(other.getUUID()) ? spearRadius * PREDICTION_RELEASE_FACTOR : spearRadius;
            if (miss >= limit) continue;

            // step out sideways from the path the user is on
            Vec3 dodge = new Vec3(-atClosest.x(), 0, -atClosest.z());
            if (dodge.lengthSqr() < 1.0) {
                dodge = new Vec3(-relVel.z(), 0, relVel.x());
                if (dodge.lengthSqr() < 1.0E-6) continue; // approaching straight down or up
            }

            double weight = Math.max(0.25, 1 - miss / limit);
            total = total.add(dodge.normalize().scale(weight));
            engaged.add(other.getUUID());
        }

        predictedThreats.clear();
        predictedThreats.addAll(engaged);

        return engaged.isEmpty() || total.lengthSqr() == 0 ? null : total;
    }

    // avoidance radius for this player: wider for spear holders while predictive avoidance is on
    private double playerRadius(Player player) {
        double radius = fly.avoidanceRadius.get();
        return fly.predictiveAvoidance.get() && isHoldingSpear(player) ? radius * SPEAR_RADIUS_MULTIPLIER : radius;
    }

    private boolean isHoldingSpear(Player player) {
        return isSpear(player.getMainHandItem()) || isSpear(player.getOffhandItem());
    }

    private static boolean isSpear(ItemStack stack) {
        return !stack.isEmpty() && BuiltInRegistries.ITEM.getKey(stack.getItem()).getPath().endsWith("_spear");
    }

    private void updateMotionTracking() {
        ClientLevel world = mc.level;
        if (world == null) return;

        long now = world.getGameTime();
        if (now == trackedGameTime) return;

        long elapsed = trackedGameTime == Long.MIN_VALUE ? 0 : now - trackedGameTime;
        trackedGameTime = now;
        if (elapsed < 0 || elapsed > PREDICTION_MAX_TICK_GAP) {
            trackedPositions.clear();
            trackedVelocities.clear();
            elapsed = 0;
        }

        Set<UUID> seen = new HashSet<>();
        for (Player player : world.players()) {
            UUID id = player.getUUID();
            seen.add(id);

            Vec3 pos = player.position();
            Vec3 last = trackedPositions.put(id, pos);
            if (last == null || elapsed == 0) continue;

            Vec3 step = pos.subtract(last).scale(1.0 / elapsed);
            if (step.length() > PREDICTION_TELEPORT_DISTANCE) {
                trackedVelocities.put(id, Vec3.ZERO);
                continue;
            }

            trackedVelocities.compute(id, (unusedKey, previous) -> previous == null
                ? step
                : previous.scale(1 - PREDICTION_VELOCITY_SMOOTHING).add(step.scale(PREDICTION_VELOCITY_SMOOTHING)));
        }

        trackedPositions.keySet().retainAll(seen);
        trackedVelocities.keySet().retainAll(seen);
    }

    void resetPrediction() {
        trackedPositions.clear();
        trackedVelocities.clear();
        predictedThreats.clear();
        trackedGameTime = Long.MIN_VALUE;
        avoidanceFromPrediction = false;
    }

    private boolean isBlockAvoidanceTriggered() {
        Player self = mc.player;
        ClientLevel world = mc.level;
        if (self == null || world == null) return false;

        Vec3 selfPos = self.position();

        if (fly.avoidanceRadius.get() > 0) {
            for (Player player : world.players()) {
                if (player == self) continue;
                if (fly.avoidanceIgnoreFriends.get() && Friends.get().isFriend(player)) continue;
                double radius = playerRadius(player);
                if (selfPos.distanceToSqr(player.position()) < radius * radius) return true;
            }
        }

        double skullRadius = fly.witherSkullRadius.get();
        if (fly.avoidWitherSkulls.get() && skullRadius > 0) {
            double skullRadiusSq = skullRadius * skullRadius;
            for (Entity entity : world.entitiesForRendering()) {
                if (entity instanceof WitherSkull && selfPos.distanceToSqr(entity.position()) < skullRadiusSq) return true;
            }
        }

        return false;
    }

    private Vec3 lateralize(Vec3 away) {
        Vec3 perpA = new Vec3(-away.z(), 0, away.x());
        Vec3 perpB = new Vec3(away.z(), 0, -away.x());

        boolean sideA;
        if (avoidanceLateralDir != null) {
            sideA = avoidanceLateralDir.dot(perpA) >= avoidanceLateralDir.dot(perpB);
        } else {
            Player player = mc.player;
            Vec3 vel = player != null ? player.getDeltaMovement() : Vec3.ZERO;
            Vec3 horizontalVel = new Vec3(vel.x(), 0, vel.z());
            sideA = !(horizontalVel.lengthSqr() > 1.0E-4 && horizontalVel.dot(perpB) > horizontalVel.dot(perpA));
        }

        double baseAngle = sideA ? 90 : -90;
        Vec3 optionA = rotateHorizontal(away, baseAngle - 10);
        Vec3 optionB = rotateHorizontal(away, baseAngle + 10);
        Vec3 chosen = optionA.dot(away) >= optionB.dot(away) ? optionA : optionB;

        avoidanceLateralDir = chosen;
        return chosen;
    }

    private Vec3 rotateHorizontal(Vec3 v, double degrees) {
        double rad = Math.toRadians(degrees);
        double cos = Math.cos(rad);
        double sin = Math.sin(rad);

        return new Vec3(v.x() * cos - v.z() * sin, 0, v.x() * sin + v.z() * cos);
    }

    // add this threat to the accumulator, weighted
    private boolean accumulateThreat(Vec3 threatPos, double radius, double[] acc) {
        if (radius <= 0) return false;

        Player player = mc.player;
        if (player == null) return false;

        double distanceSq = player.position().distanceToSqr(threatPos);
        if (distanceSq >= radius * radius || distanceSq == 0) return false;

        Vec3 awayFromThreat = player.position().subtract(threatPos);
        awayFromThreat = new Vec3(awayFromThreat.x(), 0, awayFromThreat.z());
        if (awayFromThreat.lengthSqr() == 0) return false;

        double weight = 1 - (Math.sqrt(distanceSq) / radius);
        awayFromThreat = awayFromThreat.normalize().scale(weight);

        acc[0] += awayFromThreat.x();
        acc[1] += awayFromThreat.z();
        return true;
    }

    private boolean accumulateNearbyBlockThreats(double radius, double[] acc) {
        if (radius <= 0) return false;

        Player player = mc.player;
        ClientLevel world = mc.level;
        if (player == null || world == null) return false;

        boolean foundThreat = false;
        BlockPos center = player.blockPosition();
        int r = (int) Math.ceil(radius);

        // scan is a cube but only blocks inside the radius count
        Vec3 selfPos = player.position();
        double cutoffSq = radius * radius + 1.0E-6;

        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        // only blocks inside the sphere get looked at, and a 16x16x16 section holding only air is
        // skipped in one go. big win at large radius
        int lastSecX = Integer.MIN_VALUE, lastSecY = Integer.MIN_VALUE, lastSecZ = Integer.MIN_VALUE;
        boolean lastSecEmpty = false;
        double zMid = selfPos.z() - 0.5 - center.getZ();   // the dz that sits level with the player
        for (int dx = -r; dx <= r; dx++) {
            double ox = center.getX() + dx + 0.5 - selfPos.x();
            double leftAfterX = cutoffSq - ox * ox;
            if (leftAfterX < 0) continue;
            for (int dy = 0; dy <= r; dy++) {
                double oy = center.getY() + dy + 0.5 - selfPos.y();
                double leftAfterY = leftAfterX - oy * oy;
                if (leftAfterY < 0) continue;
                double zReach = Math.sqrt(leftAfterY);
                int dzFrom = Math.max(-r, (int) Math.ceil(zMid - zReach));
                int dzTo = Math.min(r, (int) Math.floor(zMid + zReach));
                for (int dz = dzFrom; dz <= dzTo; dz++) {
                    pos.set(center.getX() + dx, center.getY() + dy, center.getZ() + dz);

                    int secX = pos.getX() >> 4, secY = pos.getY() >> 4, secZ = pos.getZ() >> 4;
                    if (secX != lastSecX || secY != lastSecY || secZ != lastSecZ) {
                        lastSecX = secX;
                        lastSecY = secY;
                        lastSecZ = secZ;
                        lastSecEmpty = sectionHoldsOnlyAir(world, secX, secY, secZ);
                    }
                    if (lastSecEmpty) continue;

                    double oz = pos.getZ() + 0.5 - selfPos.z();
                    if (ox * ox + oy * oy + oz * oz > cutoffSq) continue;

                    BlockState state = world.getBlockState(pos);

                    // cobwebs report an empty collision shape
                    boolean isCobweb = state.is(Blocks.COBWEB);
                    if (!isCobweb && state.getCollisionShape(world, pos).isEmpty()) continue;

                    Vec3 blockCenter = new Vec3(pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5);
                    if (accumulateThreat(blockCenter, radius, acc)) foundThreat = true;
                }
            }
        }

        return foundThreat;
    }

    // section at these coords not loaded or air only?
    private static boolean sectionHoldsOnlyAir(ClientLevel world, int secX, int secY, int secZ) {
        ChunkAccess chunk = world.getChunkSource().getChunkNow(secX, secZ);
        if (chunk == null) return true;   // an unloaded chunk reads as air anyway
        LevelChunkSection[] sections = chunk.getSections();
        int index = secY - chunk.getMinSectionY();
        if (index < 0 || index >= sections.length) return true;
        LevelChunkSection section = sections[index];
        return section == null || section.hasOnlyAir();
    }

    // horizontal (WASD) only by default
    private void updateAvoidanceStuckDetection() {
        Player player = mc.player;
        if (player == null) return;

        avoidanceStuckTicksCount = player.horizontalCollision ? avoidanceStuckTicksCount + 1 : 0;
        if (avoidanceStuckTicksCount < AVOIDANCE_STUCK_TICKS) return;

        beginVerticalStep();
    }

    // stuck and can't move horizontally
    private void beginVerticalStep() {
        Player player = mc.player;
        if (player == null) return;

        boolean upClear = hasVerticalClearance(1.0);
        boolean downClear = hasVerticalClearance(-1.0);

        if (upClear) {
            verticalStepUp = true;
        } else if (downClear) {
            verticalStepUp = false;
        } else {
            avoidanceStuckTicksCount = 0;
            return;
        }

        verticalStepActive = true;
        verticalStepStartY = player.getY();
        verticalStepTicks = 0;
        avoidanceStuckTicksCount = 0;
        releaseHorizontalKeys();
    }

    private boolean hasVerticalClearance(double dy) {
        Player player = mc.player;
        ClientLevel world = mc.level;
        if (player == null || world == null) return false;

        AABB box = player.getBoundingBox().move(0, dy, 0);
        return !world.getBlockCollisions(player, box).iterator().hasNext();
    }

    // hold jump/sneak every tick until we moved about a block that way
    private void stepVerticalStep() {
        Player player = mc.player;
        if (player == null) {
            releaseVerticalStep();
            return;
        }

        verticalStepTicks++;

        double traveled = Math.abs(player.getY() - verticalStepStartY);
        if (traveled >= 1.0 || verticalStepTicks > VERTICAL_STEP_TIMEOUT_TICKS) {
            releaseVerticalStep();
            return;
        }

        if (!isKeyPhysicallyPressed(mc.options.keyJump)) mc.options.keyJump.setDown(verticalStepUp);
        if (!isKeyPhysicallyPressed(mc.options.keyShift)) mc.options.keyShift.setDown(!verticalStepUp);
    }

    void releaseVerticalStep() {
        avoidanceStuckTicksCount = 0;

        if (verticalStepActive) {
            if (!isKeyPhysicallyPressed(mc.options.keyJump)) mc.options.keyJump.setDown(false);
            if (!isKeyPhysicallyPressed(mc.options.keyShift)) mc.options.keyShift.setDown(false);
        }

        verticalStepActive = false;
        verticalStepTicks = 0;
    }

    // release the 4 horizontal keys, except ones the user is physically holding
    void releaseHorizontalKeys() {
        if (!isKeyPhysicallyPressed(mc.options.keyUp)) mc.options.keyUp.setDown(false);
        if (!isKeyPhysicallyPressed(mc.options.keyDown)) mc.options.keyDown.setDown(false);
        if (!isKeyPhysicallyPressed(mc.options.keyLeft)) mc.options.keyLeft.setDown(false);
        if (!isKeyPhysicallyPressed(mc.options.keyRight)) mc.options.keyRight.setDown(false);
    }

    void releaseAvoidance() {
        avoidanceLateralDir = null;

        if (!fly.flightPhysics.avoidanceSteering) return;
        releaseHorizontalKeys();
        fly.flightPhysics.avoidanceSteering = false;
    }

    boolean isMovementKeyPhysicallyPressed() {
        return isKeyPhysicallyPressed(mc.options.keyUp)
            || isKeyPhysicallyPressed(mc.options.keyDown)
            || isKeyPhysicallyPressed(mc.options.keyLeft)
            || isKeyPhysicallyPressed(mc.options.keyRight);
    }

    boolean isKeyPhysicallyPressed(KeyMapping binding) {
        // menu or chat open, keyboard isn't steering
        if (mc.screen != null) return false;
        InputConstants.Key key = InputConstants.getKey(binding.saveString());
        if (key.getType() != InputConstants.Type.KEYSYM) return binding.isDown();

        return com.volytrafly.gui.KeyState.isDown(key.getValue());
    }
}
