/*
 * This file is part of the Meteor Client distribution (https://github.com/MeteorDevelopment/meteor-client).
 * Copyright (c) Meteor Development.
 */

package com.volytrafly.modules.movement.volytrafly;

import static meteordevelopment.meteorclient.MeteorClient.mc;
import com.volytrafly.building.SchematicTargets;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.ShulkerBoxMenu;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.PriorityQueue;

// building mode, flies to the nearest block of a loaded litematica schematic
final class FlightSchematic {
    private final VolytraFly fly;

    FlightSchematic(VolytraFly fly) {
        this.fly = fly;
    }

    private final SchematicTargets schematicTargets = new SchematicTargets();
    private int schematicTargetTicks;
    private double schematicBestRemaining;
    private static final double SCHEM_STOP_MIN_DIST = 1.4;
    private static final double SCHEMATIC_REACH = 1.6;
    private static final double SCHEM_RESTOCK_REACH = 3.0;
    private static final double SCHEM_GROUND_CLEARANCE = 1.6;
    // ground block is out of SCHEMATIC_REACH from 1.6 up, so if nothing is close enough clearance wins and the spot can be this far (eyes to centre)
    private static final double SCHEM_CLEARANCE_REACH = 2.6;
    // eyes to block middle for the chosen spot
    private double schematicSpotReach = SCHEMATIC_REACH;
    // eye height above feet while gliding
    private static final double SCHEM_GLIDE_EYE_HEIGHT = 0.4;
    // slack past SCHEMATIC_REACH before it counts as out of reach; also how long a spot is tried before giving up (and spots per block)
    private static final double SCHEM_REACH_SLACK = 0.3;
    private static final int SCHEM_OUT_OF_REACH_TICKS = 30;
    private static final int SCHEM_MAX_REJECTED_SPOTS = 3;
    private int schematicOutOfReachTicks;
    private final HashSet<Long> schematicRejectedSpots = new HashSet<>();
    // give up on a block for a while if no progress (a few blocks closer) in this long
    private static final int SCHEMATIC_TARGET_TIMEOUT_TICKS = 400;
    private static final double SCHEM_PROGRESS_STEP = 3.0;
    private static final int SCHEM_SEARCH_MARGIN_CHUNKS = 3;
    private static final int SCHEM_REACH_CELLS = 4000;
    // total cells all searches for one block's hover spot may look at
    private static final int SCHEM_REACH_BUDGET = 12000;

    void resetSchematicTargeting() {
        fly.flightHighway.schematicAvoid = null;
        schematicTargets.reset();
        endSchematicNav();
        fly.flightAssistant.schematicRestocking = false;
        fly.flightPhysics.schematicDriving = false;
        schematicTargetTicks = 0;
        fly.flightAutonav.schematicTargetFlownTo = null;
        schematicOutOfReachTicks = 0;
        schematicRejectedSpots.clear();
    }

    void endSchematicNav() {
        if (!fly.flightAssistant.schematicNav) {
            fly.flightAssistant.schematicRestocking = false;
            return;
        }
        fly.flightAssistant.schematicRestocking = false;
        fly.flightAutonav.resetAutonavState();
        fly.flightAutonav.schematicTargetFlownTo = null;
        schematicTargetTicks = 0;
    }

