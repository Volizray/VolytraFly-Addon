/*
 * This file is part of the Meteor Client distribution (https://github.com/MeteorDevelopment/meteor-client).
 * Copyright (c) Meteor Development.
 */

package com.volytrafly.modules.movement.volytrafly;

import static meteordevelopment.meteorclient.MeteorClient.mc;
import com.volytrafly.autonav.AutonavPlanner;
import com.volytrafly.autonav.XaeroMapClicks;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicInteger;

/** Autonav: flies to picked coords, hops onto highways when it helps */
final class FlightAutonav {
    private final VolytraFly fly;

    FlightAutonav(VolytraFly fly) {
        this.fly = fly;
    }

    BlockPos schematicTargetFlownTo;
    // within this horiz distance of the spot we leave cruise height
    private static final double SCHEM_FINAL_APPROACH = 8.0;
    // air kept under the player all the way to a schematic hover spot, whatever the route wants
    private static final double SCHEM_APPROACH_CLEARANCE = 1.6;
    // look at the ground this far ahead (blocks), every STEP, so the climb starts before the rise
    private static final double SCHEM_APPROACH_LOOKAHEAD = 10.0;
    private static final double SCHEM_APPROACH_STEP = 2.0;

    private static final int ABOVE_LIMIT_ROOM = 32;
    // destination as a point (block centre) + height straight-line flight holds
    double mapDestX, mapDestZ, cruiseY;
    // point we're flying to this tick
    double goalX, mapGoalZ, goalRadius;
    // ticks before looking for a highway again
    private int mapHwyCooldown;
    // highway being followed (axis 0-3)
    private int mapHwyAxis = -1;
    private int hwyLeftMask;
    // angle (deg) between the highway heading and the destination last tick, NaN when not following one
    private double hwyDestAngle = Double.NaN;
    // recent horizontal positions, newest last, for working out which way we are really flying
    private final ArrayDeque<double[]> hwyTrail = new ArrayDeque<>();
    // same angle as hwyDestAngle but for the highway line we're really travelling along (key: axis and sign)
    private double hwyTravelAngle = Double.NaN;
    private int hwyTravelKey = -1;
    // flying height steadied against waypoints flipping between heights, see steadyTargetY()
    private double steadyY = Double.NaN;
    private int steadyLowerTicks;
    private static final int STEADY_DESCENT_CONFIRM_TICKS = 15;
    private static final double STEADY_FOLLOW_BAND = 0.3;
    private static final int HWY_TRAVEL_TICKS = 10;
    private static final double HWY_TRAVEL_MIN_MOVE = 5.0, HWY_TRAVEL_MAX_OFF_AXIS = 8.0, HWY_TRAVEL_MAX_LATERAL = 6.0;
    // destination at about a right angle to the highway means no way off it was found
    private static final double HWY_DEADEND_MIN_ANGLE = 89.0, HWY_DEADEND_MAX_ANGLE = 91.0;
    // how far along the highway the target point is
    private double hwyGoalAlong;
    private boolean hwyGoalSet;
    // where we got stuck this trip
    private final ArrayList<double[]> failedSpots = new ArrayList<>();
    private static final int MAX_FAILED_SPOTS = 8;
    private static final double MAP_HIGHWAY_DIAGONAL = Math.sqrt(0.5);
    private static final double[][] MAP_HIGHWAY_DIRECTIONS = {
        {1, 0}, {-1, 0}, {0, 1}, {0, -1},
        {MAP_HIGHWAY_DIAGONAL, MAP_HIGHWAY_DIAGONAL}, {-MAP_HIGHWAY_DIAGONAL, -MAP_HIGHWAY_DIAGONAL},
        {MAP_HIGHWAY_DIAGONAL, -MAP_HIGHWAY_DIAGONAL}, {-MAP_HIGHWAY_DIAGONAL, MAP_HIGHWAY_DIAGONAL}
    };
    private static final int[] MAP_HIGHWAY_LINES = {0, 2, 4, 6};
    // only join a highway if it stays within 45 deg of the destination this far
    private static final double HIGHWAY_MIN_FOLLOW = 96.0;
    // joined once this close to its line
    private static final double HWY_JOIN_DIST = 4.0;
    private static final double HWY_LOOKAHEAD = 128.0;
    private static final double HWY_GOAL_RADIUS = 3.0;
    private static final int MAP_HWY_COOLDOWN_TICKS = 100;
    static final int HIGHWAY_CHECK_TICKS = 10;
    int clearStreak;
    private static final int STRAIGHT_CONF_TICKS = 3;
    // after getting stuck the line must stay clear longer before it's trusted
    private static final int MAP_STRAIGHT_CONF_TICKS_AFTER_STUCK = 20;
    private final ArrayList<Vec3> routeNodes = new ArrayList<>();
    private int mapRouteIndex;
    int ticksSinceRepath;
    private boolean mapRouteEndsAtFrontier;
    private int awaitingPlanTicks;
    // give a search this long to finish before waiting counts as stuck
    private static final int MAP_AWAITING_PLAN_GRACE_TICKS = 60;
    private static final double OBSTACLE_STOP_DIST = 8.0;
    double navStartDist;
    private final ArrayDeque<double[]> autonavSpeedSamples = new ArrayDeque<>();
    private double autonavSpeedPath;
    private static final long AUTONAV_SPEED_WINDOW_MS = 10_000;
    private static final long AUTONAV_SPEED_MIN_MS = 2_000;
    private static final long AUTONAV_SPEED_GAP_MS = 1_500;
    private static final double AUTONAV_ETA_MIN_SPEED = 0.5;
    // detour's committed side, ban list etc, carried between plans
    private AutonavPlanner.Commit mapCommit = AutonavPlanner.Commit.NONE;
    // ticks on the straight line since last detour
    private int mapCommitIdleTicks;
    private static final int COMMIT_IDLE_RESET_TICKS = 300;
    private int mapRouteRank = AutonavPlanner.RANK_NONE;
    private boolean planForced;
    // destination in render distance but no route
    private int mapNoRouteVerdicts;
    private static final int NO_ROUTE_CONF_PLANS = 3;
    private static final double MAP_CLOSEST_MIN_GAIN = 2.0;
    private static final double MAP_CLOSEST_ARRIVE_DIST = 3.0;
    private static final double BAN_ARRIVAL_DIST = 10.0;
    private static final double BAN_RADIUS = 24.0;
    private static final double STUCK_BAN_RADIUS = 12.0;
    private static final int REPATH_INTERVAL_TICKS = 6;
    private static final double MAP_STUCK_TIMEOUT_SECONDS = 2.0;
    private static final int SEARCH_NODES = 200_000;
    // one plan never searches longer than this
    private static final long PLAN_TIME_LIMIT_NANOS = 3_000_000_000L;
    // new route only replaces a good one if better by this fraction of the total
    private static final double MAP_ROUTE_REPLACE_FRACTION = 0.15;
    private static final double ROUTE_REPLACE_MIN_GAIN = 12.0;
    ExecutorService mapRouteExecutor;
    private MapRouteRequest mapRouteRequest;
    private final AtomicInteger routeGeneration = new AtomicInteger();
    private Vec3 mapLastPos;
    int stuckTicks;
    private int movingTicks;
    int mapEscalation;
    final XaeroMapClicks mapClicks = new XaeroMapClicks();
    // extra room asked of every route cell once stuck
    private static final double FAT_MARGIN = 0.4;
    // near lava: what counts as close, push distance, ticks going nowhere before pushing
    private static final double LAVA_PUSH_MARGIN = 1.5;
    private static final double LAVA_PUSH_DISTANCE = 4.0;
    private static final int LAVA_PUSH_STUCK_TICKS = 20;
    // getting out of blocks / fluid
    private static final int ESCAPE_RADIUS = 16;
    private static final int ESCAPE_MAX_NODES = 30_000;
    private static final int ESCAPE_SOLID_COST = 12;
    private static final int ESCAPE_FLUID_COST = 3;
    // cell that overlaps no block but is within clearance of one
    private static final int MAP_ESCAPE_TIGHT_COST = 2;

    // click on Xaero's world map -> start flying there (see XaeroMapClicks)
    void pollMapClick() {
        if (!fly.autonav.get()) {
            mapClicks.reset();
            // switched off mid-route (settings screen, not just the keybind)
            if (fly.flightAssistant.autonavActive && !fly.flightAssistant.schematicNav && !fly.flightAssistant.highwayNav) cancelAutonav();
            return;
        }

        XaeroMapClicks.Click click = mapClicks.poll(mc, fly.navButton.get().button);
        if (click != null) startAutonav(click.x(), click.z());

        String problem = mapClicks.takeError();
        if (problem != null) fly.warning(problem);
    }

    // Go button in the Autonav settings
    public void goToTypedCoords() {
        if (mc.player == null || mc.level == null) {
            fly.warning("Join a world first.");
            return;
        }
        if (!fly.isActive()) {
            fly.warning("Turn VolytraFly on first.");
            return;
        }
        if (!fly.autonav.get()) {
            fly.warning("Turn Autonav on first.");
            return;
        }
        startAutonav(fly.gotoX.get(), fly.gotoZ.get());
    }

    void startAutonav(int blockX, int blockZ) {
        startAutonav(blockX, blockZ, false);
    }

