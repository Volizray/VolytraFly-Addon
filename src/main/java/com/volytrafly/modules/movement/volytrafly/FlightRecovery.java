/*
 * This file is part of the Meteor Client distribution (https://github.com/MeteorDevelopment/meteor-client).
 * Copyright (c) Meteor Development.
 */

package com.volytrafly.modules.movement.volytrafly;

import static meteordevelopment.meteorclient.MeteorClient.mc;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.protocol.game.ServerboundPlayerCommandPacket;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.ShulkerBoxMenu;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;

// unstick escalation, relaunch after accidental landings, elytra swaps
final class FlightRecovery {
    private final VolytraFly fly;

    FlightRecovery(VolytraFly fly) {
        this.fly = fly;
    }

    // ticks left where a freshly swapped elytra still needs reopening mid-air
    int reglideTicksLeft;
    int avoidanceRelaunchTicks;
    private static final int AVOIDANCE_RELAUNCH_WINDOW = 60;
    int relaunchCooldown;
    int relaunchPause;
    int relaunchAttempts;
    int relaunchGlidingTicks;
    Vec3 unstickAnchor;
    private int unstickWindowTicks;
    private static final double UNSTICK_RADIUS = 16.0;      // blocks, must get further than this from one spot
    private static final int UNSTICK_WINDOW_TICKS = 60;     // ...within this long
    private static final int UNSTICK_SLOW_TICKS = 80;       // loop detected, stay slow this long
    private static final int UNSTICK_REPLAN_WINDOW_TICKS = UNSTICK_WINDOW_TICKS * 2;
    Vec3 unstickReplanAnchor;
    int unstickReplanTicks;
    private static final int UNSTICK_RESTART_WINDOW_TICKS = UNSTICK_WINDOW_TICKS * 3;
    Vec3 unstickRestartAnchor;
    int unstickRestartTicks;

    // schematic targeting just stands down
    private static final int SCHEM_TAKEOVER_TICKS = 10;
    private int schematicWalkTicks;

    // lava: swim out, walk away from the edge before take-off
    private static final int LAVA_RADIUS = 12;
    private static final int LAVA_RADIUS_UP_DOWN = 8;
    private static final int LAVA_MAX_NODES = 6000;
    private static final int LAVA_REPLAN_TICKS = 4;
    // take-off spot distance from lava, and the bare minimum
    private static final double LAVA_SAFE_MARGIN = 2.0;
    private static final double LAVA_EDGE_MARGIN = 1.5;
    private static final int LAVA_WALK_MAX_TICKS = 120;
    private List<int[]> lavaPath = new ArrayList<>();
    private int lavaReplanTicks;
    private int lavaWalkTicks;
    private boolean lavaKeysHeld;
    private boolean lavaSwimActive;

    static final int RELAUNCH_RETRY_TICKS = 2;
    private static final int RELAUNCH_MAX_ATTEMPTS = 15;
    private static final int RELAUNCH_PAUSE_TICKS = 60;
    private static final int RELAUNCH_STABLE_TICKS = 20;

    // stuck watch while autonav/autohighway flies
    void updateUnstick(Player player) {
        if (updateUnstickRestart(player)) return;
        updateUnstickReplan(player);

        if (fly.flightPhysics.unstickTicksLeft > 0) {
            fly.flightPhysics.unstickTicksLeft--;
            unstickAnchor = null;
            return;
        }

        boolean autonavFlying = fly.flightBase.autonavOn()
            && Math.hypot(fly.flightAutonav.mapDestX - player.getX(), fly.flightAutonav.mapDestZ - player.getZ()) > fly.flightBase.navArrival();
        if (!player.isFallFlying() || !autonavFlying) {
            unstickAnchor = null;
            return;
        }

        Vec3 pos = player.position();
        if (unstickAnchor == null || pos.distanceTo(unstickAnchor) > UNSTICK_RADIUS) {
            unstickAnchor = pos;
            unstickWindowTicks = 0;
            return;
        }

        if (++unstickWindowTicks < UNSTICK_WINDOW_TICKS) return;

        unstickAnchor = pos;
        unstickWindowTicks = 0;
        fly.flightPhysics.unstickTicksLeft = UNSTICK_SLOW_TICKS;
        fly.flightPhysics.zeroAcceleration();
        fly.flightAssistant.assistantMarkActive();
        fly.flightAssistant.assistantSay("unstick", true, false, "We're stuck", "Slowing right down for a moment");
    }

