/*
 * This file is part of the Meteor Client distribution (https://github.com/MeteorDevelopment/meteor-client).
 * Copyright (c) Meteor Development.
 */

package com.volytrafly.modules.movement.volytrafly;

import static meteordevelopment.meteorclient.MeteorClient.mc;
import com.volytrafly.survey.SurveyPath;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

// mapping mode survey, spirals out from the start so every chunk loads
final class FlightSurvey {
    private final VolytraFly fly;

    FlightSurvey(VolytraFly fly) {
        this.fly = fly;
    }

    private SurveyPath surveyPath;
    private int surveyOriginChunkX, surveyOriginChunkZ;
    private int surveyCorner;
    private double surveyBaseY, surveyCruiseY;
    private int surveyClimbCooldown, surveyClearTicks, surveyStuckTicks;
    private Vec3 surveyLastPos;
    // corner reached within this many blocks
    private static final double SURVEY_ARRIVE_DISTANCE = 3.0;
    private static final double SURVEY_MIN_LOOKAHEAD = 16.0;
    private static final double SURVEY_CLIMB_STEP = 8.0;
    private static final int SURVEY_STUCK_TICKS = 30;
    // horizontal movement held back, next step would enter an unloaded chunk
    boolean unloadedChunkHold;

    void resetSurvey() {
        surveyPath = null;
        surveyCorner = 1;
        surveyClimbCooldown = 0;
        surveyClearTicks = 0;
        surveyStuckTicks = 0;
        surveyLastPos = null;
        fly.flightPhysics.surveyDriving = false;
    }

    // world position of corner index (middle of its chunk)
    private double[] surveyCornerBlock(int index) {
        int[] corner = surveyPath.corner(index);
        return new double[]{(surveyOriginChunkX + corner[0]) * 16 + 8.0, (surveyOriginChunkZ + corner[1]) * 16 + 8.0};
    }

    boolean driveSurvey(Player player) {
        if (!fly.mappingMode.get() || !fly.exploration.get()) {
            if (surveyPath != null) resetSurvey();
            return false;
        }
        ClientLevel world = mc.level;
        if (world == null) return false;
        // movement key = player took over
        if (fly.flightAvoidance.isMovementKeyPhysicallyPressed()) {
            if (surveyPath != null) resetSurvey();
            return false;
        }

        int radius = Math.max(1, fly.mappingRenderRadius.get());
        Vec3 pos = player.position();

        if (surveyPath == null || surveyPath.radius() != radius) {
            resetSurvey();
            surveyPath = new SurveyPath(radius);
            surveyOriginChunkX = player.blockPosition().getX() >> 4;
            surveyOriginChunkZ = player.blockPosition().getZ() >> 4;
            surveyBaseY = pos.y();
            surveyCruiseY = pos.y();
        }

        fly.flightAssistant.assistantMarkActive();
        fly.flightAssistant.assistantSay("survey", false, false, "Exploring", "I'll spiral outwards so no chunk gets missed");

        // next corner once this one's reached
        double[] from = surveyCornerBlock(surveyCorner - 1);
        double[] to = surveyCornerBlock(surveyCorner);
        for (int guard = 0; guard < 4 && Math.hypot(to[0] - pos.x(), to[1] - pos.z()) < SURVEY_ARRIVE_DISTANCE; guard++) {
            surveyCorner++;
            from = to;
            to = surveyCornerBlock(surveyCorner);
        }

        double laneX = to[0] - from[0], laneZ = to[1] - from[1];
        double laneLength = Math.max(Math.hypot(laneX, laneZ), 1.0E-6);
        double dirX = laneX / laneLength, dirZ = laneZ / laneLength;

        double along = Math.max(0, Math.min(laneLength, (pos.x() - from[0]) * dirX + (pos.z() - from[1]) * dirZ));
        double speed = Math.hypot(player.getDeltaMovement().x(), player.getDeltaMovement().z());
        double aim = Math.min(laneLength, along + Math.max(SURVEY_MIN_LOOKAHEAD, speed * 2.0));

        updateSurveyHeight(world, player, pos, dirX, dirZ, speed);

        fly.flightHighway.highwaySteerTarget = new Vec3(from[0] + dirX * aim, surveyCruiseY, from[1] + dirZ * aim);
        fly.flightHighway.holdHighwayDrivingKeys();
        fly.flightHighway.applyHighwayVerticalHold(player, surveyCruiseY);
        fly.flightPhysics.surveyDriving = true;
        return true;
    }

    private void updateSurveyHeight(ClientLevel world, Player player, Vec3 pos, double dirX, double dirZ, double speed) {
        double ceiling = Math.min(fly.flightBase.flightCeiling(), world.getMaxY() - 2);
        if (surveyClimbCooldown > 0) surveyClimbCooldown--;

        if (surveyLastPos != null && !fly.flightAssistant.mappingWaitingForChunks && !unloadedChunkHold
            && pos.distanceTo(surveyLastPos) < FlightHighway.HIGHWAY_STUCK_MOVE_EPSILON) {
            surveyStuckTicks++;
        } else {
            surveyStuckTicks = 0;
        }
        surveyLastPos = pos;

        double ahead = Math.max(24.0, speed * 3.0);
        double rayHeight = player.getBbHeight() / 2;
        boolean blocked = surveyRayBlocked(world, player, pos, dirX, dirZ, ahead, surveyCruiseY + rayHeight);

        if ((blocked || surveyStuckTicks >= SURVEY_STUCK_TICKS) && surveyClimbCooldown == 0 && surveyCruiseY < ceiling) {
            surveyCruiseY = Math.min(ceiling, surveyCruiseY + SURVEY_CLIMB_STEP);
            surveyClimbCooldown = 5;
            surveyClearTicks = 0;
            surveyStuckTicks = 0;
            return;
        }

        // drop back toward start height once one step lower has been clear a while
        if (surveyCruiseY > surveyBaseY && !blocked) {
            double lower = Math.max(surveyBaseY, surveyCruiseY - SURVEY_CLIMB_STEP);
            if (!surveyRayBlocked(world, player, pos, dirX, dirZ, ahead, lower + rayHeight)) {
                if (++surveyClearTicks >= 20) {
                    surveyCruiseY = lower;
                    surveyClearTicks = 0;
                }
            } else {
                surveyClearTicks = 0;
            }
        }
    }

    private boolean surveyRayBlocked(ClientLevel world, Player player, Vec3 pos, double dirX, double dirZ, double distance, double y) {
        Vec3 start = new Vec3(pos.x(), y, pos.z());
        Vec3 end = start.add(dirX * distance, 0, dirZ * distance);
        return world.clip(new ClipContext(start, end, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player)).getType() == HitResult.Type.BLOCK;
    }
}