    // keepProgress: restarting on the destination we already have
    void startAutonav(int blockX, int blockZ, boolean keepProgress) {
        Player player = mc.player;
        ClientLevel world = mc.level;
        if (player == null || world == null) return;

        // is this the trip already under way
        boolean wasSchematic = fly.flightAssistant.schematicNav;
        boolean wasHighway = fly.flightAssistant.highwayNav;
        boolean sameDestination = blockX == fly.flightAssistant.autonavDestX && blockZ == fly.flightAssistant.autonavDestZ;
        boolean continuing = fly.flightAssistant.autonavActive && !wasSchematic && !wasHighway && navStartDist > 0
            && (keepProgress || sameDestination);

        // user-picked destination overrides schematic targeting / Autohighway
        fly.flightAssistant.schematicNav = false;
        fly.flightAssistant.highwayNav = false;
        resetMapRouteState();
        resetAutonavRamp();
        mapDestX = blockX + 0.5;
        mapDestZ = blockZ + 0.5;
        fly.flightAssistant.autonavDestX = blockX;
        fly.flightAssistant.autonavDestZ = blockZ;
        steadyY = Double.NaN;
        steadyLowerTicks = 0;
        goalX = mapDestX;
        mapGoalZ = mapDestZ;
        cruiseY = Math.max(world.getMinY() + 2, Math.min(fly.flightBase.flightCeiling(), player.getY()));
        fly.flightAssistant.mapDetouring = false;
        double distanceNow = Math.hypot(mapDestX - player.getX(), mapDestZ - player.getZ());
        // continuing trip keeps its bar measured from the original start
        if (!(continuing && distanceNow > fly.flightBase.navArrival())) {
            failedSpots.clear();
            hwyLeftMask = 0;
            navStartDist = distanceNow;
            autonavSpeedSamples.clear();
            autonavSpeedPath = 0;
        }
        fly.flightAssistant.autonavActive = true;

        fly.flightAssistant.assistantMarkActive();
        fly.flightAssistant.assistantSay("map-set-" + blockX + "," + blockZ, false, true, "Got it! Flying to " + blockX + ", " + blockZ);

        // only for a destination the user just picked
        if (!keepProgress && fly.autonavCloseMap.get() && mc.gui.screen() != null) mc.gui.setScreen(null);
    }

    // remember we got nowhere here so no plan on this trip ends in this spot again
    void rememberAutonavFailedSpot(double x, double z) {
        if (fly.flightAssistant.schematicNav) return;
        for (double[] spot : failedSpots) {
            if (Math.hypot(x - spot[0], z - spot[1]) < 4.0) return;
        }
        failedSpots.add(new double[]{x, z, STUCK_BAN_RADIUS});
        while (failedSpots.size() > MAX_FAILED_SPOTS) failedSpots.removeFirst();
    }

    void cancelAutonav() {
        boolean wasActive = fly.flightAssistant.autonavActive && !fly.flightAssistant.highwayNav;
        resetAutonavState();
        fly.flightHighway.releaseHighwayKeys();
        if (wasActive) fly.flightAssistant.assistantSay("map-cancelled", false, true, "Autonav cancelled", "You're back in control");
    }

    private void sampleAutonavSpeed(Vec3 pos) {
        long now = System.currentTimeMillis();
        double[] last = autonavSpeedSamples.peekLast();
        if (last != null && now - last[0] > AUTONAV_SPEED_GAP_MS) {
            autonavSpeedSamples.clear();
            autonavSpeedPath = 0;
            last = null;
        }
        if (last != null) autonavSpeedPath += Math.hypot(pos.x() - last[1], pos.z() - last[2]);
        autonavSpeedSamples.addLast(new double[]{now, pos.x(), pos.z()});

        while (autonavSpeedSamples.size() > 2 && now - autonavSpeedSamples.peekFirst()[0] > AUTONAV_SPEED_WINDOW_MS) {
            double[] dropped = autonavSpeedSamples.pollFirst();
            double[] next = autonavSpeedSamples.peekFirst();
            if (next == null) break;
            autonavSpeedPath -= Math.hypot(next[1] - dropped[1], next[2] - dropped[2]);
        }
    }

    // progress bar: flying to a destination?
    public boolean isAutonavProgressLive() {
        return fly.flightAssistant.autonavActive && fly.autonav.get() && !fly.flightAssistant.schematicNav && !fly.flightAssistant.highwayNav;
    }

    public double getAutonavProgress() {
        Player player = mc.player;
        if (!fly.flightAssistant.autonavActive || player == null) return 0;

        double arrival = fly.flightBase.navArrival();
        double remaining = Math.hypot(mapDestX - player.getX(), mapDestZ - player.getZ()) - arrival;
        if (remaining <= 0) return 1;
        double total = navStartDist - arrival;
        if (total <= 0) return 0;
        return Math.max(0, Math.min(1, 1 - remaining / total));
    }

    // progress bar: block column we're heading for as {x, z}, null if none
    public int[] getAutonavDestination() {
        if (!fly.flightAssistant.autonavActive || mc.player == null) return null;
        return new int[]{(int) Math.floor(mapDestX), (int) Math.floor(mapDestZ)};
    }

    // progress bar
    public double getAutonavEtaSeconds() {
        Player player = mc.player;
        if (!fly.flightAssistant.autonavActive || player == null) return -1;

        double remaining = Math.hypot(mapDestX - player.getX(), mapDestZ - player.getZ()) - fly.flightBase.navArrival();
        if (remaining <= 0) return 0;

        double[] first = autonavSpeedSamples.peekFirst(), last = autonavSpeedSamples.peekLast();
        if (first == null || last == null || last[0] - first[0] < AUTONAV_SPEED_MIN_MS) return -1;
        double speed = autonavSpeedPath / ((last[0] - first[0]) / 1000.0);
        return speed < AUTONAV_ETA_MIN_SPEED ? -1 : remaining / speed;
    }

    // route line visual
    public boolean getAutonavRoute(List<Vec3> out) {
        out.clear();
        Player player = mc.player;
        if (!fly.flightBase.autonavOn() || player == null) return false;
        if (Math.hypot(mapDestX - player.getX(), mapDestZ - player.getZ()) <= fly.flightBase.navArrival()) return false;

        if (fly.flightAssistant.mapDetouring) {
            for (int i = mapRouteIndex + 1; i < routeNodes.size(); i++) out.add(routeNodes.get(i));
        }
        if (fly.flightAssistant.closestMode) return !out.isEmpty();
        if (fly.flightAssistant.highwayNav) {
            out.add(new Vec3(goalX, cruiseY, mapGoalZ));
            return true;
        }
        if (fly.flightAssistant.mapHighwayPhase != FlightAssistant.MAP_HIGHWAY_NONE) {
            double ux = fly.flightAssistant.mapHwyUx, uz = fly.flightAssistant.mapHwyUz;
            // joining: line goes via the join point
            if (fly.flightAssistant.mapHighwayPhase == FlightAssistant.HWY_JOINING) out.add(new Vec3(fly.flightAssistant.hwyEntryX, cruiseY, fly.flightAssistant.highwayEntryZ));

            // fly the highway until it stops pointing within 45 deg of the destination
            double exitAlong = (mapDestX * ux + mapDestZ * uz) - Math.abs(mapDestX * uz - mapDestZ * ux);
            Vec3 from = out.isEmpty() ? player.position() : out.getLast();
            if (exitAlong > from.x() * ux + from.z() * uz + 1.0) {
                out.add(new Vec3(ux * exitAlong, cruiseY, uz * exitAlong));
            }
        }
        // flying to a schematic block
        out.add(new Vec3(mapDestX, fly.flightAssistant.schematicNav ? fly.flightHighway.schematicStopY : cruiseY, mapDestZ));
        return true;
    }

    // visuals: schematic block Building Mode is flying to (or holding beside)
    public BlockPos getSchematicTargetBlock() {
        return fly.flightAssistant.schematicNav && fly.flightAssistant.autonavActive ? schematicTargetFlownTo : null;
    }

    // route line visual
    public boolean isAutonavRoutePending() {
        return fly.flightAssistant.autonavActive && fly.flightAssistant.mapDetouring && !fly.flightAssistant.mapNoRoute
            && (routeNodes.size() < 2 || mapRouteIndex >= routeNodes.size() - 1);
    }

    // route line visual
    public AutonavVisualState getAutonavVisualState() {
        Player player = mc.player;
        if (player == null || !player.isFallFlying()) return AutonavVisualState.NOT_GLIDING;
        if (fly.flightPhysics.avoidanceSteering) return AutonavVisualState.AVOIDING;
        if (fly.flightAssistant.mappingWaitingForChunks || fly.flightSurvey.unloadedChunkHold) return AutonavVisualState.WAITING_CHUNKS;
        if (fly.flightAssistant.mapDetouring && fly.flightAssistant.mapNoRoute) return AutonavVisualState.NO_ROUTE;
        if (isAutonavRoutePending() || awaitingPlanTicks > 0) return AutonavVisualState.SEARCHING;
        return AutonavVisualState.FLYING;
    }

    // reset speed ramp (and overdrive bookkeeping)
    void resetAutonavRamp() {
        fly.flightPhysics.zeroAcceleration();
        fly.flightPhysics.overdriveCarry = 0;
        fly.flightPhysics.overdriveSpent = false;
        fly.flightPhysics.bypassRamping = false;
    }