    // autonav only: stuck if still within UNSTICK_RADIUS of where we were UNSTICK_REPLAN_WINDOW_TICKS ago (2x UNSTICK_WINDOW_TICKS), route dropped and replanned
    private void updateUnstickReplan(Player player) {
        boolean autonavFlying = fly.flightBase.autonavOn()
            && Math.hypot(fly.flightAutonav.mapDestX - player.getX(), fly.flightAutonav.mapDestZ - player.getZ()) > fly.flightBase.navArrival();
        if (!player.isFallFlying() || !autonavFlying) {
            unstickReplanAnchor = null;
            unstickReplanTicks = 0;
            return;
        }

        Vec3 pos = player.position();
        if (unstickReplanAnchor == null || pos.distanceTo(unstickReplanAnchor) > UNSTICK_RADIUS) {
            unstickReplanAnchor = pos;
            unstickReplanTicks = 0;
            return;
        }

        if (++unstickReplanTicks < UNSTICK_REPLAN_WINDOW_TICKS) return;

        unstickReplanAnchor = pos;
        unstickReplanTicks = 0;
        replanAutonavRoute(pos);
    }

    private boolean updateUnstickRestart(Player player) {
        boolean autonavFlying = fly.flightBase.autonavOn()
            && Math.hypot(fly.flightAutonav.mapDestX - player.getX(), fly.flightAutonav.mapDestZ - player.getZ()) > fly.flightBase.navArrival();
        if (!player.isFallFlying() || !autonavFlying) {
            unstickRestartAnchor = null;
            unstickRestartTicks = 0;
            return false;
        }

        Vec3 pos = player.position();
        if (unstickRestartAnchor == null || pos.distanceTo(unstickRestartAnchor) > UNSTICK_RADIUS) {
            unstickRestartAnchor = pos;
            unstickRestartTicks = 0;
            return false;
        }

        if (++unstickRestartTicks < UNSTICK_RESTART_WINDOW_TICKS) return false;

        // reset all stuck counters, re-pick the same coords
        fly.flightPhysics.unstickTicksLeft = 0;
        unstickAnchor = null;
        unstickWindowTicks = 0;
        unstickReplanAnchor = null;
        unstickReplanTicks = 0;
        unstickRestartAnchor = null;
        unstickRestartTicks = 0;
        if (fly.flightAssistant.schematicNav) fly.flightSchematic.restartSchematicNav(player);
        else if (fly.flightAssistant.highwayNav) {
            // remember where it got stuck so new plans steer clear, like a destination
            fly.flightAutonav.rememberAutonavFailedSpot(pos.x(), pos.z());
            fly.flightAutohighway.restartHighwayNav(player);
        } else {
            // restart wipes routes and bans
            fly.flightAutonav.rememberAutonavFailedSpot(pos.x(), pos.z());
            fly.flightAutonav.startAutonav(fly.flightAssistant.autonavDestX, fly.flightAssistant.autonavDestZ, true);
        }
        return true;
    }

    // new route to the autonav dest from here
    private void replanAutonavRoute(Vec3 pos) {
        ClientLevel world = mc.level;
        if (world == null) return;

        // (autohighway's highway is never dropped, it is the whole trip)
        if (fly.flightAssistant.mapHighwayPhase != FlightAssistant.MAP_HIGHWAY_NONE && !fly.flightAssistant.highwayNav) fly.flightAutonav.endHighway(FlightAutonav.HIGHWAY_CHECK_TICKS);
        fly.flightAutonav.rememberAutonavFailedSpot(pos.x(), pos.z());
        fly.flightAutonav.mapEscalation = Math.min(fly.flightAutonav.mapEscalation + 1, 4);
        fly.flightAutonav.stuckTicks = 0;
        fly.flightAutonav.cruiseY = Math.max(world.getMinY() + 2, Math.min(fly.flightBase.flightCeiling(), pos.y()));
        fly.flightAssistant.mapDetouring = true;
        fly.flightAutonav.clearStreak = 0;
        fly.flightAutonav.clearMapRoute();
        fly.flightAutonav.ticksSinceRepath = Integer.MAX_VALUE / 2; // plan now
        fly.flightPhysics.zeroAcceleration();
        fly.flightAssistant.assistantMarkActive();
        fly.flightAssistant.assistantSay("unstick-replan", true, false, "Still stuck", "Planning a new route");
    }