    boolean driveSchematicTargeting(Player player) {
        if (!fly.buildingMode.get() || !fly.schematicTargeting.get()) {
            if (fly.flightAssistant.schematicNav || fly.flightAutonav.schematicTargetFlownTo != null) resetSchematicTargeting();
            return false;
        }
        ClientLevel world = mc.level;
        if (world == null) return false;
        // movement key = player took over
        if (fly.flightAvoidance.isMovementKeyPhysicallyPressed()) return false;

        if (!SchematicTargets.schematicLoaded()) {
            endSchematicNav();
            fly.flightAssistant.assistantSay("schematic-none-loaded", true, false, "I can't see a schematic", "Load one with Litematica and I'll fly to its blocks");
            return false;
        }

        // user set their own autonav dest meanwhile, that wins
        if (fly.flightAssistant.autonavActive && !fly.flightAssistant.schematicNav && !fly.flightAssistant.highwayNav) return false;

        if (player.containerMenu instanceof ShulkerBoxMenu) {
            if (!fly.flightAssistant.schematicNav || !fly.flightAssistant.autonavActive) return false;
            fly.flightAssistant.assistantSay("schematic-shulker-open", false, false, "Shulker's open", "I'll wait right here til you're done~");
            fly.flightAutonav.driveAutonav(player);
            fly.flightPhysics.schematicDriving = true;
            return true;
        }

        int chunkRadius = mc.options.renderDistance().get() + SCHEM_SEARCH_MARGIN_CHUNKS;
        BlockPos target = schematicTargets.update(world, player, chunkRadius);
        if (schematicTargets.takeScanFailure()) {
            fly.warning("Couldn't read the Litematica schematic - its internals may have changed in this version.");
        }

        // nothing to place, go to the nearest shulker for more
        boolean restock = false;
        if (target != null) {
            schematicTargets.clearShulker();
        } else if (fly.schematicShulkerSeek.get()) {
            target = schematicTargets.updateShulker(world, player, chunkRadius);
            restock = target != null;
        }
        if (target == null) {
            endSchematicNav();
            if (fly.schematicShulkerSeek.get()) {
                fly.flightAssistant.assistantSay("schematic-nothing-no-shulker", false, false, "Nothing left to place nearby", "Shulker Seek can't see a shulker to restock from either");
            } else {
                fly.flightAssistant.assistantSay("schematic-nothing", false, false, "Nothing left to place nearby", "Either it's all done or you're out of the blocks it needs");
            }
            return false;
        }

        if (!fly.flightAssistant.schematicNav || !target.equals(fly.flightAutonav.schematicTargetFlownTo) || restock != fly.flightAssistant.schematicRestocking) {
            fly.flightAssistant.schematicRestocking = restock;
            if (cannotStartSchematicNav(world, player, target)) {
                // walled in, no spot the player fits and can reach
                skipSchematicTarget();
                endSchematicNav();
                return false;
            }
        }

        // block can't be reached, drop it
        Vec3 pos = player.position();
        double horizontal = Math.hypot(fly.flightAutonav.mapDestX - pos.x(), fly.flightAutonav.mapDestZ - pos.z());
        double vertical = Math.abs(fly.flightHighway.schematicStopY - pos.y());
        // height is the player's at the spot, only horizontal says arrived
        if (horizontal <= FlightBase.SCHEM_ARRIVE_RADIUS) {
            // holding still isn't being stuck
            schematicTargetTicks = 0;
            schematicBestRemaining = horizontal + vertical;

            // ...only if block is really in reach from here
            double reachNow = player.getEyePosition().distanceTo(Vec3.atCenterOf(target));
            boolean steeringHeight = fly.flightAvoidance.isKeyPhysicallyPressed(mc.options.keyJump) || fly.flightAvoidance.isKeyPhysicallyPressed(mc.options.keyShift);
            if (steeringHeight) {
                schematicOutOfReachTicks = 0;
            } else if (reachNow > schematicSpotReach + SCHEM_REACH_SLACK) {
                if (++schematicOutOfReachTicks >= SCHEM_OUT_OF_REACH_TICKS) {
                    schematicOutOfReachTicks = 0;
                    schematicRejectedSpots.add(BlockPos.asLong(fly.flightAssistant.autonavDestX, (int) Math.floor(fly.flightHighway.schematicStopY), fly.flightAssistant.autonavDestZ));
                    if (schematicRejectedSpots.size() > SCHEM_MAX_REJECTED_SPOTS || cannotStartSchematicNav(world, player, target)) {
                        // no usable spot, next one
                        skipSchematicTarget();
                        endSchematicNav();
                        return false;
                    }
                }
            } else {
                schematicOutOfReachTicks = 0;
            }
        } else {
            schematicOutOfReachTicks = 0;
            double remaining = horizontal + vertical;
            if (remaining < schematicBestRemaining - SCHEM_PROGRESS_STEP) {
                schematicBestRemaining = remaining;
                schematicTargetTicks = 0;
            } else if (++schematicTargetTicks > SCHEMATIC_TARGET_TIMEOUT_TICKS) {
                skipSchematicTarget();
                endSchematicNav();
                return false;
            }
        }

        fly.flightAutonav.driveAutonav(player);
        fly.flightPhysics.schematicDriving = true;
        return true;
    }

