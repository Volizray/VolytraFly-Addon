/*
 * This file is part of the Meteor Client distribution (https://github.com/MeteorDevelopment/meteor-client).
 * Copyright (c) Meteor Development.
 */

package com.volytrafly.modules.movement.volytrafly;

import static meteordevelopment.meteorclient.MeteorClient.mc;
import meteordevelopment.meteorclient.MeteorClient;
import meteordevelopment.meteorclient.events.entity.player.PlayerMoveEvent;
import meteordevelopment.meteorclient.events.game.GameLeftEvent;
import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.systems.modules.Modules;
import meteordevelopment.meteorclient.systems.modules.player.ChestSwap;
import meteordevelopment.orbit.EventHandler;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.SwingAnimation;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;

/** State and small helpers shared by the feature layers */
final class FlightBase {
    private final VolytraFly fly;

    FlightBase(VolytraFly fly) {
        this.fly = fly;
    }

    volatile double intendedDistanceLastTick;
    // reached when this close horizontally
    static final double SCHEM_ARRIVE_RADIUS = 0.4;
    // highway heading to centre counts as arrived this close to origin
    static final double HWY_ARRIVE_RADIUS = 1.0;

    boolean inCobweb;

    void swapToChestSwap() {
        ChestSwap chestSwapModule = Modules.get().get(ChestSwap.class);
        if (chestSwapModule != null) chestSwapModule.swap();
    }

    // highest Y autonav/highway may aim for, none if max-height is off
    double flightCeiling() {
        return fly.limitMaxHeight.get() ? fly.maxHeight.get() : Double.POSITIVE_INFINITY;
    }

    // ceiling as a block Y for route searches
    int flightCeilingBlock() {
        return fly.limitMaxHeight.get() ? (int) Math.floor(fly.maxHeight.get()) : 100_000;
    }

    // blocks/tick we moved the player last tick
    public double getIntendedDistanceLastTick() {
        return intendedDistanceLastTick;
    }

    boolean navPathfinding() {
        return autonavOn();
    }

    boolean autohighwayPathfinding() {
        return fly.autohighway.get();
    }

    boolean isBypassActive() {
        return fly.bypassMode.get() || inCobweb;
    }

    static boolean isInCobweb(Player player, ClientLevel world) {
        AABB box = player.getBoundingBox();
        int minX = (int) Math.floor(box.minX + 1.0E-5), maxX = (int) Math.floor(box.maxX - 1.0E-5);
        int minY = (int) Math.floor(box.minY + 1.0E-5), maxY = (int) Math.floor(box.maxY - 1.0E-5);
        int minZ = (int) Math.floor(box.minZ + 1.0E-5), maxZ = (int) Math.floor(box.maxZ - 1.0E-5);

        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        for (int x = minX; x <= maxX; x++) {
            for (int y = minY; y <= maxY; y++) {
                for (int z = minZ; z <= maxZ; z++) {
                    if (world.getBlockState(pos.set(x, y, z)).is(Blocks.COBWEB)) return true;
                }
            }
        }
        return false;
    }

    // server kicks on NaN/infinite/huge movement values, check before sending
    static boolean isOverdrivePacketSane(Player p) {
        double x = p.getX(), y = p.getY(), z = p.getZ();
        float yaw = p.getYRot(), pitch = p.getXRot();
        return Double.isFinite(x) && Double.isFinite(y) && Double.isFinite(z)
            && Float.isFinite(yaw) && Float.isFinite(pitch)
            && Math.abs(x) < 3.0E7 && Math.abs(z) < 3.0E7 && Math.abs(y) < 2.0E7;
    }

    // 26.3: swing() takes a SwingAnimation, fireworks use the default
    static void swingHand(Player player, InteractionHand hand) {
        player.swing(hand, SwingAnimation.DEFAULT, false);
    }

    boolean autonavOn() {
        if (!fly.flightAssistant.autonavActive) return false;
        if (fly.flightAssistant.highwayNav) return fly.autohighway.get();
        return fly.flightAssistant.schematicNav || fly.autonav.get();
    }

    double navArrival() {
        if (fly.flightAssistant.schematicNav) return SCHEM_ARRIVE_RADIUS;
        return fly.flightAssistant.highwayNav ? HWY_ARRIVE_RADIUS : fly.autonavArrivalRadius.get();
    }

    static double wrapDegrees(double degrees) {
        double wrapped = degrees % 360.0;
        if (wrapped >= 180.0) wrapped -= 360.0;
        if (wrapped < -180.0) wrapped += 360.0;
        return wrapped;
    }

    void cancelPendingActions() {
        disableGroundListener();
        disableInstaDropListener();
    }

    private class StaticGroundListener {
        @SuppressWarnings("unused") // called by the event bus
        @EventHandler
        private void onGameLeft(GameLeftEvent event) {
            disableGroundListener();
        }

        @SuppressWarnings("unused") // called by the event bus
        @EventHandler
        private void chestSwapGroundListener(PlayerMoveEvent event) {
            if (mc.level != groundListenerWorld) {
                disableGroundListener();
                return;
            }

            Player player = mc.player;
            if (player == null || !player.onGround()) return;

            // landing completes it either way, only swap if an elytra is still equipped
            if (player.getItemBySlot(EquipmentSlot.CHEST).getItem() == Items.ELYTRA) {
                swapToChestSwap();
            }
            disableGroundListener();
        }
    }

    private final StaticGroundListener staticGroundListener = new StaticGroundListener();
    private boolean groundListenerActive;
    private ClientLevel groundListenerWorld;

    void enableGroundListener() {
        if (groundListenerActive) return;
        groundListenerActive = true;
        groundListenerWorld = mc.level;
        MeteorClient.EVENT_BUS.subscribe(staticGroundListener);
    }

    void disableGroundListener() {
        if (!groundListenerActive) return;
        groundListenerActive = false;
        groundListenerWorld = null;
        MeteorClient.EVENT_BUS.unsubscribe(staticGroundListener);
    }

    private class StaticInstaDropListener {
        @SuppressWarnings("unused") // called by the event bus
        @EventHandler
        private void onGameLeft(GameLeftEvent event) {
            disableInstaDropListener();
        }

        @SuppressWarnings("unused") // called by the event bus
        @EventHandler
        private void onInstadropTick(TickEvent.Post event) {
            if (mc.level != instaDropListenerWorld) {
                disableInstaDropListener();
                return;
            }

            LocalPlayer player = mc.player;
            if (player != null && player.isFallFlying()) {
                player.setDeltaMovement(0, 0, 0);
                player.connection.send(new ServerboundMovePlayerPacket.StatusOnly(true, player.horizontalCollision));
            } else {
                disableInstaDropListener();
            }
        }
    }

    private final StaticInstaDropListener staticInstadropListener = new StaticInstaDropListener();
    private boolean instaDropListenerActive;
    private ClientLevel instaDropListenerWorld;

    void enableInstaDropListener() {
        if (instaDropListenerActive) return;
        instaDropListenerActive = true;
        instaDropListenerWorld = mc.level;
        MeteorClient.EVENT_BUS.subscribe(staticInstadropListener);
    }

    void disableInstaDropListener() {
        if (!instaDropListenerActive) return;
        instaDropListenerActive = false;
        instaDropListenerWorld = null;
        MeteorClient.EVENT_BUS.unsubscribe(staticInstadropListener);
    }
}