    // drop pending relaunches so nothing from before the module was off launches us
    void resetRelaunchState() {
        relaunchCooldown = 0;
        relaunchPause = 0;
        relaunchAttempts = 0;
        relaunchGlidingTicks = 0;
        avoidanceRelaunchTicks = 0;
        schematicWalkTicks = 0;
        reglideTicksLeft = 0;
        stopLavaRescue();
    }

    // autonav en route or autohighway flying, and we end up on the ground
    void relaunchAfterLanding(Player player) {
        if (relaunchCooldown > 0) relaunchCooldown--;
        if (relaunchPause > 0) relaunchPause--;

        if (!fly.autohighway.get()) {
            fly.flightHighway.highwayRelaunchArmed = false;
            fly.flightAutohighway.endHighwayNav();
        }
        if (!fly.playerAvoidance.get()) avoidanceRelaunchTicks = 0;
        if (fly.flightAssistant.schematicNav && !(fly.buildingMode.get() && fly.schematicTargeting.get())) fly.flightSchematic.endSchematicNav();

        if (player.isFallFlying()) {
            schematicWalkTicks = 0;
            stopLavaRescue();
            // take-off only counts once the glide has held a moment
            if (++relaunchGlidingTicks >= RELAUNCH_STABLE_TICKS) relaunchAttempts = 0;
            if (fly.autohighway.get()) fly.flightHighway.highwayRelaunchArmed = true;
            // avoidance is steering, so touching down now is an accident
            if (fly.flightPhysics.avoidanceSteering) avoidanceRelaunchTicks = AVOIDANCE_RELAUNCH_WINDOW;
            return;
        }
        relaunchGlidingTicks = 0;
        if (avoidanceRelaunchTicks > 0) avoidanceRelaunchTicks--;

        boolean navMode = fly.flightAssistant.autonavActive && fly.autonav.get() && !fly.flightAssistant.schematicNav && !fly.flightAssistant.highwayNav;
        // schematic targeting was flying to a block
        boolean schematicMode = fly.flightAssistant.schematicNav && fly.flightAssistant.autonavActive;
        boolean highwayMode = fly.autohighway.get() && fly.flightHighway.highwayRelaunchArmed;
        boolean avoidanceMode = fly.playerAvoidance.get() && avoidanceRelaunchTicks > 0;
        String relaunchKey = schematicMode ? "schematic" : navMode ? "map" : highwayMode ? "highway" : "avoid";

        if ((!navMode && !schematicMode && !highwayMode && !avoidanceMode) || mc.level == null || mc.isPaused()) {
            relaunchAttempts = 0;
            schematicWalkTicks = 0;
            stopLavaRescue();
            return;
        }
        if (!player.isAlive() || player.isPassenger() || player.getAbilities().flying
            || !player.getItemBySlot(EquipmentSlot.CHEST).has(DataComponents.GLIDER)) {
            stopLavaRescue();
            return;
        }
        // can't launch from inside lava and it won't let go, swim out
        if (player.isInLava()) {
            swimOutOfLava(player);
            return;
        }
        // out of lava, release the swim keys
        if (lavaSwimActive) stopLavaRescue();
        if (player.isInWater()) return;
        // restocking, no take-off while the shulker is open
        if (schematicMode && player.containerMenu instanceof ShulkerBoxMenu) {
            relaunchAttempts = 0;
            schematicWalkTicks = 0;
            return;
        }
        if (fly.flightAvoidance.isMovementKeyPhysicallyPressed() || fly.flightAvoidance.isKeyPhysicallyPressed(mc.options.keyShift)) {
            if (schematicMode && player.onGround() && ++schematicWalkTicks >= SCHEM_TAKEOVER_TICKS) {
                schematicWalkTicks = 0;
                fly.flightSchematic.endSchematicNav();
            }
            if (!navMode && player.onGround()) {
                fly.flightHighway.highwayRelaunchArmed = false;
                avoidanceRelaunchTicks = 0;
            }
            return;
        }
        schematicWalkTicks = 0;
        if (navMode) {
            if (Math.hypot(fly.flightAutonav.mapDestX - player.getX(), fly.flightAutonav.mapDestZ - player.getZ()) <= fly.autonavArrivalRadius.get()) return;
        } else if (highwayMode && fly.highwayDirection.get() == HighwayDirection.TowardsCentre
            && Math.hypot(player.getX(), player.getZ()) < FlightBase.HWY_ARRIVE_RADIUS) {
            // landing at the centre counts as arriving
            return;
        }
        boolean grounded = player.onGround();
        // next to lava, step away first so take-off or a fall can't end in it
        if (grounded && walkAwayFromLava(player)) return;
        if (relaunchPause > 0) {
            // pause is for standing still, in the air the fall continues so never wait there
            if (grounded) return;
            relaunchPause = 0;
        }

        fly.flightAssistant.assistantMarkActive();
        if (relaunchAttempts >= RELAUNCH_MAX_ATTEMPTS) {
            relaunchAttempts = 0;
            if (grounded) {
                relaunchPause = RELAUNCH_PAUSE_TICKS;
                fly.flightAssistant.assistantSay(relaunchKey + "-relaunch-fail", true, false,
                    "I can't seem to take off here", "I'll keep trying in a moment");
                return;
            }
        }

        ClientPacketListener networkHandler = mc.getConnection();
        if (networkHandler == null) return;

        if (player.onGround()) {
            if (relaunchCooldown > 0) return;
            fly.flightHighway.releaseHighwayKeys();
            fly.flightAvoidance.releaseAvoidance();
            fly.flightPhysics.beginLaunchSlow();
            fly.flightAutonav.resetAutonavRamp();
            fly.flightAssistant.assistantSay(relaunchKey + "-relaunch", true, false,
                "Whoops, we touched down", "Taking off again");
            player.setJumping(false);
            player.setSprinting(true);
            player.jumpFromGround();
            networkHandler.send(new ServerboundPlayerCommandPacket(player, ServerboundPlayerCommandPacket.Action.START_FALL_FLYING));
            relaunchAttempts++;
            relaunchCooldown = RELAUNCH_RETRY_TICKS;
        } else if (relaunchCooldown <= 0 && player.tryToStartFallFlying()) {
            // in the air not gliding, open elytra like jump does
            networkHandler.send(new ServerboundPlayerCommandPacket(player, ServerboundPlayerCommandPacket.Action.START_FALL_FLYING));
            relaunchAttempts++;
            relaunchCooldown = RELAUNCH_RETRY_TICKS;
        }
    }