    void resetAutonavState() {
        failedSpots.clear();
        hwyLeftMask = 0;
        hwyDestAngle = Double.NaN;
        hwyTrail.clear();
        steadyY = Double.NaN;
        steadyLowerTicks = 0;
        hwyTravelAngle = Double.NaN;
        hwyTravelKey = -1;
        fly.flightAssistant.autonavActive = false;
        fly.flightAssistant.schematicNav = false;
        fly.flightAssistant.highwayNav = false;
        navStartDist = 0;
        autonavSpeedSamples.clear();
        autonavSpeedPath = 0;
        fly.flightAssistant.autonavDestX = 0;
        fly.flightAssistant.autonavDestZ = 0;
        mapDestX = 0;
        mapDestZ = 0;
        cruiseY = 0;
        resetMapRouteState();
    }

    // drops the route, any search still running and the stuck counters. destination stays
    void resetMapRouteState() {
        routeGeneration.incrementAndGet(); // any search still running was for the old situation
        mapRouteRequest = null;
        routeNodes.clear();
        mapRouteIndex = 0;
        ticksSinceRepath = 0;
        fly.flightAssistant.mapNoRoute = false;
        mapRouteEndsAtFrontier = false;
        mapCommit = AutonavPlanner.Commit.NONE;
        mapCommitIdleTicks = 0;
        mapRouteRank = AutonavPlanner.RANK_NONE;
        planForced = false;
        awaitingPlanTicks = 0;
        fly.flightAssistant.closestMode = false;
        mapNoRouteVerdicts = 0;
        fly.flightAssistant.mapHighwayPhase = FlightAssistant.MAP_HIGHWAY_NONE;
        mapHwyCooldown = 0;
        fly.flightAssistant.mapDetouring = false;
        clearStreak = 0;
        mapLastPos = null;
        stuckTicks = 0;
        movingTicks = 0;
        mapEscalation = 0;
    }

    void driveAutonav(Player player) {
        ClientLevel world = mc.level;
        if (world == null) {
            fly.flightHighway.releaseHighwayKeys();
            return;
        }

        fly.flightAssistant.assistantMarkActive();
        Vec3 pos = player.position();
        sampleAutonavSpeed(pos);
        double dx = mapDestX - pos.x(), dz = mapDestZ - pos.z();
        double distToDest = Math.hypot(dx, dz);
        // bar always measured from where the trip began
        if (navStartDist <= 0) navStartDist = distToDest;
        Vec3 destPoint = new Vec3(mapDestX, cruiseY, mapDestZ);

        // arrived, hold position till the user takes over
        if (distToDest <= fly.flightBase.navArrival()) {
            if (fly.flightAssistant.schematicNav) {
                resetAutonavRamp();
                if (fly.flightAssistant.schematicRestocking) {
                    fly.flightAssistant.assistantSay("schematic-restock-arrived", false, false, "Right by the shulker", "I'll hold us here so you can grab some blocks");
                } else {
                    fly.flightAssistant.assistantSay("schematic-arrived", false, false, "Right by the block", "I'll hold us here so you can place it");
                }
                fly.flightHighway.highwaySteerTarget = new Vec3(mapDestX, pos.y(), mapDestZ);
                fly.flightHighway.holdHighwayDrivingKeys();
                // route over, height is the user's again so no vertical hold
                fly.flightHighway.releaseVerticalKeys();
                return;
            }
            if (fly.flightAssistant.highwayNav) {
                resetAutonavRamp();
                fly.flightAssistant.assistantSay("centre", false, false, "We've reached the centre");
                fly.flightHighway.highwaySteerTarget = destPoint;
                fly.flightHighway.holdHighwayDrivingKeys();
                // route over, height is the user's again
                fly.flightHighway.releaseVerticalKeys();
                return;
            }
            if (fly.flightAvoidance.isMovementKeyPhysicallyPressed()) {
                cancelAutonav();
                return;
            }
            resetAutonavRamp();
            fly.flightAssistant.assistantSay("map-arrived", false, false, "We've arrived", "I'll hover here until you take over");
            fly.flightHighway.highwaySteerTarget = destPoint;
            fly.flightHighway.holdHighwayDrivingKeys();
            // route over, no vertical hold
            fly.flightHighway.releaseVerticalKeys();
            return;
        }

        // prioritise highways
        if (travellingHighwayDeadEnd(pos) | updateHighwayGoal(world, pos)) {
            finishAtHighwayDeadEnd();
            return;
        }
        double gdx = goalX - pos.x(), gdz = mapGoalZ - pos.z();
        double distToGoal = Math.max(Math.hypot(gdx, gdz), 1.0E-6);
        Vec3 goalPoint = new Vec3(goalX, cruiseY, mapGoalZ);

        // stuck detection like Autohighway's: barely moved for a while while trying to
        boolean waitingOnChunks = !world.getChunkSource().hasChunk(
            ((int) Math.floor(pos.x() + gdx / distToGoal * 6.0)) >> 4,
            ((int) Math.floor(pos.z() + gdz / distToGoal * 6.0)) >> 4);
        // standing still while a route is being worked out isn't stuck (for a while)
        boolean awaitingPlan = awaitingPlanTicks > 0 && awaitingPlanTicks <= MAP_AWAITING_PLAN_GRACE_TICKS;
        if (mapLastPos != null && !waitingOnChunks && !fly.flightAssistant.mappingWaitingForChunks && !awaitingPlan) {
            if (pos.distanceTo(mapLastPos) < FlightHighway.HIGHWAY_STUCK_MOVE_EPSILON) {
                stuckTicks++;
                movingTicks = 0;
            } else {
                stuckTicks = 0;
                movingTicks++;
                if (movingTicks >= 60) mapEscalation = 0;
            }
        } else if (waitingOnChunks || awaitingPlan) {
            stuckTicks = 0;
        }
        mapLastPos = pos;
        if (stuckTicks >= Math.round(MAP_STUCK_TIMEOUT_SECONDS * 20)) {
            stuckTicks = 0;
            // can't even reach the closest point, this is as close as it gets
            if (fly.flightAssistant.closestMode) {
                finishAtClosest();
                return;
            }
            mapEscalation = Math.min(mapEscalation + 1, 4);
            if (mapCommit.active) mapCommit = mapCommit.withBan(pos.x(), pos.z(), STUCK_BAN_RADIUS);
            rememberAutonavFailedSpot(pos.x(), pos.z());
            // not getting anywhere so the straight line isn't really clear
            fly.flightAssistant.mapDetouring = true;
            clearStreak = 0;
            clearMapRoute();
            if (mapEscalation == 1) {
                fly.flightAssistant.assistantSay("map-stuck1", true, false, "We're a lil' stuck", "I'll try and get us out");
            } else {
                fly.flightAssistant.assistantSay("map-stuck2", true, false, "Still stuck", "Lemme give us a bit more room to manoeuvre");
            }
        }

        // straight line clear, as far as chunks are loaded?
        double lineRange = Math.min(distToGoal, Math.max(96, Math.min(400, fly.horizontalSpeed.get() * 32)));
        double dirX = gdx / distToGoal, dirZ = gdz / distToGoal;
        // last stretch to a schematic block climbs/drops to the hover height
        double lineEndY = fly.flightAssistant.schematicNav && !fly.flightAssistant.mapDetouring && distToGoal <= SCHEM_FINAL_APPROACH ? fly.flightHighway.schematicStopY : Double.NaN;
        double blockedAt = straightBlockedAt(world, player, pos, dirX, dirZ, lineRange, lineEndY);
        // inside blocks, or in a fluid we avoid
        boolean inHazard = fly.flightHighway.highestBlockingY(world, fly.flightHighway.highwayHitboxBox(player, pos.x(), pos.y(), pos.z(), FlightHighway.HWY_TRUE_MARGIN), null) != Integer.MIN_VALUE
            || fly.flightHighway.touchesAvoidedFluid(world, player, pos.x(), pos.y(), pos.z(), true)
            || fly.flightHighway.touchesAvoidedFluid(world, player, pos.x(), pos.y(), pos.z(), false);
        boolean straightClear = blockedAt < 0 && !inHazard;
        clearStreak = straightClear ? clearStreak + 1 : 0;

        // detour commitment outlives a short stretch of open line
        mapCommitIdleTicks = fly.flightAssistant.mapDetouring ? 0 : mapCommitIdleTicks + 1;
        if (mapCommitIdleTicks >= COMMIT_IDLE_RESET_TICKS) mapCommit = AutonavPlanner.Commit.NONE;

        if (!fly.flightAssistant.mapDetouring && !straightClear) {
            fly.flightAssistant.mapDetouring = true;
            clearMapRoute();
            ticksSinceRepath = Integer.MAX_VALUE / 2; // plan straight away
        } else if (fly.flightAssistant.mapDetouring && stuckTicks == 0
            && clearStreak >= (mapEscalation > 0 ? MAP_STRAIGHT_CONF_TICKS_AFTER_STUCK : STRAIGHT_CONF_TICKS)) {
            fly.flightAssistant.mapDetouring = false;
            cruiseY = Math.max(world.getMinY() + 2, Math.min(fly.flightBase.flightCeiling(), pos.y()));
            clearMapRoute();
            goalPoint = new Vec3(goalX, cruiseY, mapGoalZ);
        }

        Vec3 target = null;
        boolean awaitingRoute = false;
        if (fly.flightAssistant.mapDetouring) {
            applyMapRouteResult();
            ticksSinceRepath++;
            boolean routeLeft = routeNodes.size() >= 2 && mapRouteIndex < routeNodes.size() - 1;
            int interval = REPATH_INTERVAL_TICKS;
            // long unspent route doesn't need redoing every cadence
            boolean routeHealthy = routeLeft && routeNodes.size() - 1 - mapRouteIndex >= 8 && mapEscalation == 0;
            // route ending at the edge of loaded world goes stale once chunks beyond load, redo then
            boolean endLoaded = routeLeft && mapRouteEndsAtFrontier && routeEndHasLoaded(world, player, pos);
            boolean due = endLoaded || ticksSinceRepath >= (routeHealthy ? interval * 3 : interval);
            // route end has loaded, route is out of date
            if (endLoaded) planForced = true;
            // head for the closest point found
            if (!fly.flightAssistant.closestMode && ((!routeLeft && !fly.flightAssistant.mapNoRoute) || due)) submitMapPlan(world, player, pos);

            if (routeNodes.size() >= 2) {
                advanceMapRouteIndex(pos);
                if (fly.flightAssistant.closestMode && (mapRouteIndex >= routeNodes.size() - 1
                    || pos.distanceTo(routeNodes.getLast()) <= MAP_CLOSEST_ARRIVE_DIST)) {
                    finishAtClosest();
                    return;
                }
                target = pickMapWaypoint(player, world, pos);
            }
            if (target == null && fly.flightAssistant.mapNoRoute) target = pos; // sealed in: hold still rather than push at a wall
            if (target == null) {
                // no route yet (search running, or last one used up)
                awaitingRoute = true;
                target = approachTarget(pos, dirX, dirZ, blockedAt);
            }
        }
        awaitingPlanTicks = awaitingRoute ? awaitingPlanTicks + 1 : 0;
        if (target == null) target = goalPoint;

        // near lava with no route (or going nowhere): get out and away first
        Vec3 lavaPush = lavaEdgePush(world, player, pos, fly.flightAssistant.mapNoRoute || awaitingRoute);
        if (lavaPush != null) target = lavaPush;

        if (fly.flightAssistant.schematicNav && !fly.flightAssistant.mapDetouring && distToGoal <= SCHEM_FINAL_APPROACH) {
            cruiseY = fly.flightHighway.schematicStopY;
            target = new Vec3(target.x(), fly.flightHighway.schematicStopY, target.z());
        }
        if (fly.flightAssistant.schematicNav && !fly.flightAssistant.mapNoRoute) {
            target = liftSchematicApproach(world, player, pos, target);
        }

        // schematic hover spots need their exact height, everything else gets it steadied
        if (!fly.flightAssistant.schematicNav) {
            double y = steadyTargetY(target.y());
            if (y != target.y()) target = new Vec3(target.x(), y, target.z());
        } else {
            steadyY = Double.NaN;
        }

        fly.flightAssistant.updateAutonavAssistant();

        fly.flightHighway.highwaySteerTarget = target;
        fly.flightHighway.holdHighwayDrivingKeys();
        fly.flightHighway.applyHighwayVerticalHold(player, target.y());
    }

