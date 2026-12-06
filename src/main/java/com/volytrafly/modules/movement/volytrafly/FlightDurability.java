/*
 * This file is part of the Meteor Client distribution (https://github.com/MeteorDevelopment/meteor-client).
 * Copyright (c) Meteor Development.
 */

package com.volytrafly.modules.movement.volytrafly;

import static meteordevelopment.meteorclient.MeteorClient.mc;
import meteordevelopment.meteorclient.events.entity.player.PlayerMoveEvent;
import meteordevelopment.meteorclient.mixininterface.IVec3d;
import meteordevelopment.meteorclient.utils.player.FindItemResult;
import meteordevelopment.meteorclient.utils.player.InvUtils;

import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientboundSetEntityDataPacket;
import net.minecraft.network.protocol.game.ClientboundSoundEntityPacket;
import net.minecraft.network.protocol.game.ClientboundSoundPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerCommandPacket;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/**
 * Endless Elytra: swaps elytra for a chestplate just before the server's 20 tick glide
 * damage threshold, then swaps back and reopens the glide. Swap is hidden from the client.
 */
final class FlightDurability {
    private final VolytraFly fly;

    FlightDurability(VolytraFly fly) {
        this.fly = fly;
    }

    // can't read the server's glide count so we count client glide ticks. server starts
    // a little after the client so ours is never behind
    private static final int SERVER_DAMAGE_TICKS = 20;
    // max blocks/tick per axis for endless elytra
    static final double ENDLESS_MAX_SPEED = 2.999;
    // glide ticks before the swap (stay under the server's 20)
    private static final int SWAP_INTERVAL = 17;
    // ticks the chestplate stays on before the elytra goes back
    private static final int HOLD_TICKS = 2;
    // give up on the swap back after this long (other Inventory settings handle the elytra then)
    private static final int RESTORE_TIMEOUT_TICKS = 20;

    // give up waiting for the glide to reopen after this long
    private static final int REGLIDE_TIMEOUT_TICKS = 10;
    private static final int MIN_AWAIT_TICKS = 3;
    // ticks after a swap the server may still answer with a position correction, added to ping
    private static final int CORRECTION_GRACE_TICKS = 4;

    // ticks the current glide has lasted
    private int glideTicks;
    // menu slot of chest armour in the player's own inventory screen
    private static final int CHEST_MENU_SLOT = 6;

    // waiting for the chest slot to go back to the elytra
    private boolean swapped;
    // ticks the chestplate has been on
    private int swappedTicks;
    private int elytraSlot = -1;
    private int restoreTicks;
    private boolean warnedNoChestplate;
    // elytra is back on but glide hasn't reopened yet
    private boolean awaitingGlide;
    private int awaitTicks;
    // ticks left where a server correction still counts as the swap's
    private int correctionGraceTicks;
    // hidden swap: client inventory shows the elytra while the server has the chestplate
    private boolean hidden;
    private ItemStack hiddenElytra = ItemStack.EMPTY, hiddenChestplate = ItemStack.EMPTY;
    private int hiddenSlot = -1;
    // ramps as they were when the swap started
    private boolean hasRamp;
    private double rampAcceleration, rampVerticalAcceleration;
    private boolean rampAtMax, rampAtMaxVertical;
    private int rampDelay, rampBypassDelay, rampVerticalDelay;

    // below this speed (b/t, all axes together) the player counts as hovering
    private static final double HOVER_SPEED = 0.1;

    // standing still in the air (or on the ground)
    boolean hovering() {
        Player player = mc.player;
        return player != null && player.getDeltaMovement().length() < HOVER_SPEED;
    }

    // endless elytra is working right now: on, and if 'only on when hovering' is set, hovering
    // (or in the middle of a swap, which has to finish whatever the player does)
    boolean endlessActive() {
        if (!fly.endlessElytra.get()) return false;
        return !fly.endlessOnlyWhenHovering.get() || swapActive() || hovering();
    }