    // max eyes to centre distance for the hover spot
    private double currentReach() {
        return fly.flightAssistant.schematicRestocking ? SCHEM_RESTOCK_REACH : SCHEMATIC_REACH;
    }

    private void skipSchematicTarget() {
        if (fly.flightAssistant.schematicRestocking) schematicTargets.skipShulker();
        else schematicTargets.skipTarget();
    }

    // point autonav at a block, dest = hover spot beside it, true if there's no spot to hover at
    private boolean cannotStartSchematicNav(ClientLevel world, Player player, BlockPos target) {
        Vec3 stop = findSchematicStop(world, player, target);
        if (stop == null) return true;

        boolean sameBlock = fly.flightAssistant.schematicNav && target.equals(fly.flightAutonav.schematicTargetFlownTo);
        if (!sameBlock) schematicRejectedSpots.clear();

        fly.flightAutonav.resetMapRouteState();
        fly.flightAssistant.schematicNav = true;
        fly.flightAssistant.highwayNav = false;
        fly.flightAutonav.mapDestX = stop.x();
        fly.flightAutonav.mapDestZ = stop.z();
        fly.flightAssistant.autonavDestX = (int) Math.floor(stop.x());
        fly.flightAssistant.autonavDestZ = (int) Math.floor(stop.z());
        fly.flightAutonav.goalX = fly.flightAutonav.mapDestX;
        fly.flightAutonav.mapGoalZ = fly.flightAutonav.mapDestZ;
        fly.flightAutonav.cruiseY = Math.max(world.getMinY() + 2, Math.min(fly.flightBase.flightCeiling(), player.getY()));
        fly.flightAssistant.mapDetouring = false;
        fly.flightHighway.schematicStopY = Math.max(world.getMinY() + 2, Math.min(fly.flightBase.flightCeiling(), stop.y()));
        fly.flightAssistant.autonavActive = true;

        fly.flightAutonav.schematicTargetFlownTo = target;
        schematicBestRemaining = Math.hypot(fly.flightAutonav.mapDestX - player.getX(), fly.flightAutonav.mapDestZ - player.getZ()) + Math.abs(fly.flightHighway.schematicStopY - player.getY());
        if (!sameBlock) schematicTargetTicks = 0;
        fly.flightAutonav.navStartDist = Math.hypot(fly.flightAutonav.mapDestX - player.getX(), fly.flightAutonav.mapDestZ - player.getZ());
        return false;
    }

    // autonav stuck handling restarting on the same block (see updateUnstickRestart)
    void restartSchematicNav(Player player) {
        ClientLevel world = mc.level;
        BlockPos target = fly.flightAutonav.schematicTargetFlownTo;
        if (world == null || target == null || cannotStartSchematicNav(world, player, target)) {
            endSchematicNav();
            return;
        }
        fly.flightAutonav.resetAutonavRamp();
    }