    // raise flying height on the way to a schematic hover spot so we stay above
    // SCHEM_APPROACH_CLEARANCE, never asks for more than the air above allows
    private Vec3 liftSchematicApproach(ClientLevel world, Player player, Vec3 pos, Vec3 target) {
        double dx = target.x() - pos.x(), dz = target.z() - pos.z();
        double len = Math.hypot(dx, dz);
        if (len < 1.0E-3) {
            // straight up/down, look towards the spot instead
            dx = mapDestX - pos.x();
            dz = mapDestZ - pos.z();
            len = Math.hypot(dx, dz);
            if (len < 1.0E-3) return target;
        }
        dx /= len;
        dz /= len;

        double scan = SCHEM_APPROACH_CLEARANCE + 1.0;
        double floorY = Double.NEGATIVE_INFINITY;
        double reach = Math.min(SCHEM_APPROACH_LOOKAHEAD, len);
        // skip the ground right under the player, measuring it pins height where it already is
        // and paused every level stretch going down a slope. only ground we're about to cross counts
        for (double along = Math.min(SCHEM_APPROACH_STEP, len); along <= reach + 1.0E-6; along += SCHEM_APPROACH_STEP) {
            double sx = pos.x() + dx * along, sz = pos.z() + dz * along;
            // ground under this point: from player height down, or a bit higher if a rise is in the way
            Vec3 from = null;
            for (int up = 0; up <= 4; up++) {
                Vec3 p = new Vec3(sx, pos.y() + up, sz);
                if (fly.flightHighway.highwayPointFree(world, player, p, FlightHighway.HWY_TRUE_MARGIN)) {
                    from = p;
                    break;
                }
            }
            if (from == null) continue; // a wall: the route's business, not the height's

            double drop = fly.flightHighway.groundDistance(world, player, from, scan);
            if (drop >= scan) continue; // nothing close under it
            floorY = Math.max(floorY, from.y() - drop + SCHEM_APPROACH_CLEARANCE);
        }

        if (floorY <= target.y()) return target;

        int rise = (int) Math.ceil(floorY - pos.y());
        double room = rise <= 0 ? 0 : fly.flightHighway.airAbove(world, player, pos, rise);
        double liftedY = Math.min(floorY, pos.y() + room);
        return liftedY > target.y() ? new Vec3(target.x(), liftedY, target.z()) : target;
    }

    // point up and away from the lava we're bordering, null if not needed
    private Vec3 lavaEdgePush(ClientLevel world, Player player, Vec3 pos, boolean noRoute) {
        if (!fly.avoidLava.get()) return null;
        if (!noRoute && stuckTicks < LAVA_PUSH_STUCK_TICKS) return null;
        if (fly.flightHighway.clearOfLava(world, player, pos.x(), pos.y(), pos.z(), LAVA_PUSH_MARGIN)) return null;

        Vec3 away = fly.flightHighway.lavaAwayVector(world, pos);
        if (away == null) return null;
        double y = Math.max(pos.y(), Math.min(fly.flightBase.flightCeiling(), pos.y() + 2.0));
        Vec3 up = new Vec3(pos.x(), y, pos.z());
        if (away.lengthSqr() < 1.0E-6) return up;

        Vec3 out = new Vec3(pos.x() + away.x() * LAVA_PUSH_DISTANCE, y, pos.z() + away.z() * LAVA_PUSH_DISTANCE);
        return fly.flightHighway.highwayLineBlocked(world, player, pos, out) ? up : out;
    }

    // sets the point flown to this tick (goalX/Z), true when the trip has to stop because the highway
    // has no way off it (see highwayDeadEnd)
    private boolean updateHighwayGoal(ClientLevel world, Vec3 pos) {
        goalX = mapDestX;
        mapGoalZ = mapDestZ;
        goalRadius = fly.flightBase.navArrival();

        // autohighway is always on its highway, target is on it
        if (fly.flightAssistant.highwayNav) {
            updateAutohighwayGoal(pos);
            return false;
        }

        // schematic block never far enough for a highway to be worth it
        if (fly.flightAssistant.schematicNav || !fly.prioritiseHighways.get()) {
            if (fly.flightAssistant.mapHighwayPhase != FlightAssistant.MAP_HIGHWAY_NONE) endHighway(0);
            hwyDestAngle = Double.NaN;
            return false;
        }
        if (mapHwyCooldown > 0) mapHwyCooldown--;

        if (fly.flightAssistant.mapHighwayPhase == FlightAssistant.MAP_HIGHWAY_NONE) {
            hwyDestAngle = Double.NaN;
            if (mapHwyCooldown > 0) return false;
            if (!chooseHighway(world, pos)) {
                mapHwyCooldown = HIGHWAY_CHECK_TICKS;
                return false;
            }
        }

        double ux = fly.flightAssistant.mapHwyUx, uz = fly.flightAssistant.mapHwyUz;
        double along = pos.x() * ux + pos.z() * uz;
        double footX = ux * along, footZ = uz * along;
        double lateral = Math.hypot(pos.x() - footX, pos.z() - footZ);

        // destination square on to the highway while following it: no exit was found, stop
        if (highwayDeadEnd(pos, ux, uz)) return true;

        // leave the highway once it stops pointing within 45 deg of the destination
        // while following, only when the way towards the destination is loaded: unloaded chunks read as
        // a clear straight line, which led back into the highway and round again. otherwise carry on
        // along it until highwayDeadEnd() stops us at the perpendicular
        if (highwayUsable(ux, uz, footX, footZ) < 0
            && (fly.flightAssistant.mapHighwayPhase != FlightAssistant.HIGHWAY_FOLLOWING || exitTowardsDestLoaded(world, pos))) {
            // highway now runs perpendicular to the destination, leave and use Autonav's own route (a highway only being joined isn't marked as left)
            boolean wasFollowing = fly.flightAssistant.mapHighwayPhase == FlightAssistant.HIGHWAY_FOLLOWING;
            endHighway(MAP_HWY_COOLDOWN_TICKS);
            if (wasFollowing && mapHwyAxis >= 0) hwyLeftMask |= 1 << mapHwyAxis;
            hwyDestAngle = Double.NaN;
            return false;
        }
        if (fly.flightAssistant.mapHighwayPhase == FlightAssistant.HWY_JOINING && lateral <= HWY_JOIN_DIST) {
            fly.flightAssistant.mapHighwayPhase = FlightAssistant.HIGHWAY_FOLLOWING;
            resetHighwayRoute();
        }

        goalRadius = HWY_GOAL_RADIUS;
        if (fly.flightAssistant.mapHighwayPhase == FlightAssistant.HIGHWAY_FOLLOWING) {
            if (!hwyGoalSet || hwyGoalAlong - along < HWY_LOOKAHEAD / 2) {
                hwyGoalAlong = along + HWY_LOOKAHEAD;
                hwyGoalSet = true;
            }
            goalX = ux * hwyGoalAlong;
            mapGoalZ = uz * hwyGoalAlong;
        } else {
            goalX = fly.flightAssistant.hwyEntryX;
            mapGoalZ = fly.flightAssistant.highwayEntryZ;
        }
        return false;
    }