    // true from swap until glide is open again, ramps + rubberband handling leave the swap alone
    boolean swapActive() {
        return swapped || awaitingGlide;
    }

    // server correction is probably the swap's doing: from the swap until the glide reopens,
    // plus a bit after since the answer arrives a ping later
    boolean swapCorrectionExpected() {
        return swapActive() || correctionGraceTicks > 0;
    }

    // server reactions to a hidden swap that would show it on the client: glide ending/reopening
    // (entity data) and the armour equip sound. Inventory packets are never dropped, they carry
    // the state id + item data the next click needs and the server rejects clicks if they're missed
    boolean shouldDropPacket(Packet<?> packet) {
        if (!fly.endlessElytra.get() || !swapCorrectionExpected()) return false;
        Player player = mc.player;
        if (player == null) return false;

        if (packet instanceof ClientboundSetEntityDataPacket data) return data.id() == player.getId();
        if (packet instanceof ClientboundSoundPacket sound) return isEquipSound(sound.getSound().value().location().getPath());
        if (packet instanceof ClientboundSoundEntityPacket sound) {
            return sound.getId() == player.getId() && isEquipSound(sound.getSound().value().location().getPath());
        }
        return false;
    }

    private static boolean isEquipSound(String path) {
        return path.startsWith("item.armor.equip");
    }

    // ticks the client takes to hear back, from ping
    private static int pingTicks() {
        Player player = mc.player;
        ClientPacketListener connection = mc.getConnection();
        if (player == null || connection == null) return 0;
        var info = connection.getPlayerInfo(player.getUUID());
        return info == null ? 0 : (int) Math.ceil(info.getLatency() / 50.0);
    }

    private void armCorrectionGrace() {
        correctionGraceTicks = Math.max(correctionGraceTicks, CORRECTION_GRACE_TICKS + pingTicks());
    }

    // keeps endless elytra movement (horiz and vert separately) <= ENDLESS_MAX_SPEED
    void clampToEndlessLimit(PlayerMoveEvent event) {
        double x = event.movement.x(), y = event.movement.y(), z = event.movement.z();
        double horizontal = Math.hypot(x, z);
        double scale = horizontal > ENDLESS_MAX_SPEED ? ENDLESS_MAX_SPEED / horizontal : 1.0;
        double newY = Math.max(-ENDLESS_MAX_SPEED, Math.min(ENDLESS_MAX_SPEED, y));
        if (scale == 1.0 && newY == y) return;
        ((IVec3d) event.movement).meteor$set(x * scale, newY, z * scale);
    }

    private void saveRamp() {
        FlightPhysics physics = fly.flightPhysics;
        hasRamp = true;
        rampAcceleration = physics.acceleration;
        rampAtMax = physics.atMaxSpeed;
        rampDelay = physics.accelerationDelayTicks;
        rampBypassDelay = physics.bypassAccelerationDelayTicks;
        rampVerticalAcceleration = physics.verticalAcceleration;
        rampAtMaxVertical = physics.atMaxVerticalSpeed;
        rampVerticalDelay = physics.verticalAccelerationDelayTicks;
    }

    private void restoreRamp() {
        if (!hasRamp) return;
        FlightPhysics physics = fly.flightPhysics;
        physics.acceleration = rampAcceleration;
        physics.atMaxSpeed = rampAtMax;
        physics.accelerationDelayTicks = rampDelay;
        physics.bypassAccelerationDelayTicks = rampBypassDelay;
        physics.verticalAcceleration = rampVerticalAcceleration;
        physics.atMaxVerticalSpeed = rampAtMaxVertical;
        physics.verticalAccelerationDelayTicks = rampVerticalDelay;
        hasRamp = false;
    }

    void reset() {
        awaitingGlide = false;
        awaitTicks = 0;
        correctionGraceTicks = 0;
        hasRamp = false;
        glideTicks = 0;
        swapped = false;
        elytraSlot = -1;
        restoreTicks = 0;
        warnedNoChestplate = false;
        clearHidden();
    }