    // release lava rescue keys and forget its route
    private void stopLavaRescue() {
        lavaSwimActive = false;
        lavaWalkTicks = 0;
        lavaReplanTicks = 0;
        if (!lavaPath.isEmpty()) lavaPath = new ArrayList<>();
        if (lavaKeysHeld) {
            lavaKeysHeld = false;
            fly.flightHighway.releaseHighwayKeys();
        }
    }

    // in lava mid-trip: jump and steer to the nearest dry spot instead of sinking and waiting on a take-off that can't happen
    private void swimOutOfLava(Player player) {
        ClientLevel world = mc.level;
        if (world == null) return;

        // user is moving themselves
        if (fly.flightAvoidance.isMovementKeyPhysicallyPressed() || fly.flightAvoidance.isKeyPhysicallyPressed(mc.options.keyShift)) {
            stopLavaRescue();
            return;
        }

        lavaSwimActive = true;
        fly.flightAssistant.assistantMarkActive();
        fly.flightAssistant.assistantSay("lava-escape", true, true, "Yikes, we're in lava!", "Swimming us out");
        relaunchAttempts = 0;
        relaunchPause = 0;

        if (--lavaReplanTicks <= 0) {
            lavaPath = findLavaRoute(world, player, true);
            lavaReplanTicks = LAVA_REPLAN_TICKS;
        }

        Vec3 pos = player.position();
        mc.options.keyJump.setDown(true);
        mc.options.keyShift.setDown(false);
        lavaKeysHeld = true;

        int[] next = nextLavaCell(pos);
        if (next == null) {
            // no dry spot found: still float up and push away from the closest lava
            Vec3 away = fly.flightHighway.lavaAwayVector(world, pos);
            if (away != null && away.lengthSqr() > 0) fly.flightAvoidance.steerTowardsDirection(away);
            else fly.flightAvoidance.releaseHorizontalKeys();
            return;
        }
        steerToCell(pos, next);
    }