    // The height we aim for follows whichever waypoint is picked this tick, and which one that is can
    // flip from tick to tick (farthest clear node, replans), each flip being a climb or dive command.
    // Climbs follow straight away, since a block ahead can need them. A lower target is only taken
    // once it has stayed lower for STEADY_DESCENT_CONFIRM_TICKS, so a target flicking between heights
    // settles on the higher one instead of bobbing.
    private double steadyTargetY(double rawY) {
        if (Double.isNaN(steadyY) || rawY >= steadyY - STEADY_FOLLOW_BAND) {
            steadyY = rawY;
            steadyLowerTicks = 0;
        } else if (++steadyLowerTicks >= STEADY_DESCENT_CONFIRM_TICKS) {
            steadyY = rawY;
            steadyLowerTicks = 0;
        }
        return steadyY;
    }

    // The phase above only knows what Autonav's highway logic thinks. This goes by how we are really
    // flying: moving along one of the four highway lines (within a few degrees, close to the line) for
    // a few ticks, with the destination 89-91 deg off that heading. Catches the case where routing
    // along the edge of the loaded area keeps us on the highway without it ever being "followed".
    private boolean travellingHighwayDeadEnd(Vec3 pos) {
        hwyTrail.addLast(new double[]{pos.x(), pos.z()});
        while (hwyTrail.size() > HWY_TRAVEL_TICKS + 1) hwyTrail.removeFirst();

        if (fly.flightAssistant.schematicNav || fly.flightAssistant.highwayNav || !fly.prioritiseHighways.get()
            || hwyTrail.size() <= HWY_TRAVEL_TICKS) {
            hwyTravelAngle = Double.NaN;
            hwyTravelKey = -1;
            return false;
        }

        double[] old = hwyTrail.peekFirst();
        double mx = pos.x() - old[0], mz = pos.z() - old[1];
        double moved = Math.hypot(mx, mz);
        double rx = mapDestX - pos.x(), rz = mapDestZ - pos.z();
        double len = Math.hypot(rx, rz);
        if (moved < HWY_TRAVEL_MIN_MOVE || len < 1.0E-6) {
            hwyTravelAngle = Double.NaN;
            hwyTravelKey = -1;
            return false;
        }

        // which highway line, if any, are we travelling along
        int key = -1;
        double ax = 0, az = 0;
        for (int i = 0; i < MAP_HIGHWAY_DIRECTIONS.length; i++) {
            double ux = MAP_HIGHWAY_DIRECTIONS[i][0], uz = MAP_HIGHWAY_DIRECTIONS[i][1];
            double n = Math.hypot(ux, uz);
            ux /= n;
            uz /= n;
            double cos = (mx * ux + mz * uz) / moved;
            if (Math.toDegrees(Math.acos(Math.max(-1.0, Math.min(1.0, cos)))) > HWY_TRAVEL_MAX_OFF_AXIS) continue;
            double along = pos.x() * ux + pos.z() * uz;
            if (Math.hypot(pos.x() - ux * along, pos.z() - uz * along) > HWY_TRAVEL_MAX_LATERAL) continue;
            key = i;
            ax = ux;
            az = uz;
            break;
        }
        if (key < 0) {
            hwyTravelAngle = Double.NaN;
            hwyTravelKey = -1;
            return false;
        }

        double cos = Math.max(-1.0, Math.min(1.0, (rx * ax + rz * az) / len));
        double angle = Math.toDegrees(Math.acos(cos));
        double last = key == hwyTravelKey ? hwyTravelAngle : Double.NaN;
        hwyTravelKey = key;
        hwyTravelAngle = angle;

        if (angle >= HWY_DEADEND_MIN_ANGLE && angle <= HWY_DEADEND_MAX_ANGLE) return true;
        return !Double.isNaN(last) && last < HWY_DEADEND_MIN_ANGLE && angle > HWY_DEADEND_MAX_ANGLE;
    }

    private static final double HWY_EXIT_LOOKAHEAD = 48.0;

    // chunks loaded along the line to the destination for HWY_EXIT_LOOKAHEAD blocks (or all the way there)
    private boolean exitTowardsDestLoaded(ClientLevel world, Vec3 pos) {
        double dx = mapDestX - pos.x(), dz = mapDestZ - pos.z();
        double len = Math.hypot(dx, dz);
        if (len < 1.0E-6) return true;
        double reach = Math.min(len, HWY_EXIT_LOOKAHEAD);
        for (double d = 8; ; d += 8) {
            double along = Math.min(d, reach);
            int cx = ((int) Math.floor(pos.x() + dx / len * along)) >> 4;
            int cz = ((int) Math.floor(pos.z() + dz / len * along)) >> 4;
            if (!world.getChunkSource().hasChunk(cx, cz)) return false;
            if (along >= reach) return true;
        }
    }

    // following a highway with the destination 89-91 deg off our heading along it. also counts
    // stepping straight over that window between two ticks, so a fast player can't skip it
    private boolean highwayDeadEnd(Vec3 pos, double ux, double uz) {
        if (fly.flightAssistant.mapHighwayPhase != FlightAssistant.HIGHWAY_FOLLOWING) {
            hwyDestAngle = Double.NaN;
            return false;
        }
        double rx = mapDestX - pos.x(), rz = mapDestZ - pos.z();
        double len = Math.hypot(rx, rz);
        double heading = Math.hypot(ux, uz);
        if (len < 1.0E-6 || heading < 1.0E-6) return false;

        double cos = Math.max(-1.0, Math.min(1.0, (rx * ux + rz * uz) / (len * heading)));
        double angle = Math.toDegrees(Math.acos(cos));
        double last = hwyDestAngle;
        hwyDestAngle = angle;

        if (angle >= HWY_DEADEND_MIN_ANGLE && angle <= HWY_DEADEND_MAX_ANGLE) return true;
        return !Double.isNaN(last) && last < HWY_DEADEND_MIN_ANGLE && angle > HWY_DEADEND_MAX_ANGLE;
    }

    // end the trip: the highway can't be left towards the destination and no way off it was found
    private void finishAtHighwayDeadEnd() {
        int x = fly.flightAssistant.autonavDestX, z = fly.flightAssistant.autonavDestZ;
        resetAutonavState();
        fly.flightHighway.releaseHighwayKeys();
        fly.flightAssistant.assistantMarkActive();
        fly.flightAssistant.assistantSay("map-highway-deadend-" + x + "," + z, true, true,
            "I'm sorry, I couldn't find a way off this highway",
            "You'll need to make a path off it yourself so we can get to " + x + ", " + z);
    }

    private void updateAutohighwayGoal(Vec3 pos) {
        // replan can end the highway phase, pick it up again from where we are
        if (fly.flightAssistant.mapHighwayPhase == FlightAssistant.MAP_HIGHWAY_NONE) joinHighway(pos);
        if (fly.flightAssistant.mapHighwayPhase == FlightAssistant.MAP_HIGHWAY_NONE) return;

        double ux = fly.flightAssistant.mapHwyUx, uz = fly.flightAssistant.mapHwyUz;
        double along = pos.x() * ux + pos.z() * uz;
        double lateral = Math.hypot(pos.x() - ux * along, pos.z() - uz * along);

        if (fly.flightAssistant.mapHighwayPhase == FlightAssistant.HWY_JOINING && lateral <= HWY_JOIN_DIST) {
            fly.flightAssistant.mapHighwayPhase = FlightAssistant.HIGHWAY_FOLLOWING;
            resetHighwayRoute();
        }

        goalRadius = HWY_GOAL_RADIUS;
        if (fly.flightAssistant.mapHighwayPhase == FlightAssistant.HIGHWAY_FOLLOWING) {
            if (!hwyGoalSet || hwyGoalAlong - along < HWY_LOOKAHEAD / 2) {
                double ahead = along + HWY_LOOKAHEAD;
                hwyGoalAlong = fly.highwayDirection.get() == HighwayDirection.TowardsCentre ? Math.min(ahead, 0) : ahead;
                hwyGoalSet = true;
            }
            goalX = ux * hwyGoalAlong;
            mapGoalZ = uz * hwyGoalAlong;
        } else {
            goalX = fly.flightAssistant.hwyEntryX;
            mapGoalZ = fly.flightAssistant.highwayEntryZ;
        }
    }

    void joinHighway(Vec3 pos) {
        Vec3 axis = fly.flightAssistant.highwayAxis;
        if (axis == null) return;

        double ux = axis.x(), uz = axis.z();
        fly.flightAssistant.mapHwyUx = ux;
        fly.flightAssistant.mapHwyUz = uz;
        double along = pos.x() * ux + pos.z() * uz;
        double lateral = Math.hypot(pos.x() - ux * along, pos.z() - uz * along);

        if (lateral <= HWY_JOIN_DIST) {
            fly.flightAssistant.mapHighwayPhase = FlightAssistant.HIGHWAY_FOLLOWING;
        } else {
            double entryAlong = along + lateral + 8.0;
            if (fly.highwayDirection.get() == HighwayDirection.TowardsCentre) entryAlong = Math.min(entryAlong, 0);
            fly.flightAssistant.hwyEntryX = ux * entryAlong;
            fly.flightAssistant.highwayEntryZ = uz * entryAlong;
            fly.flightAssistant.mapHighwayPhase = FlightAssistant.HWY_JOINING;
        }
        resetHighwayRoute();
    }