    private void clearHidden() {
        hidden = false;
        hiddenElytra = ItemStack.EMPTY;
        hiddenChestplate = ItemStack.EMPTY;
        hiddenSlot = -1;
    }

    // menu slot for an inventory slot (0-35) in the player's own inventory screen, or -1
    private static int menuSlotOf(Player player, int inventorySlot) {
        for (Slot slot : player.inventoryMenu.slots) {
            if (slot.container == player.getInventory() && slot.getContainerSlot() == inventorySlot) return slot.index;
        }
        return -1;
    }

    // set a slot client-side only, nothing sent
    private static void setClientSlot(Player player, int menuSlot, ItemStack stack) {
        if (menuSlot < 0) return;
        player.inventoryMenu.setItem(menuSlot, player.inventoryMenu.getStateId(), stack.copy());
    }

    // once per tick, before the glide is reopened after a swap
    void tick(Player player) {
        if (correctionGraceTicks > 0 && !swapped && !awaitingGlide) correctionGraceTicks--;

        if (swapped) {
            // server only sees the chestplate if one of its ticks lands between the swap and swap back
            // clicks one tick apart can jitter into the same server tick, glide count never resets and
            // the elytra takes damage. so hold the chestplate a bit longer
            if (++swappedTicks < HOLD_TICKS && !player.onGround()) return;
            restoreElytra(player);
            return;
        }

        if (awaitingGlide) {
            // client glide flag follows the server a tick or two late, so wait a few ticks
            // (more on a slow connection or the old flag reads as the new glide)
            if (++awaitTicks >= MIN_AWAIT_TICKS + pingTicks() && player.isFallFlying()) {
                // glide open again, if speed got knocked back meanwhile resume from where it was
                if (fly.flightPhysics.acceleration < rampAcceleration) restoreRamp();
                hasRamp = false;
                awaitingGlide = false;
                armCorrectionGrace();
            } else if (awaitTicks > REGLIDE_TIMEOUT_TICKS + pingTicks() || player.onGround()) {
                awaitingGlide = false;
                hasRamp = false;
            }
            // server counts the new glide from when it handles the swap back, not when the client sees
            // it open, so the count keeps going through the wait. resetting here made the swap too late
            glideTicks++;
            return;
        }

        if (!fly.endlessElytra.get() || !player.isFallFlying()
            || player.getItemBySlot(EquipmentSlot.CHEST).getItem() != Items.ELYTRA) {
            glideTicks = 0;
            return;
        }

        int interval = Math.min(SWAP_INTERVAL, SERVER_DAMAGE_TICKS - 1);
        if (++glideTicks < interval) return;

        // 'only on when hovering': keep the count and swap as soon as the player stops moving
        if (fly.endlessOnlyWhenHovering.get() && !hovering()) {
            glideTicks = interval;
            return;
        }

        // clicks only reach armour slots from the player's own inventory with an empty cursor,
        // so wait until that's true
        if (player.containerMenu != player.inventoryMenu || !player.containerMenu.getCarried().isEmpty()) {
            glideTicks = interval;
            return;
        }

        FindItemResult chestplate = InvUtils.find(FlightDurability::isChestplate);
        if (!chestplate.found()) {
            if (!warnedNoChestplate) {
                fly.warning("Endless Elytra needs a chestplate in your inventory.");
                warnedNoChestplate = true;
            }
            glideTicks = 0;
            return;
        }
        warnedNoChestplate = false;

        saveRamp();
        elytraSlot = chestplate.slot();

        ItemStack elytraBefore = player.getItemBySlot(EquipmentSlot.CHEST).copy();
        ItemStack chestplateBefore = player.getInventory().getItem(elytraSlot).copy();
        InvUtils.move().from(elytraSlot).toArmor(2);

        // clicks are on the way, put the client inventory back so only the server sees the swap
        // only if the click really took client side, or nothing to restore
        if (!player.getItemBySlot(EquipmentSlot.CHEST).isEmpty()
            && player.getItemBySlot(EquipmentSlot.CHEST).getItem() == chestplateBefore.getItem()
            && isElytra(player.getInventory().getItem(elytraSlot))) {
            hiddenElytra = elytraBefore;
            hiddenChestplate = chestplateBefore;
            hiddenSlot = elytraSlot;
            setClientSlot(player, CHEST_MENU_SLOT, elytraBefore);
            setClientSlot(player, menuSlotOf(player, elytraSlot), chestplateBefore);
            hidden = true;
        }
        swapped = true;
        swappedTicks = 0;
        restoreTicks = 0;
        glideTicks = 0;
        armCorrectionGrace();
    }

