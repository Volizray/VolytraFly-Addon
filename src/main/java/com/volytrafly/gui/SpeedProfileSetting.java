package com.volytrafly.gui;

import meteordevelopment.meteorclient.settings.IVisible;
import meteordevelopment.meteorclient.settings.Setting;
import meteordevelopment.meteorclient.utils.render.color.SettingColor;
import net.minecraft.nbt.CompoundTag;

import java.util.function.Supplier;

/** draggable speed graph for four real settings, stores nothing itself */
public class SpeedProfileSetting extends Setting<Boolean> {
    public final String heading;
    public final Setting<Double> start, top, plateau, step;
    public final Supplier<SettingColor> primary, secondary;

    public SpeedProfileSetting(String name, String description, String heading,
                               Setting<Double> start, Setting<Double> top, Setting<Double> plateau, Setting<Double> step,
                               Supplier<SettingColor> primary, Supplier<SettingColor> secondary, IVisible visible) {
        super(name, description, false, null, null, visible);
        this.heading = heading;
        this.start = start;
        this.top = top;
        this.plateau = plateau;
        this.step = step;
        this.primary = primary;
        this.secondary = secondary;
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