    // how much further a highway goes, travelled in (ux, uz) from (fx, fz) on it
    private double highwayUsable(double ux, double uz, double fx, double fz) {
        double rx = mapDestX - fx, rz = mapDestZ - fz;
        double across = Math.abs(rx * uz - rz * ux);
        double along = rx * ux + rz * uz;
        return along - across;
    }

    private boolean chooseHighway(ClientLevel world, Vec3 pos) {
        double px = pos.x(), pz = pos.z();
        double distToDest = Math.hypot(mapDestX - px, mapDestZ - pz);

        int best = -1;
        double bestLateral = Double.MAX_VALUE;
        double bestFootX = 0, bestFootZ = 0;
        for (int i = 0; i < MAP_HIGHWAY_DIRECTIONS.length; i++) {
            double ux = MAP_HIGHWAY_DIRECTIONS[i][0], uz = MAP_HIGHWAY_DIRECTIONS[i][1];
            double along = px * ux + pz * uz;
            double footX = ux * along, footZ = uz * along;
            double lateral = Math.hypot(px - footX, pz - footZ);
            if ((hwyLeftMask & (1 << (i / 2))) != 0) continue;
            if (lateral >= distToDest || lateral >= bestLateral) continue;
            if (!world.getChunkSource().hasChunk(((int) Math.floor(footX)) >> 4, ((int) Math.floor(footZ)) >> 4)) continue;
            if (highwayUsable(ux, uz, footX, footZ) < HIGHWAY_MIN_FOLLOW) continue;
            best = i;
            bestLateral = lateral;
            bestFootX = footX;
            bestFootZ = footZ;
        }

        double ux, uz, footX, footZ;
        int axis;
        if (best >= 0) {
            axis = best / 2;
            ux = MAP_HIGHWAY_DIRECTIONS[best][0];
            uz = MAP_HIGHWAY_DIRECTIONS[best][1];
            footX = bestFootX;
            footZ = bestFootZ;
        } else {
            // of the four lines, the one nearest the destination
            int line = MAP_HIGHWAY_LINES[0];
            double nearest = Double.MAX_VALUE;
            for (int i : MAP_HIGHWAY_LINES) {
                if ((hwyLeftMask & (1 << (i / 2))) != 0) continue;
                double distance = Math.abs(mapDestX * MAP_HIGHWAY_DIRECTIONS[i][1] - mapDestZ * MAP_HIGHWAY_DIRECTIONS[i][0]);
                if (distance < nearest) {
                    nearest = distance;
                    line = i;
                }
            }
            if (nearest == Double.MAX_VALUE) return false;
            axis = line / 2;
            ux = MAP_HIGHWAY_DIRECTIONS[line][0];
            uz = MAP_HIGHWAY_DIRECTIONS[line][1];
            double along = px * ux + pz * uz;
            footX = ux * along;
            footZ = uz * along;
            // towards the destination
            if ((mapDestX - footX) * ux + (mapDestZ - footZ) * uz < 0) {
                ux = -ux;
                uz = -uz;
            }
            double lateral = Math.hypot(px - footX, pz - footZ);
            if (lateral >= distToDest || highwayUsable(ux, uz, footX, footZ) < HIGHWAY_MIN_FOLLOW) return false;
        }

        mapHwyAxis = axis;
        fly.flightAssistant.mapHwyUx = ux;
        fly.flightAssistant.mapHwyUz = uz;
        fly.flightAssistant.hwyEntryX = footX;
        fly.flightAssistant.highwayEntryZ = footZ;
        fly.flightAssistant.mapHighwayPhase = FlightAssistant.HWY_JOINING;
        resetHighwayRoute();
        return true;
    }

    void endHighway(int cooldownTicks) {
        fly.flightAssistant.mapHighwayPhase = FlightAssistant.MAP_HIGHWAY_NONE;
        mapHwyCooldown = cooldownTicks;
        resetHighwayRoute();
    }

    void resetHighwayRoute() {
        hwyGoalSet = false;
        clearMapRoute();
        fly.flightAssistant.mapDetouring = false;
        clearStreak = 0;
    }

    void clearMapRoute() {
        routeGeneration.incrementAndGet();
        mapRouteRequest = null;
        routeNodes.clear();
        mapRouteIndex = 0;
        fly.flightAssistant.mapNoRoute = false;
        mapRouteEndsAtFrontier = false;
        mapRouteRank = AutonavPlanner.RANK_NONE;
        planForced = false;
        fly.flightAssistant.closestMode = false;
        mapNoRouteVerdicts = 0;
    }

    private double straightBlockedAt(ClientLevel world, Player player, Vec3 from, double dirX, double dirZ, double range, double endY) {
        double reach = 0;
        for (double d = 4; ; d += 4) {
            double along = Math.min(d, range);
            int chunkX = ((int) Math.floor(from.x() + dirX * along)) >> 4;
            int chunkZ = ((int) Math.floor(from.z() + dirZ * along)) >> 4;
            if (!world.getChunkSource().hasChunk(chunkX, chunkZ)) break;
            reach = along;
            if (along >= range) break;
        }
        if (reach < 1.0) return -1;

        // level unless an end height was given
        double toY = Double.isNaN(endY) ? from.y() : from.y() + (endY - from.y()) * Math.min(1.0, reach / Math.max(range, 1.0E-6));
        Vec3 to = new Vec3(from.x() + dirX * reach, toY, from.z() + dirZ * reach);
        AABB startBox = fly.flightHighway.highwayHitboxBox(player, from.x(), from.y(), from.z(), FlightHighway.HWY_BLOCK_CLEARANCE);
        AABB trueStart = fly.flightHighway.highwayHitboxBox(player, from.x(), from.y(), from.z(), FlightHighway.HWY_TRUE_MARGIN);
        // line also needs a block of air under the player. includes the last stretch to a schematic
        // hover spot (endY given), except the very end over a spot resting on the ground and the
        // very start when leaving the ground
        boolean heightGiven = !Double.isNaN(endY);
        int groundNeeded = FlightHighway.AUTONAV_GROUND_CLEARANCE;
        boolean settlesOnGround = heightGiven && fly.flightHighway.schematicStopGap < groundNeeded;
        boolean leavesGround = heightGiven && fly.flightHighway.groundGap(world, player, from, groundNeeded) < groundNeeded;
        int steps = Math.max(1, (int) Math.ceil(reach / 0.5));
        for (int i = 1; i <= steps; i++) {
            double t = (double) i / steps;
            Vec3 point = new Vec3(from.x() + (to.x() - from.x()) * t, from.y() + (to.y() - from.y()) * t, from.z() + (to.z() - from.z()) * t);
            AABB box = fly.flightHighway.highwayHitboxBox(player, point.x(), point.y(), point.z(), FlightHighway.HWY_BLOCK_CLEARANCE);
            if (fly.flightHighway.highestBlockingY(world, box, startBox) != Integer.MIN_VALUE
                || fly.flightHighway.highestBlockingY(world, fly.flightHighway.highwayHitboxBox(player, point.x(), point.y(), point.z(), FlightHighway.HWY_TRUE_MARGIN), trueStart) != Integer.MIN_VALUE
                || fly.flightHighway.fluidNear(world, player, point, from)) {
                return reach * t;
            }
            // every other sample, ground doesn't change within a block and this runs every tick
            if ((i & 1) == 0 && fly.flightHighway.groundTooLow(world, player, point, groundNeeded)) {
                boolean settling = settlesOnGround
                    && Math.hypot(to.x() - point.x(), to.z() - point.z()) <= FlightHighway.LOW_START_EXIT_DIST;
                boolean leaving = leavesGround
                    && Math.hypot(point.x() - from.x(), point.z() - from.z()) <= FlightHighway.LOW_START_EXIT_DIST;
                if (!settling && !leaving) return reach * t;
            }
        }
        return -1;
    }

    // where to head while there's no route yet
    private Vec3 approachTarget(Vec3 pos, double dirX, double dirZ, double blockedAt) {
        if (blockedAt < 0) return pos;
        double go = blockedAt - OBSTACLE_STOP_DIST;
        if (go < 1.0) return pos;
        return new Vec3(pos.x() + dirX * go, cruiseY, pos.z() + dirZ * go);
    }

    // route's end cell no longer touches an unloaded chunk?
    private boolean routeEndHasLoaded(ClientLevel world, Player player, Vec3 pos) {
        if (routeNodes.isEmpty()) return false;
        Vec3 end = routeNodes.getLast();
        return !AutonavPlanner.isFrontier(new MapGrid(world, player, pos), (int) Math.floor(end.x()), (int) Math.floor(end.z()));
    }

    private static final class MapRouteRequest {
        final int generation;
        final ClientLevel world;
        final Player player;
        final Vec3 start;
        final double destX, destZ;
        final double arrivalRadius;
        final int escalation;
        final int maxNodes;
        final AutonavPlanner.Commit commit;
        // cell height the route must end at (schematic hover spot)
        double destY = Double.NaN;
        // real destination (not a highway point) and within render distance
        boolean destInRange;
        boolean noRoute;
        // route to the closest cell reached
        ArrayList<Vec3> closestNodes;
        volatile boolean done;
        AutonavPlanner.Status status;
        ArrayList<Vec3> nodes;
        // filled in by the worker, game thread judges the route with it
        AutonavPlanner.Commit newCommit;
        int rank = AutonavPlanner.RANK_NONE;
        double routeLength;
        double endDistance;