    // elytra back on, caller reopens the glide
    private void restoreElytra(Player player) {
        if (hidden) {
            // container screen has no armour slots, close it so the swap back works
            if (player.containerMenu != player.inventoryMenu && mc.player != null) mc.player.closeContainer();

            // client shows elytra on but server has the chestplate. sync client to server first so the
            // click back is the right one (nothing to do if the server already fixed it)
            if (player.containerMenu == player.inventoryMenu
                && player.getItemBySlot(EquipmentSlot.CHEST).getItem() == hiddenElytra.getItem()
                && player.getInventory().getItem(hiddenSlot).getItem() == hiddenChestplate.getItem()) {
                setClientSlot(player, CHEST_MENU_SLOT, hiddenChestplate);
                setClientSlot(player, menuSlotOf(player, hiddenSlot), hiddenElytra);
            }
            clearHidden();
        }

        ItemStack chest = player.getItemBySlot(EquipmentSlot.CHEST);
        if (chest.getItem() == Items.ELYTRA) {
            // something else already put an elytra back on
            finishRestore(player);
            return;
        }

        // server's had a tick to see the chestplate, if the elytra isn't where it went go look
        int slot = elytraSlot;
        if (slot < 0 || !isElytra(player.getInventory().getItem(slot))) {
            FindItemResult found = InvUtils.find(FlightDurability::isElytra);
            slot = found.found() ? found.slot() : -1;
        }

        if (slot >= 0) {
            InvUtils.move().from(slot).toArmor(2);
            finishRestore(player);
        } else if (++restoreTicks > RESTORE_TIMEOUT_TICKS) {
            reset();
        }
    }

    private void finishRestore(Player player) {
        swapped = false;
        elytraSlot = -1;
        glideTicks = 0;
        // swap ended the glide, open it again
        if (!player.onGround()) {
            fly.flightRecovery.reglideTicksLeft = VolytraFly.REGLIDE_WINDOW_TICKS;
            // right after the elytra click, no waiting for the client flag to drop: server already
            // ended the glide and packets arrive in order
            ClientPacketListener connection = mc.getConnection();
            if (connection != null) {
                connection.send(new ServerboundPlayerCommandPacket(player, ServerboundPlayerCommandPacket.Action.START_FALL_FLYING));
            }
            awaitingGlide = true;
            awaitTicks = 0;
        } else {
            hasRamp = false;
        }
    }

    // disabling or leaving the world must never leave the chestplate on
    void restoreNow() {
        Player player = mc.player;
        if (swapped && player != null && (hidden || player.getItemBySlot(EquipmentSlot.CHEST).getItem() != Items.ELYTRA)) {
            restoreElytra(player);
        }
        reset();
    }

    private static boolean isElytra(ItemStack stack) {
        return stack.getItem() == Items.ELYTRA;
    }

    // chest armour that can't glide (anything but an elytra)
    private static boolean isChestplate(ItemStack stack) {
        if (stack.isEmpty() || stack.has(DataComponents.GLIDER)) return false;
        var equippable = stack.get(DataComponents.EQUIPPABLE);
        return equippable != null && equippable.slot() == EquipmentSlot.CHEST;
    }
}
