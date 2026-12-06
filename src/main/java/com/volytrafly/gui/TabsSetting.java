package com.volytrafly.gui;

import meteordevelopment.meteorclient.settings.IVisible;
import meteordevelopment.meteorclient.settings.Setting;
import meteordevelopment.meteorclient.utils.render.color.SettingColor;
import net.minecraft.nbt.CompoundTag;

import java.util.List;
import java.util.function.IntConsumer;
import java.util.function.IntPredicate;
import java.util.function.IntSupplier;
import java.util.function.Supplier;

/** row of menu buttons, stores nothing, module tracks the open menu */
public class TabsSetting extends Setting<Boolean> {
    public final List<String> labels;
    public final IntSupplier selected;
    public final IntConsumer select;
    public final Supplier<SettingColor> primary;
    // buttons per row, 0 = all in one row
    public final int columns;
    // is the feature behind a button on (small light), null = no lights
    public final IntPredicate lit;
    // flips the feature behind a button (switch on each), null = buttons only pick
    public final IntConsumer flip;
    // optional section captions, sectionStarts[i] = first button of section i
    public final List<String> sectionTitles;
    public final int[] sectionStarts;
    // optional animated picture per button, left of the mode buttons
    public List<PanelSetting.Icon> icons;

    // grid with columns per row, each button has a switch: lit = on, flip toggles
    public TabsSetting(String name, String description, List<String> labels, IntSupplier selected, IntConsumer select,
                       Supplier<SettingColor> primary, IVisible visible, int columns, IntPredicate lit, IntConsumer flip) {
        this(name, description, labels, selected, select, primary, visible, columns, lit, flip, null, null);
    }

    // same grid in captioned sections, each starts a new row
    public TabsSetting(String name, String description, List<String> labels, IntSupplier selected, IntConsumer select,
                       Supplier<SettingColor> primary, IVisible visible, int columns, IntPredicate lit, IntConsumer flip,
                       List<String> sectionTitles, int[] sectionStarts) {
        super(name, description, false, null, null, visible);
        this.sectionTitles = sectionTitles;
        this.sectionStarts = sectionStarts;
        this.labels = labels;
        this.selected = selected;
        this.select = select;
        this.primary = primary;
        this.columns = columns;
        this.lit = lit;
        this.flip = flip;
    }

    // one animated picture per button, same order as the labels
    public TabsSetting icons(List<PanelSetting.Icon> icons) {
        this.icons = icons;
        return this;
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