        MapRouteRequest(int generation, ClientLevel world, Player player, Vec3 start, double destX, double destZ,
                        double arrivalRadius, int escalation, int maxNodes, AutonavPlanner.Commit commit) {
            this.commit = commit;
            this.generation = generation;
            this.world = world;
            this.player = player;
            this.start = start;
            this.destX = destX;
            this.destZ = destZ;
            this.arrivalRadius = arrivalRadius;
            this.escalation = escalation;
            this.maxNodes = maxNodes;
        }
    }

    private void submitMapPlan(ClientLevel world, Player player, Vec3 pos) {
        ticksSinceRepath = 0;

        // still searching for the current situation, let it finish
        if (mapRouteRequest != null && !mapRouteRequest.done && mapRouteRequest.generation == routeGeneration.get()) return;

        if (mapRouteExecutor == null) {
            mapRouteExecutor = Executors.newSingleThreadExecutor(r -> {
                Thread thread = new Thread(r, "VolytraFly-MapPlanner");
                thread.setDaemon(true);
                thread.setPriority(Thread.NORM_PRIORITY - 1); // never compete with the render thread
                return thread;
            });
        }

        // reached the end of a last-resort route
        if (mapCommit.active && mapRouteRank >= AutonavPlanner.RANK_FALLBACK && !routeNodes.isEmpty()) {
            Vec3 end = routeNodes.getLast();
            if (Math.hypot(end.x() - pos.x(), end.z() - pos.z()) <= BAN_ARRIVAL_DIST) {
                mapCommit = mapCommit.withBan(end.x(), end.z(), BAN_RADIUS);
                mapRouteRank = AutonavPlanner.RANK_NONE;
                planForced = true;
            }
        }

        if (!fly.flightAssistant.schematicNav && !mapCommit.active && !failedSpots.isEmpty()) {
            mapCommit = AutonavPlanner.Commit.seeded(pos.x(), pos.z(), goalX, mapGoalZ, failedSpots);
        }

        // each stuck escalation doubles how much the search may look at
        int budget = SEARCH_NODES * (1 << Math.min(mapEscalation, 2));
        MapRouteRequest request = new MapRouteRequest(routeGeneration.get(), world, player, pos, goalX, mapGoalZ,
            goalRadius, mapEscalation, budget, mapCommit);
        if (fly.flightAssistant.schematicNav) request.destY = Math.floor(fly.flightHighway.schematicStopY);
        request.destInRange = destinationInRenderDistance(world, pos);
        mapRouteRequest = request;
        try {
            mapRouteExecutor.execute(() -> runMapPlan(request));
        } catch (RejectedExecutionException e) {
            mapRouteRequest = null;
        }
    }

    // background thread: plan the route, then straighten it
    private void runMapPlan(MapRouteRequest request) {
        try {
            AutonavPlanner.Grid grid = new MapGrid(request.world, request.player, request.start, request);
            int[] start = {(int) Math.floor(request.start.x()), (int) Math.floor(request.start.y()), (int) Math.floor(request.start.z())};

            // after getting stuck ask for extra room round every cell first
            AutonavPlanner.Result best = null;
            for (int clearance = request.escalation > 0 ? 1 : 0; clearance >= 0; clearance--) {
                if (request.generation != routeGeneration.get()) return;
                // extra-room pass gets half the budget when the normal one follows
                int passBudget = clearance > 0 ? Math.max(1, request.maxNodes / 2) : request.maxNodes;
                AutonavPlanner.Result result = AutonavPlanner.planCommitted(grid, start, request.destX, request.destZ, request.destY,
                    request.arrivalRadius, start[1], clearance, passBudget, request.commit);
                if (request.generation != routeGeneration.get()) return;
                boolean found = result.status == AutonavPlanner.Status.REACHED_DESTINATION
                    || result.status == AutonavPlanner.Status.REACHED_FRONTIER;
                if (best == null || found || (best.status == AutonavPlanner.Status.SEALED)) best = result;
                if (found) break;
            }
            // nothing to search from here
            int startCost = grid.escapeCost(start[0], start[1], start[2]);
            boolean inside = startCost == ESCAPE_SOLID_COST || startCost == ESCAPE_FLUID_COST
                || !fly.flightHighway.highwayPointFree(request.world, request.player, request.start, FlightHighway.HWY_TRUE_MARGIN);
            if (best.status == AutonavPlanner.Status.SEALED && inside) {
                AutonavPlanner.Result out = AutonavPlanner.escape(grid, start, ESCAPE_RADIUS, ESCAPE_MAX_NODES);
                if (out.status != AutonavPlanner.Status.SEALED) best = out;
            }
            // destination in sight so a route that only heads for the loaded-world edge isn't a way to it
            List<int[]> closestCells = null;
            if (request.destInRange && (best.status == AutonavPlanner.Status.REACHED_FRONTIER
                || best.status == AutonavPlanner.Status.BEST_EFFORT)) {
                AutonavPlanner.Grid loadedGrid = new MapGrid(request.world, request.player, request.start, request);
                AutonavPlanner.Result loaded = AutonavPlanner.closestReachable(loadedGrid, start, request.destX, request.destZ,
                    request.destY, request.arrivalRadius, start[1], 0, request.maxNodes);
                if (request.generation != routeGeneration.get()) return;
                if (loaded.status == AutonavPlanner.Status.REACHED_DESTINATION) {
                    best = loaded;
                } else {
                    request.noRoute = true;
                    closestCells = loaded.closest;
                }
            } else if (request.destInRange && best.status == AutonavPlanner.Status.SEALED) {
                request.noRoute = true;
            }
            request.status = best.status;
            request.newCommit = best.commit;
            request.rank = best.rank;
            if (best.status != AutonavPlanner.Status.SEALED) {
                // escape routes go through cells smoothing would call blocked
                List<int[]> cells = best.status == AutonavPlanner.Status.ESCAPING ? best.cells : AutonavPlanner.smooth(grid, best.cells, 64);
                ArrayList<Vec3> nodes = new ArrayList<>(cells.size());
                for (int[] cell : cells) nodes.add(new Vec3(cell[0] + 0.5, cell[1] + FlightHighway.HWY_NODE_HEIGHT, cell[2] + 0.5));
                // start where the player actually is, not the cell middle
                if (!nodes.isEmpty()) nodes.set(0, request.start);
                request.nodes = nodes;
                for (int i = 1; i < nodes.size(); i++) request.routeLength += nodes.get(i - 1).distanceTo(nodes.get(i));
                Vec3 last = nodes.getLast();
                request.endDistance = Math.hypot(request.destX - last.x(), request.destZ - last.z());
            }
            // closest point the search reached
            if (request.noRoute && closestCells != null && closestCells.size() >= 2) {
                List<int[]> cells = AutonavPlanner.smooth(grid, closestCells, 64);
                ArrayList<Vec3> nodes = new ArrayList<>(cells.size());
                for (int[] cell : cells) nodes.add(new Vec3(cell[0] + 0.5, cell[1] + FlightHighway.HWY_NODE_HEIGHT, cell[2] + 0.5));
                if (!nodes.isEmpty()) nodes.set(0, request.start);
                Vec3 end = nodes.getLast();
                double startDistance = Math.hypot(request.destX - request.start.x(), request.destZ - request.start.z());
                double endDistance = Math.hypot(request.destX - end.x(), request.destZ - end.z());
                // not worth the trip if we're already about as close as the search got
                if (nodes.size() >= 2 && endDistance < startDistance - MAP_CLOSEST_MIN_GAIN) request.closestNodes = nodes;
            }
        } catch (RuntimeException ignored) {
            // world can change under a background read
        } finally {
            request.done = true;
        }
    }

    private void applyMapRouteResult() {
        MapRouteRequest request = mapRouteRequest;
        if (request == null || !request.done) return;
        mapRouteRequest = null;
        if (request.generation != routeGeneration.get() || request.status == null) return;

        // destination in sight but no way to it
        if (request.destInRange && request.noRoute) {
            if (++mapNoRouteVerdicts >= NO_ROUTE_CONF_PLANS) {
                startClosestFinish(request);
                return;
            }
        } else {
            mapNoRouteVerdicts = 0;
        }

        if (request.status == AutonavPlanner.Status.SEALED) {
            routeNodes.clear();
            mapRouteIndex = 0;
            fly.flightAssistant.mapNoRoute = true;
            return;
        }
        if (request.nodes == null || request.nodes.size() < 2) return;

        // route commitment: a still-good route only gets replaced by a clearly better one
        boolean haveRoute = routeNodes.size() >= 2 && mapRouteIndex < routeNodes.size() - 1 && !fly.flightAssistant.mapNoRoute;
        boolean escaping = request.status == AutonavPlanner.Status.ESCAPING;
        if (haveRoute && !planForced && !escaping && mapEscalation == 0 && !isClearlyBetter(request)) return;

        planForced = false;
        fly.flightAssistant.mapNoRoute = false;
        routeNodes.clear();
        routeNodes.addAll(request.nodes);
        mapRouteIndex = 0;
        mapRouteEndsAtFrontier = request.status == AutonavPlanner.Status.REACHED_FRONTIER;
        mapRouteRank = request.rank;
        if (request.newCommit != null && request.newCommit.active) mapCommit = request.newCommit;
    }