    // on the ground next to lava we avoid: walk to the nearest clear spot first. returns true if doing that
    private boolean walkAwayFromLava(Player player) {
        ClientLevel world = mc.level;
        if (world == null || !fly.avoidLava.get()) {
            lavaWalkTicks = 0;
            return false;
        }

        double x = player.getX(), y = player.getY(), z = player.getZ();
        if (fly.flightHighway.clearOfLava(world, player, x, y, z, LAVA_EDGE_MARGIN)) {
            stopLavaRescue();
            return false;
        }
        // give up after a while so it never blocks the trip
        if (++lavaWalkTicks > LAVA_WALK_MAX_TICKS) {
            stopLavaRescue();
            lavaWalkTicks = LAVA_WALK_MAX_TICKS + 1;
            return false;
        }

        if (--lavaReplanTicks <= 0) {
            lavaPath = findLavaRoute(world, player, false);
            lavaReplanTicks = LAVA_REPLAN_TICKS;
        }
        int[] next = nextLavaCell(player.position());
        if (next == null) {
            // nowhere on foot is better than here
            stopLavaRescue();
            lavaWalkTicks = LAVA_WALK_MAX_TICKS + 1;
            return false;
        }

        fly.flightAssistant.assistantMarkActive();
        fly.flightAssistant.assistantSay("lava-edge", true, false, "That's a bit close to the lava", "Moving us away from the edge first");
        relaunchAttempts = 0;
        fly.flightHighway.releaseHighwayKeys();
        lavaKeysHeld = true;
        steerToCell(player.position(), next);
        // step up to next cell needs a jump
        if (next[1] > Math.floor(player.getY() + 0.01)) mc.options.keyJump.setDown(true);
        return true;
    }

    private void steerToCell(Vec3 pos, int[] cell) {
        double dx = cell[0] + 0.5 - pos.x(), dz = cell[2] + 0.5 - pos.z();
        if (Math.hypot(dx, dz) < 0.15) {
            fly.flightAvoidance.releaseHorizontalKeys();
            return;
        }
        fly.flightAvoidance.steerTowardsDirection(new Vec3(dx, 0, dz));
    }

    // rescue route cell to head for, two past the nearest so corners get cut
    private int[] nextLavaCell(Vec3 pos) {
        if (lavaPath.size() < 2) return null;

        int nearest = 0;
        double best = Double.MAX_VALUE;
        int limit = Math.min(lavaPath.size(), 6);
        for (int i = 0; i < limit; i++) {
            int[] c = lavaPath.get(i);
            double d = (c[0] + 0.5 - pos.x()) * (c[0] + 0.5 - pos.x()) + (c[2] + 0.5 - pos.z()) * (c[2] + 0.5 - pos.z())
                + (c[1] + 0.5 - pos.y()) * (c[1] + 0.5 - pos.y());
            if (d < best) {
                best = d;
                nearest = i;
            }
        }
        if (nearest >= lavaPath.size() - 1) return null;
        return lavaPath.get(Math.min(lavaPath.size() - 1, nearest + 2));
    }

