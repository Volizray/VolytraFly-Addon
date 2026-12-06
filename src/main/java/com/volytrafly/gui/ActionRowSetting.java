package com.volytrafly.gui;

import meteordevelopment.meteorclient.settings.IVisible;
import meteordevelopment.meteorclient.settings.Setting;
import meteordevelopment.meteorclient.utils.render.color.SettingColor;
import net.minecraft.nbt.CompoundTag;

import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

/**
 * two action buttons side by side posing as a setting. stores nothing, each button runs its action
 */
public class ActionRowSetting extends Setting<Boolean> {
    // how long a confirm button waits for the second click
    private static final long CONFIRM_NANOS = 3_000_000_000L;

    public static final class Button {
        private final Supplier<String> label;
        private final BooleanSupplier lit;
        private final boolean confirm;
        private final Runnable action;
        private long armedUntil = 0;

        // label re-read every frame. lit = drawn as on, confirm = needs a second click
        public Button(Supplier<String> label, BooleanSupplier lit, boolean confirm, Runnable action) {
            this.label = label;
            this.lit = lit;
            this.confirm = confirm;
            this.action = action;
        }

        // waiting for 2nd click
        boolean armed() {
            return armedUntil != 0 && System.nanoTime() < armedUntil;
        }

        String text() {
            return armed() ? "Confirm reset?" : label.get();
        }

        boolean isLit() {
            return armed() || lit.getAsBoolean();
        }

        void press() {
            if (!confirm) {
                action.run();
            } else if (armed()) {
                armedUntil = 0;
                action.run();
            } else {
                armedUntil = System.nanoTime() + CONFIRM_NANOS;
            }
        }
    }

    public final Button left, right;
    public final Supplier<SettingColor> primary;

    public ActionRowSetting(String name, String description, Button left, Button right,
                            Supplier<SettingColor> primary, IVisible visible) {
        super(name, description, false, null, null, visible);
        this.left = left;
        this.right = right;
        this.primary = primary;
    }

    @Override
    public Boolean parseImpl(String str) {
        return false;
    }

    @Override
    public boolean isValueValid(Boolean value) {
        return true;
    }

    @Override
    public CompoundTag save(CompoundTag tag) {
        return tag;
    }

    @Override
    public Boolean load(CompoundTag tag) {
        return false;
    }
}
