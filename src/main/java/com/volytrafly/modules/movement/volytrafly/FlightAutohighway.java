/*
 * This file is part of the Meteor Client distribution (https://github.com/MeteorDevelopment/meteor-client).
 * Copyright (c) Meteor Development.
 */

package com.volytrafly.modules.movement.volytrafly;

import static meteordevelopment.meteorclient.MeteorClient.mc;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;

// autohighway, locks onto the nearest highway
final class FlightAutohighway {
    private final VolytraFly fly;

    FlightAutohighway(VolytraFly fly) {
        this.fly = fly;
    }

    // how far along its line the dest is when flying away from centre
    private static final double HIGHWAY_FAR_DISTANCE = 2.9E7;
    private HighwayDirection highwayArmedDirection;

    void driveAutohighway(Player player) {
        ClientLevel world = mc.level;
        if (world == null) {
            fly.flightHighway.releaseHighwayKeys();
            return;
        }

        if (fly.flightAssistant.highwayAxis != null && highwayArmedDirection != fly.highwayDirection.get()) resetHighwayState();
        if (fly.flightAssistant.highwayAxis == null) armHighwayAxis(player);
        if (!fly.flightAssistant.highwayNav || !fly.flightAssistant.autonavActive) startHighwayNav(world, player);

        fly.flightAutonav.driveAutonav(player);
    }

    // point autonav at the locked highway
    void startHighwayNav(ClientLevel world, Player player) {
        Vec3 axis = fly.flightAssistant.highwayAxis;
        if (axis == null) return;

        fly.flightAutonav.resetMapRouteState();
        fly.flightAssistant.highwayNav = true;
        fly.flightAssistant.schematicNav = false;
        fly.flightAssistant.schematicRestocking = false;

        boolean towardsCentre = fly.highwayDirection.get() == HighwayDirection.TowardsCentre;
        fly.flightAutonav.mapDestX = towardsCentre ? 0 : axis.x() * HIGHWAY_FAR_DISTANCE;
        fly.flightAutonav.mapDestZ = towardsCentre ? 0 : axis.z() * HIGHWAY_FAR_DISTANCE;
        fly.flightAssistant.autonavDestX = (int) Math.floor(fly.flightAutonav.mapDestX);
        fly.flightAssistant.autonavDestZ = (int) Math.floor(fly.flightAutonav.mapDestZ);
        fly.flightAutonav.goalX = fly.flightAutonav.mapDestX;
        fly.flightAutonav.mapGoalZ = fly.flightAutonav.mapDestZ;
        fly.flightAutonav.cruiseY = Math.max(world.getMinY() + 2, Math.min(fly.flightBase.flightCeiling(), player.getY()));
        fly.flightAssistant.mapDetouring = false;
        fly.flightAutonav.navStartDist = Math.hypot(fly.flightAutonav.mapDestX - player.getX(), fly.flightAutonav.mapDestZ - player.getZ());
        fly.flightAssistant.autonavActive = true;

        fly.flightAutonav.joinHighway(player.position());
    }

    // autonav stuck handling restarting on the same highway (see updateUnstickRestart)
    void restartHighwayNav(Player player) {
        ClientLevel world = mc.level;
        if (world == null || fly.flightAssistant.highwayAxis == null) {
            endHighwayNav();
            return;
        }
        startHighwayNav(world, player);
        fly.flightAutonav.resetAutonavRamp();
    }

    // stop, clears autonav state without the cancelled message
    void endHighwayNav() {
        if (fly.flightAssistant.highwayNav) fly.flightAutonav.resetAutonavState();
    }

    // lock onto the closest highway through the origin and go
    private void armHighwayAxis(Player player) {
        double x = player.getX();
        double z = player.getZ();

        Vec3 dir = FlightAssistant.nearestHighwayDirection(x, z);

        double dot = x * dir.x() + z * dir.z();
        boolean awayFromCentre = fly.highwayDirection.get() == HighwayDirection.AwayFromCentre;
        double sign = (dot >= 0) == awayFromCentre ? 1 : -1;

        fly.flightAssistant.highwayAxis = new Vec3(dir.x() * sign, 0, dir.z() * sign).normalize();
        highwayArmedDirection = fly.highwayDirection.get();

        fly.flightAssistant.assistantSay("armed", false, true, "Locked onto the " + FlightAssistant.highwayHeadingName(fly.flightAssistant.highwayAxis) + " highway", "Here we go");
    }

    void resetHighwayState() {
        fly.flightAssistant.highwayAxis = null;
        highwayArmedDirection = null;
        fly.flightHighway.highwaySteerTarget = null;
        fly.flightPhysics.highwayTargetY = Double.NaN;
        fly.flightHighway.highwayRelaunchArmed = false;
        endHighwayNav();
    }
}