    // BFS for nearest standing spot with no lava touching, prefers one with room to spare
    // swimming: through lava and air around it any direction; otherwise on foot over ground only
    private List<int[]> findLavaRoute(ClientLevel world, Player player, boolean swimming) {
        FlightHighway hw = fly.flightHighway;
        int sx = (int) Math.floor(player.getX()), sy = (int) Math.floor(player.getY()), sz = (int) Math.floor(player.getZ());

        ArrayList<int[]> cells = new ArrayList<>();
        ArrayList<Integer> parents = new ArrayList<>();
        HashMap<Long, Integer> seen = new HashMap<>();
        ArrayDeque<Integer> open = new ArrayDeque<>();
        cells.add(new int[]{sx, sy, sz});
        parents.add(-1);
        seen.put(cellKey(sx, sy, sz), 0);
        open.add(0);

        int roomy = -1, tight = -1;
        int[][] dirs = swimming
            ? new int[][]{{1, 0, 0}, {-1, 0, 0}, {0, 0, 1}, {0, 0, -1}, {0, 1, 0}, {0, -1, 0}}
            : new int[][]{{1, 0, 0}, {-1, 0, 0}, {0, 0, 1}, {0, 0, -1}};
        while (!open.isEmpty() && cells.size() <= LAVA_MAX_NODES) {
            int index = open.poll();
            int[] cur = cells.get(index);

            if (index != 0) {
                Vec3 p = new Vec3(cur[0] + 0.5, cur[1], cur[2] + 0.5);
                if (standable(world, player, p)) {
                    if (hw.clearOfLava(world, player, p.x(), p.y(), p.z(), swimming ? LAVA_SAFE_MARGIN : LAVA_EDGE_MARGIN + 0.5)) {
                        roomy = index;
                        break;
                    }
                    if (tight < 0 && swimming && hw.clearOfLava(world, player, p.x(), p.y(), p.z(), 0.0)) tight = index;
                }
            }

            for (int[] d : dirs) {
                // on foot a cell can also be a step up or down
                for (int dy = 0; dy <= (swimming ? 0 : 2); dy++) {
                    int rise = dy == 0 ? 0 : dy == 1 ? 1 : -1;
                    int nx = cur[0] + d[0], ny = cur[1] + d[1] + rise, nz = cur[2] + d[2];
                    if (Math.abs(nx - sx) > LAVA_RADIUS || Math.abs(nz - sz) > LAVA_RADIUS || Math.abs(ny - sy) > LAVA_RADIUS_UP_DOWN) continue;
                    if (ny < world.getMinY() || !world.getChunkSource().hasChunk(nx >> 4, nz >> 4)) continue;
                    long key = cellKey(nx, ny, nz);
                    if (seen.containsKey(key)) continue;

                    Vec3 p = new Vec3(nx + 0.5, ny, nz + 0.5);
                    // hitbox has to fit, and on foot there must be ground
                    if (!hw.highwayPointFree(world, player, p, FlightHighway.HWY_TRUE_MARGIN)) continue;
                    if (!swimming && !standable(world, player, p)) continue;

                    seen.put(key, cells.size());
                    cells.add(new int[]{nx, ny, nz});
                    parents.add(index);
                    open.add(cells.size() - 1);
                }
            }
        }

        int end = roomy >= 0 ? roomy : tight;
        ArrayList<int[]> route = new ArrayList<>();
        for (int i = end; i >= 0; i = parents.get(i)) route.add(cells.get(i));
        java.util.Collections.reverse(route);
        return route;
    }

    // ground under hitbox at p and no lava in it
    private boolean standable(ClientLevel world, Player player, Vec3 p) {
        FlightHighway hw = fly.flightHighway;
        return hw.highwayPointFree(world, player, p, FlightHighway.HWY_TRUE_MARGIN)
            && hw.groundGap(world, player, p, 1) == 0
            && hw.clearOfLava(world, player, p.x(), p.y(), p.z(), 0.0);
    }

    private static long cellKey(int x, int y, int z) {
        return ((long) (x & 0x3FFFFFF) << 38) | ((long) (z & 0x3FFFFFF) << 12) | (y & 0xFFF);
    }

    // reopen elytra after a mid-flight swap
    void continueGlideAfterSwap(Player player) {
        if (reglideTicksLeft <= 0) return;
        reglideTicksLeft--;

        if (player.onGround() || player.isInWater()) {
            reglideTicksLeft = 0;
            return;
        }
        if (player.isFallFlying()) return;
        if (!player.getItemBySlot(EquipmentSlot.CHEST).has(DataComponents.GLIDER)) return;

        if (player.tryToStartFallFlying()) {
            ClientPacketListener networkHandler = mc.getConnection();
            if (networkHandler != null) {
                networkHandler.send(new ServerboundPlayerCommandPacket(player, ServerboundPlayerCommandPacket.Action.START_FALL_FLYING));
            }
        }
    }
}