    // feet pos to hover at while placing
    private Vec3 findSchematicStop(ClientLevel world, Player player, BlockPos target) {
        Vec3 centre = Vec3.atCenterOf(target);
        Vec3 eye = player.getEyePosition();
        // eyes while holding at the spot (gliding)
        double eyeHeight = player.isFallFlying() ? eye.y() - player.getY() : SCHEM_GLIDE_EYE_HEIGHT;
        double baseReach = currentReach();
        double maxDistance = Math.max(baseReach, SCHEM_CLEARANCE_REACH);
        FlightAutonav.MapGrid grid = fly.flightAutonav.new MapGrid(world, player, player.position());

        record Candidate(int x, int y, int z, double near, double toPlayer) {}
        ArrayList<Candidate> candidates = new ArrayList<>();
        int reach = (int) Math.ceil(maxDistance) + 1;
        for (int x = target.getX() - reach; x <= target.getX() + reach; x++) {
            for (int y = target.getY() - reach - 1; y <= target.getY() + reach; y++) {
                for (int z = target.getZ() - reach; z <= target.getZ() + reach; z++) {
                    Vec3 feet = new Vec3(x + 0.5, y + FlightHighway.HWY_NODE_HEIGHT, z + 0.5);
                    Vec3 candidateEye = feet.add(0, eyeHeight, 0);
                    double fromBlock = candidateEye.distanceTo(centre);
                    if (fromBlock < SCHEM_STOP_MIN_DIST || fromBlock > maxDistance) continue;
                    if (y < world.getMinY() + 2) continue;
                    // within half a block counts as equal
                    candidates.add(new Candidate(x, y, z, Math.floor(fromBlock * 2.0), candidateEye.distanceTo(eye)));
                }
            }
        }
        candidates.sort((a, b) -> a.near() != b.near() ? Double.compare(a.near(), b.near()) : Double.compare(a.toPlayer(), b.toPlayer()));

        // cells known to be in a sealed pocket, searched once
        HashSet<Long> sealed = new HashSet<>();
        // cell budget shared by the searches below
        int[] reachBudget = {SCHEM_REACH_BUDGET};
        int[] playerCell = {player.getBlockX(), player.getBlockY(), player.getBlockZ()};
        // spot always keeps SCHEM_GROUND_CLEARANCE of air below, lower and we touch down while holding, which ends the glide
        for (int pass = 0; pass < 2; pass++) {
            double passMax = pass == 0 ? baseReach : maxDistance;
            for (Candidate c : candidates) {
                if (sealed.contains(BlockPos.asLong(c.x(), c.y(), c.z()))) continue;
                if (schematicRejectedSpots.contains(BlockPos.asLong(c.x(), c.y(), c.z()))) continue;
                if (!grid.isPassable(c.x(), c.y(), c.z(), 0)) continue;
                Vec3 feet = new Vec3(c.x() + 0.5, c.y() + FlightHighway.HWY_NODE_HEIGHT, c.z() + 0.5);
                if (feet.add(0, eyeHeight, 0).distanceTo(centre) > passMax) continue;
                if (fly.flightHighway.groundDistance(world, player, feet, SCHEM_GROUND_CLEARANCE) < SCHEM_GROUND_CLEARANCE - 1.0E-3) continue;
                if (reachBudget[0] <= 0) return null;
                if (schematicCellReachable(grid, c.x(), c.y(), c.z(), playerCell, sealed, reachBudget)) {
                    fly.flightHighway.schematicStopGap = (int) Math.floor(SCHEM_GROUND_CLEARANCE);
                    schematicSpotReach = passMax;
                    return feet;
                }
            }
        }
        return null;
    }

    // can the spot actually be reached
    private boolean schematicCellReachable(FlightAutonav.MapGrid grid, int sx, int sy, int sz, int[] playerCell, HashSet<Long> sealed, int[] budget) {
        ClientLevel world = mc.level;
        PriorityQueue<int[]> queue = new PriorityQueue<>(Comparator.comparingLong(cell -> {
            long dx = cell[0] - playerCell[0], dy = cell[1] - playerCell[1], dz = cell[2] - playerCell[2];
            return dx * dx + dy * dy + dz * dz;
        }));
        HashSet<Long> seen = new HashSet<>();
        queue.add(new int[]{sx, sy, sz});
        seen.add(BlockPos.asLong(sx, sy, sz));

        boolean reachable = false;
        while (!queue.isEmpty()) {
            int[] cell = queue.poll();
            if (Math.abs(cell[0] - playerCell[0]) <= 1 && Math.abs(cell[1] - playerCell[1]) <= 1 && Math.abs(cell[2] - playerCell[2]) <= 1) {
                reachable = true;
                break;
            }
            if (world != null && cell[1] >= world.getHeight(Heightmap.Types.MOTION_BLOCKING, cell[0], cell[2])) {
                reachable = true;
                break;
            }
            if (seen.size() >= SCHEM_REACH_CELLS || seen.size() >= budget[0]) break;

            for (int[] d : SCHEM_REACH_DIRECTIONS) {
                int nx = cell[0] + d[0], ny = cell[1] + d[1], nz = cell[2] + d[2];
                if (!seen.add(BlockPos.asLong(nx, ny, nz))) continue;
                if (grid.isPassable(nx, ny, nz, 0)) queue.add(new int[]{nx, ny, nz});
            }
        }

        budget[0] -= seen.size();
        if (!reachable) sealed.addAll(seen);
        return reachable;
    }

    private static final int[][] SCHEM_REACH_DIRECTIONS = {{1, 0, 0}, {-1, 0, 0}, {0, 0, 1}, {0, 0, -1}, {0, 1, 0}, {0, -1, 0}};
}