    private boolean destinationInRenderDistance(ClientLevel world, Vec3 pos) {
        if (fly.flightAssistant.schematicNav || fly.flightAssistant.highwayNav || fly.flightAssistant.mapHighwayPhase != FlightAssistant.MAP_HIGHWAY_NONE) return false;
        int destChunkX = ((int) Math.floor(mapDestX)) >> 4, destChunkZ = ((int) Math.floor(mapDestZ)) >> 4;
        int playerChunkX = ((int) Math.floor(pos.x())) >> 4, playerChunkZ = ((int) Math.floor(pos.z())) >> 4;
        int distance = Math.max(Math.abs(destChunkX - playerChunkX), Math.abs(destChunkZ - playerChunkZ));
        return distance <= mc.options.renderDistance().get() && world.getChunkSource().hasChunk(destChunkX, destChunkZ);
    }

    private void startClosestFinish(MapRouteRequest request) {
        routeGeneration.incrementAndGet();
        mapRouteRequest = null;
        mapNoRouteVerdicts = 0;
        if (request.closestNodes == null) {
            finishAtClosest();
            return;
        }
        routeNodes.clear();
        routeNodes.addAll(request.closestNodes);
        mapRouteIndex = 0;
        fly.flightAssistant.mapNoRoute = false;
        mapRouteEndsAtFrontier = false;
        mapRouteRank = AutonavPlanner.RANK_BEST_EFFORT;
        planForced = false;
        stuckTicks = 0;
        fly.flightAssistant.mapDetouring = true;
        fly.flightAssistant.closestMode = true;
    }

    // end trip at the closest point we could reach and say so
    private void finishAtClosest() {
        int x = fly.flightAssistant.autonavDestX, z = fly.flightAssistant.autonavDestZ;
        resetAutonavState();
        fly.flightHighway.releaseHighwayKeys();
        fly.flightAssistant.assistantMarkActive();
        fly.flightAssistant.assistantSay("map-closest-end-" + x + "," + z, true, true,
            "I couldn't find a route to " + x + ", " + z, "This is as close as I could get");
    }

    // does a finished plan beat the current route enough to switch
    private boolean isClearlyBetter(MapRouteRequest request) {
        if (request.rank < mapRouteRank) return true;
        if (request.rank > mapRouteRank) return false;

        double left = 0;
        for (int i = Math.max(mapRouteIndex, 0); i < routeNodes.size() - 1; i++) {
            left += routeNodes.get(i).distanceTo(routeNodes.get(i + 1));
        }
        Vec3 end = routeNodes.getLast();
        double currentTotal = left + Math.hypot(request.destX - end.x(), request.destZ - end.z());
        double newTotal = request.routeLength + request.endDistance;
        return newTotal < currentTotal - Math.max(ROUTE_REPLACE_MIN_GAIN, currentTotal * MAP_ROUTE_REPLACE_FRACTION);
    }

    private void advanceMapRouteIndex(Vec3 pos) {
        int last = routeNodes.size() - 1;
        while (mapRouteIndex < last) {
            Vec3 cur = routeNodes.get(mapRouteIndex);
            Vec3 seg = routeNodes.get(mapRouteIndex + 1).subtract(cur);
            double len2 = seg.lengthSqr();
            if (len2 < 1.0E-6 || pos.subtract(cur).dot(seg) / len2 >= 1.0) mapRouteIndex++;
            else break;
        }
    }

    private Vec3 pickMapWaypoint(Player player, ClientLevel world, Vec3 pos) {
        int first = mapRouteIndex + 1;
        if (first >= routeNodes.size()) return null;
        int last = Math.min(routeNodes.size() - 1, mapRouteIndex + FlightHighway.HWY_MAX_LOOKAHEAD_NODES);

        AABB startBox = fly.flightHighway.highwayHitboxBox(player, pos.x(), pos.y(), pos.z(), FlightHighway.HWY_BLOCK_CLEARANCE);
        for (int k = last; k > first; k--) {
            Vec3 candidate = routeNodes.get(k);
            if (fly.flightHighway.highwayRouteClear(world, player, pos, candidate, startBox)) return candidate;
        }
        Vec3 next = routeNodes.get(first);
        if (!fly.flightHighway.highwayLineBlocked(world, player, pos, next)) return next;

        // can't even fly straight to the next node from here
        Vec3 cur = routeNodes.get(mapRouteIndex);
        Vec3 seg = next.subtract(cur);
        double len2 = seg.lengthSqr();
        if (len2 > 1.0E-6) {
            double t = Math.max(0.0, Math.min(1.0, pos.subtract(cur).dot(seg) / len2));
            Vec3 rejoin = cur.add(seg.scale(t));
            if (rejoin.distanceToSqr(pos) > 0.25 && !fly.flightHighway.highwayLineBlocked(world, player, pos, rejoin)) return rejoin;
        }

        // neither is clear, route is out of date
        planForced = true;
        ticksSinceRepath = Integer.MAX_VALUE / 2;
        return next;
    }

    // planner's view of the world: hitbox vs blocks, and which chunks are loaded
    final class MapGrid implements AutonavPlanner.Grid {
        private final ClientLevel world;
        private final Player player;
        private final Vec3 start;
        // plan this grid is for, if any (schematic hover spot search has none)
        private final MapRouteRequest request;
        private final long deadlineNanos;

        MapGrid(ClientLevel world, Player player, Vec3 start) {
            this(world, player, start, null);
        }

        MapGrid(ClientLevel world, Player player, Vec3 start, MapRouteRequest request) {
            this.world = world;
            this.player = player;
            this.start = start;
            this.request = request;
            this.deadlineNanos = System.nanoTime() + PLAN_TIME_LIMIT_NANOS;
        }

        @Override
        public boolean cancelled() {
            return request != null && request.generation != routeGeneration.get();
        }

        @Override
        public boolean outOfTime() {
            return request != null && System.nanoTime() > deadlineNanos;
        }

        @Override
        public boolean isChunkUnloaded(int chunkX, int chunkZ) {
            return !world.getChunkSource().hasChunk(chunkX, chunkZ);
        }

        @Override
        public boolean isPassable(int x, int y, int z, int clearance) {
            if (isChunkUnloaded(x >> 4, z >> 4)) return false;
            // a bit under the clearance the movement guard enforces
            double margin = clearance > 0 ? FAT_MARGIN : FlightHighway.HWY_BLOCK_CLEARANCE - 1.0E-4;
            Vec3 point = new Vec3(x + 0.5, y + FlightHighway.HWY_NODE_HEIGHT, z + 0.5);
            return fly.flightHighway.highwayPointFree(world, player, point, margin) && !fly.flightHighway.fluidNear(world, player, point, start);
        }

        @Override
        public boolean lineClear(int x0, int y0, int z0, int x1, int y1, int z1) {
            Vec3 from = new Vec3(x0 + 0.5, y0 + FlightHighway.HWY_NODE_HEIGHT, z0 + 0.5);
            Vec3 to = new Vec3(x1 + 0.5, y1 + FlightHighway.HWY_NODE_HEIGHT, z1 + 0.5);
            AABB startBox = fly.flightHighway.highwayHitboxBox(player, from.x(), from.y(), from.z(), FlightHighway.HWY_BLOCK_CLEARANCE);
            return fly.flightHighway.highwayRouteClear(world, player, from, to, startBox);
        }

        @Override
        public int escapeCost(int x, int y, int z) {
            if (isChunkUnloaded(x >> 4, z >> 4)) return -1;
            Vec3 point = new Vec3(x + 0.5, y + FlightHighway.HWY_NODE_HEIGHT, z + 0.5);
            if (!fly.flightHighway.highwayPointFree(world, player, point, FlightHighway.HWY_BLOCK_CLEARANCE - 1.0E-4)) {
                // overlapping a block = inside it
                return fly.flightHighway.highwayPointFree(world, player, point, FlightHighway.HWY_TRUE_MARGIN) ? MAP_ESCAPE_TIGHT_COST : ESCAPE_SOLID_COST;
            }
            if (fly.flightHighway.fluidNear(world, player, point, null)) return ESCAPE_FLUID_COST;
            return 0;
        }

        @Override
        public int groundDeficit(int x, int y, int z) {
            int wanted = FlightHighway.AUTONAV_GROUND_CLEARANCE;
            Vec3 point = new Vec3(x + 0.5, y + FlightHighway.HWY_NODE_HEIGHT, z + 0.5);
            int deficit = wanted - fly.flightHighway.groundGap(world, player, point, wanted);
            // in/at the mouth of a passage with no room to climb: 1-high way through is flown low so it's free
            if (deficit > 0 && fly.flightHighway.climbBlockedNear(world, player, point)) return 0;
            return deficit;
        }

        @Override
        public int minY() {
            return world.getMinY() + 1;
        }

        @Override
        public int maxY() {
            int startY = (int) Math.floor(start.y());
            // max-height limit on: that's the ceiling (never below route start)
            if (fly.limitMaxHeight.get()) return Math.max(fly.flightBase.flightCeilingBlock(), startY);
            // limit off: build limit, unless already at/above it, then the open air up there
            int top = world.getMinY() + world.getHeight() - 3;
            return startY >= top ? startY + ABOVE_LIMIT_ROOM : top;
        }
    }
}
