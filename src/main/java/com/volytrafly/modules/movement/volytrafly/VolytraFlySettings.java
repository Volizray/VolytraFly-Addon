/*
 * This file is part of the Meteor Client distribution (https://github.com/MeteorDevelopment/meteor-client).
 * Copyright (c) Meteor Development.
 */

package com.volytrafly.modules.movement.volytrafly;

import com.volytrafly.autonav.ButtonSetting;
import com.volytrafly.gui.ActionRowSetting;
import com.volytrafly.gui.ModePreviews;
import com.volytrafly.gui.NavPreviews;
import com.volytrafly.gui.PanelPreviews;
import com.volytrafly.gui.PanelSetting;
import com.volytrafly.gui.PanelSizing;
import com.volytrafly.gui.SpeedProfileSetting;
import com.volytrafly.gui.TabsSetting;
import com.volytrafly.gui.TileIcons;
import com.volytrafly.hud.AutonavProgressHud;
import com.volytrafly.hud.ElytraFuelHud;
import com.volytrafly.hud.HudLayout;
import com.volytrafly.hud.ModeLightsHud;
import com.volytrafly.hud.SpeedometerHud;
import com.volytrafly.hud.VolytraAssistantHud;

import meteordevelopment.meteorclient.settings.*;
import meteordevelopment.meteorclient.systems.modules.Categories;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.utils.Utils;
import meteordevelopment.meteorclient.utils.misc.Keybind;
import meteordevelopment.meteorclient.utils.render.color.SettingColor;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.entity.EntityType;

import java.util.List;
import java.util.Set;

/** Every user-facing setting, grouped like the GUI */
abstract class VolytraFlySettings extends Module {
    // top menus, only the open one's settings show
    private enum Tab {
        CORE("Speed"), EXTRAS("Flight Extras"), MODES("Modes"), VISUALS("Visuals");

        final String label;

        Tab(String label) {
            this.label = label;
        }
    }

    private Tab activeTab = Tab.CORE;

    // one button per mode in the Modes menu, only the open panel shows
    private enum Mode {
        // same order as MODE_SECTIONS: getting somewhere, flight behaviour, reacting to surroundings
        AUTOPILOT("Autopilot"), AUTOHIGHWAY("Autohighway"), AUTONAV("Autonav"),
        OVERDRIVE("Overdrive"), BYPASS("Bypass Mode"), ENDLESS("Endless Elytra"),
        AVOIDANCE("Player Avoidance"), MAPPING("Mapping Mode"), BUILDING("Building Mode");

        final String label;

        Mode(String label) {
            this.label = label;
        }
    }

    private Mode activeMode = Mode.AUTOPILOT;

    // group captions + first mode of each (3 per row so one group = one row)
    private static final List<String> MODE_SECTION_TITLES = List.of("Navigation", "Flight", "Surroundings");
    private static final int[] MODE_SECTION_STARTS = {Mode.AUTOPILOT.ordinal(), Mode.OVERDRIVE.ordinal(), Mode.AVOIDANCE.ordinal()};

    // mode panel only shows when Modes menu is open and it's the picked mode
    private IVisible onMode(Mode mode) {
        return () -> !meteorStyleOn() && activeTab == Tab.MODES && activeMode == mode;
    }

    // shows only while the given menu is open
    private IVisible onTab(Tab tab) {
        return () -> !meteorStyleOn() && activeTab == tab;
    }

    // lazy methods: settings below are still null when early panels build
    private SettingColor primaryColor() {
        return speedometerColor.get();
    }

    private SettingColor accentColor() {
        return greenColor.get();
    }

    private Double startSpeedValue() {
        return startSpeed.get();
    }

    private Double horizontalSpeedValue() {
        return horizontalSpeed.get();
    }

    private Double verticalSpeedValue() {
        return verticalSpeed.get();
    }

    // own section so they never hide, old groups kept for saved configs
    private final SettingGroup sgTabs = settings.createGroup("Menu");
    private final SettingGroup sgCore = settings.createGroup("Core Flight Mechanics");
    private final SettingGroup sgExtras = settings.createGroup("Flight Extras");
    private final SettingGroup sgAutopilot = settings.createGroup("Autopilot");
    private final SettingGroup sgAutohighway = settings.createGroup("Autohighway");
    private final SettingGroup sgAutonav = settings.createGroup("Autonav");
    private final SettingGroup sgOverdrive = settings.createGroup("Overdrive");
    private final SettingGroup sgMapping = settings.createGroup("Mapping");
    private final SettingGroup sgBuildingMode = settings.createGroup("Building Mode");
    private final SettingGroup sgBypassMode = settings.createGroup("Bypass Mode");
    private final SettingGroup sgEndlessElytra = settings.createGroup("Endless Elytra");
    private final SettingGroup sgPlayerAvoidance = settings.createGroup("Player Avoidance System");
    private final SettingGroup sgLanding = settings.createGroup("Landing");
    private final SettingGroup sgGeneral = settings.getDefaultGroup();
    private final SettingGroup sgInventory = settings.createGroup("Inventory");
    private final SettingGroup sgVisuals = settings.createGroup("Visuals");
    private final SettingGroup sgKeybinds = settings.createGroup("Keybinds");

    // plain Meteor lists instead of VolytraFly's menus. saved with the module, reset skips it
    private final Setting<Boolean> meteorStyle = sgTabs.add(new BoolSetting.Builder()
        .name("meteor-style")
        .description("Shows every setting as Meteor's standard list instead of VolytraFly's menus and panels")
        .defaultValue(false)
        .visible(() -> false)
        .build()
    );

    private boolean meteorStyleOn() {
        return meteorStyle.get();
    }

    private void toggleMeteorStyle() {
        meteorStyle.set(!meteorStyle.get());
    }

    // reset everything except menu style (that's looks, not flight)
    private void resetAllSettings() {
        for (SettingGroup group : settings) {
            for (Setting<?> setting : group) {
                if (setting != meteorStyle) setting.reset();
            }
        }
        // Meteor only rebuilds on visibility changes, so two identical rows swap
        rebuildFlip = !rebuildFlip;
    }

    private boolean rebuildFlip = false;

    private final ActionRowSetting.Button resetButton = new ActionRowSetting.Button(
        () -> "Reset to Defaults", () -> false, true, this::resetAllSettings);

    // names the action (switch style), not the current style
    private final ActionRowSetting.Button styleButton = new ActionRowSetting.Button(
        () -> meteorStyleOn() ? "Use Volytra Menu" : "Use Meteor Menu", () -> false, false, this::toggleMeteorStyle);

    {
        sgTabs.add(new ActionRowSetting(
            "reset-row", "Reset every setting to its default, or switch between Meteor's standard settings style and VolytraFly's own",
            resetButton, styleButton, this::primaryColor, () -> !rebuildFlip));
    }

    // identical to the row above, shares its buttons, only one shows (see resetAllSettings)
    {
        sgTabs.add(new ActionRowSetting(
            "reset-row-alt", "Reset every setting to its default, or switch between Meteor's standard settings style and VolytraFly's own",
            resetButton, styleButton, this::primaryColor, () -> rebuildFlip));
    }

    {
        sgTabs.add(new TabsSetting(
            "menu", "Pick which part of VolytraFly's settings to show",
            List.of("Speed", "Extras", "Modes", "Visuals"),   // short, so every button stays one line tall. "Speed" because that menu holds the speed graphs
            () -> activeTab.ordinal(), i -> activeTab = Tab.values()[i],
            this::primaryColor, () -> !meteorStyleOn(), 0, null, null).icons(List.of(
                TileIcons.tint(TileIcons.speedGraph(), 255, 190, 70),
                TileIcons.tint(TileIcons.sliders(), 110, 225, 130),
                TileIcons.tint(TileIcons.modeGrid(), 190, 130, 255),
                TileIcons.tint(TileIcons.screen(), 255, 120, 190))));
    }

    // on/off setting behind a mode's button
    private Setting<Boolean> modeSwitch(Mode mode) {
        return switch (mode) {
            case AUTOPILOT -> autoPilot;
            case AUTOHIGHWAY -> autohighway;
            case AUTONAV -> autonav;
            case BUILDING -> buildingMode;
            case MAPPING -> mappingMode;
            case AVOIDANCE -> playerAvoidance;
            case BYPASS -> bypassMode;
            case OVERDRIVE -> overdrive;
            case ENDLESS -> endlessElytra;
        };
    }

    // mode picker grid, light = mode on
    {
        sgTabs.add(new TabsSetting(
            "mode-menu", "Pick a mode to see its settings. The switch on each button turns that mode on or off",
            java.util.Arrays.stream(Mode.values()).map(m -> m.label).toList(),
            () -> activeMode.ordinal(), i -> activeMode = Mode.values()[i],
            this::primaryColor, onTab(Tab.MODES), 3,
            i -> modeSwitch(Mode.values()[i]).get(),
            i -> { Setting<Boolean> sw = modeSwitch(Mode.values()[i]); sw.set(!sw.get()); },
            MODE_SECTION_TITLES, MODE_SECTION_STARTS).icons(modeIcons()));
    }

    // icon per mode button, same order as the modes
    private static List<PanelSetting.Icon> modeIcons() {
        List<PanelSetting.Icon> icons = new java.util.ArrayList<>();
        for (Mode m : Mode.values()) {
            icons.add(switch (m) {
                case AUTOPILOT -> TileIcons.tint(TileIcons.autopilot(), 255, 235, 90);
                case AUTOHIGHWAY -> TileIcons.tint(TileIcons.autohighway(), 255, 150, 50);
                case AUTONAV -> TileIcons.tint(TileIcons.autonavRoute(), 80, 200, 255);
                case OVERDRIVE -> TileIcons.tint(TileIcons.overdrive(), 255, 120, 80);
                case BYPASS -> TileIcons.tint(TileIcons.bypass(), 190, 130, 255);
                case ENDLESS -> TileIcons.tint(TileIcons.endlessElytra(), 90, 220, 200);
                case AVOIDANCE -> TileIcons.tint(TileIcons.avoidance(), 255, 85, 85);
                case MAPPING -> TileIcons.tint(TileIcons.mapping(), 90, 220, 190);
                case BUILDING -> TileIcons.tint(TileIcons.building(), 215, 165, 100);
            });
        }
        return icons;
    }

    // keybinds first, each panel shows its own mode's keybind
    public final Setting<Keybind> mappingModeKeybind = sgKeybinds.add(new KeybindSetting.Builder()
        .name("mapping-mode-keybind")
        .description("Key to toggle Mapping Mode")
        .defaultValue(Keybind.none())
        .visible(this::meteorStyleOn)
        .build()
    );

    public final Setting<Keybind> buildingModeKeybind = sgKeybinds.add(new KeybindSetting.Builder()
        .name("building-mode-keybind")
        .description("Key to toggle Building Mode")
        .defaultValue(Keybind.none())
        .visible(this::meteorStyleOn)
        .build()
    );

    public final Setting<Keybind> bypassModeKeybind = sgKeybinds.add(new KeybindSetting.Builder()
        .name("bypass-mode-keybind")
        .description("Key to toggle Bypass Mode")
        .defaultValue(Keybind.none())
        .visible(this::meteorStyleOn)
        .build()
    );

    public final Setting<Keybind> endlessElytraKeybind = sgKeybinds.add(new KeybindSetting.Builder()
        .name("endless-elytra-keybind")
        .description("Key to toggle Endless Elytra")
        .defaultValue(Keybind.none())
        .visible(this::meteorStyleOn)
        .build()
    );

    public final Setting<Keybind> playerAvoidanceKeybind = sgKeybinds.add(new KeybindSetting.Builder()
        .name("player-avoidance-keybind")
        .description("Key to toggle Player Avoidance.")
        .defaultValue(Keybind.none())
        .visible(this::meteorStyleOn)
        .build()
    );

    public final Setting<Keybind> antiSlamKeybind = sgKeybinds.add(new KeybindSetting.Builder()
        .name("anti-slam-keybind")
        .description("Key to toggle anti-slam")
        .defaultValue(Keybind.none())
        .visible(this::meteorStyleOn)
        .build()
    );

    public final Setting<Keybind> autoPilotKeybind = sgKeybinds.add(new KeybindSetting.Builder()
        .name("auto-pilot-keybind")
        .description("Key to toggle Autopilot.")
        .defaultValue(Keybind.none())
        .visible(this::meteorStyleOn)
        .build()
    );

    public final Setting<Keybind> autohighwayKeybind = sgKeybinds.add(new KeybindSetting.Builder()
        .name("autohighway-keybind")
        .description("Key to toggle Autohighway")
        .defaultValue(Keybind.none())
        .visible(this::meteorStyleOn)
        .build()
    );

    public final Setting<Keybind> overdriveKeybind = sgKeybinds.add(new KeybindSetting.Builder()
        .name("overdrive-keybind")
        .description("Key to toggle Overdrive")
        .defaultValue(Keybind.none())
        .visible(this::meteorStyleOn)
        .build()
    );

    public final Setting<Keybind> autonavKeybind = sgKeybinds.add(new KeybindSetting.Builder()
        .name("autonav-keybind")
        .description("Key to toggle Autonav")
        .defaultValue(Keybind.none())
        .visible(this::meteorStyleOn)
        .build()
    );

    public final Setting<Keybind> autonavGoKeybind = sgKeybinds.add(new KeybindSetting.Builder()
        .name("autonav-go-keybind")
        .description("Key to start flying to the coords input in Autonav (same as the Go button)")
        .defaultValue(Keybind.none())
        .visible(() -> meteorStyleOn() && this.autonav.get())
        .build()
    );

    public final Setting<Keybind> cancelKeybind = sgKeybinds.add(new KeybindSetting.Builder()
        .name("cancel-keybind")
        .description("Key to cancel autonav")
        .defaultValue(Keybind.none())
        .visible(() -> meteorStyleOn() && this.autonav.get())
        .build()
    );

    public final Setting<Boolean> mappingMode = sgMapping.add(new BoolSetting.Builder()
        .name("mapping-mode")
        .description("Pauses the player's horizontal movement until nearby chunks are loaded")
        .defaultValue(false)
        .visible(this::meteorStyleOn)
        .build()
    );

    public final Setting<Integer> mappingRenderRadius = sgMapping.add(new IntSetting.Builder()
        .name("render-radius")
        .description("How many chunks around you need to load before you start moving again")
        .defaultValue(9)
        .min(0)
        .sliderMax(32)
        .visible(() -> meteorStyleOn() && this.mappingMode.get())
        .build()
    );

    public final Setting<Boolean> exploration = sgMapping.add(new BoolSetting.Builder()
        .name("exploration")
        .description("Explores on its own: starts from where you are and spirals outwards, mapping every chunk around the start without gaps")
        .defaultValue(false)
        .visible(() -> meteorStyleOn() && this.mappingMode.get())
        .build()
    );

    public final PanelSetting mappingPanel = sgMapping.add(new PanelSetting(
        "mapping-panel", "Pauses your horizontal movement until nearby chunks are loaded", "Mapping mode", mappingMode,
        List.of(
            PanelSetting.Item.intSlider("Render radius", mappingRenderRadius, 0, 32, "chunks")
                .hint("How many chunks around you need to load before you start moving again"),
            PanelSetting.Item.toggle("Exploration", exploration)
                .hint("Explores on its own: starts from where you are and spirals outwards, mapping every chunk around the start without gaps")
        ),
        this::primaryColor, this::accentColor, onMode(Mode.MAPPING)).keybind(mappingModeKeybind).external()
        .notes("Render radius: how many chunks must load around you before you start moving again.", "Exploration: spirals outwards from where you are, mapping every chunk without gaps.")
        .preview(PanelPreviews.mapping(mappingRenderRadius, exploration), 110));

    public final Setting<Boolean> buildingMode = sgBuildingMode.add(new BoolSetting.Builder()
        .name("building-mode")
        .description("Slows you down when blocks are nearby")
        .defaultValue(false)
        .visible(this::meteorStyleOn)
        .build()
    );

    public final Setting<Double> buildingModeDistance = sgBuildingMode.add(new DoubleSetting.Builder()
        .name("building-mode-distance")
        .description("Distance from a block that triggers the slowdown")
        .defaultValue(15.0)
        .min(0.1)
        .sliderMax(30)
        .visible(() -> meteorStyleOn() && this.buildingMode.get())
        .build()
    );

    public final Setting<Double> buildingModeMinSpeed = sgBuildingMode.add(new DoubleSetting.Builder()
        .name("building-mode-min-speed")
        .description("Speed you ease down to when near blocks")
        .defaultValue(0.7)
        .min(0)
        .sliderMax(1)
        .visible(() -> meteorStyleOn() && this.buildingMode.get())
        .build()
    );

    public final Setting<Boolean> schematicTargeting = sgBuildingMode.add(new BoolSetting.Builder()
        .name("schematic-targeting")
        .description("Flies to the nearest block of a loaded Litematica schematic that you have in your inventory")
        .defaultValue(false)
        .visible(() -> meteorStyleOn() && this.buildingMode.get())
        .build()
    );

    public final Setting<Boolean> schematicShulkerSeek = sgBuildingMode.add(new BoolSetting.Builder()
        .name("shulker-seek")
        .description("When there's no block left that it can place, it flies you to the nearest shulker box")
        .defaultValue(true)
        .visible(() -> meteorStyleOn() && this.buildingMode.get() && this.schematicTargeting.get())
        .build()
    );

    public final PanelSetting buildingModePanel = sgBuildingMode.add(new PanelSetting(
        "building-mode-panel", "Slows you down when blocks are nearby", "Building mode", buildingMode,
        List.of(
            PanelSetting.Item.slider("Slowdown distance", buildingModeDistance, 0.1, 30, 0.5, "blocks"),
            PanelSetting.Item.speed("Slowest speed", buildingModeMinSpeed, 0, 1),
            PanelSetting.Item.toggle("Schematic targeting", schematicTargeting)
                .hint("Flies to the nearest block of a loaded Litematica schematic that you are carrying, gets close, then moves on once it is placed. Pauses while a shulker box is open"),
            PanelSetting.Item.toggle("Shulker seek", schematicShulkerSeek).indent().when(schematicTargeting::get)
                .hint("When you run out of blocks the schematic needs, it flies to the nearest shulker box and holds beside it so you can restock, then heads back")
        ),
        this::primaryColor, this::accentColor, onMode(Mode.BUILDING)).keybind(buildingModeKeybind).external()
        .preview(PanelPreviews.building(buildingModeDistance, buildingModeMinSpeed, this::horizontalSpeedValue,
            this.schematicTargeting::get, this.schematicShulkerSeek::get), 130));

    public final Setting<Boolean> bypassMode = sgBypassMode.add(new BoolSetting.Builder()
        .name("bypass-mode")
        .description("Switches out acceleration with additive flight to behave more like normal elytra flight")
        .defaultValue(false)
        .visible(this::meteorStyleOn)
        .build()
    );

    public final PanelSetting bypassPanel = sgBypassMode.add(new PanelSetting(
        "bypass-mode-panel", "Switches out acceleration with additive flight to behave more like normal elytra flight", "Bypass mode", bypassMode,
        List.of(),
        this::primaryColor, this::accentColor, onMode(Mode.BYPASS)).keybind(bypassModeKeybind).external()
        .notes("Swaps acceleration for additive flight, closer to normal elytra flight.", "Only works while the forward key is held.", "Overdrive pauses while Bypass Mode is on.")
        .preview(ModePreviews.bypass(this::startSpeedValue, this::horizontalSpeedValue), 1));

    public final Setting<Boolean> endlessElytra = sgEndlessElytra.add(new BoolSetting.Builder()
        .name("endless-elytra")
        .description("Keeps your elytra from wearing down by briefly swapping it for a chestplate every so often. Needs a chestplate in your inventory. Your speed never goes above 2.999 while this is on")
        .defaultValue(false)
        .visible(this::meteorStyleOn)
        .build()
    );

    public final Setting<Boolean> endlessOnlyWhenHovering = sgEndlessElytra.add(new BoolSetting.Builder()
        .name("only-on-when-hovering")
        .description("Endless Elytra only swaps while you are standing still in the air. While you are moving the elytra wears down as normal and the 2.999 speed limit does not apply")
        .defaultValue(false)
        .visible(() -> meteorStyleOn() && this.endlessElytra.get())
        .build()
    );

    public final PanelSetting endlessElytraPanel = sgEndlessElytra.add(new PanelSetting(
        "endless-elytra-panel", "Keeps your elytra from wearing down by briefly swapping it for a chestplate every so often. Needs a chestplate in your inventory", "Endless elytra", endlessElytra,
        List.of(
            PanelSetting.Item.toggle("Only on when hovering", endlessOnlyWhenHovering)
        ),
        this::primaryColor, this::accentColor, onMode(Mode.ENDLESS)).keybind(endlessElytraKeybind).external()
        .notes("Swaps your elytra for a chestplate briefly every so often so it does not wear down.", "Needs a chestplate in your inventory.", "Your speed never goes above 2.999 while this is on.", "With \"Only on when hovering\" it only works while you stand still, and the speed limit lifts once you move.")
        .preview(ModePreviews.endless(), 1));

    public final Setting<Boolean> playerAvoidance = sgPlayerAvoidance.add(new BoolSetting.Builder()
        .name("player-avoidance")
        .description("Distances you from threats when they get close")
        .defaultValue(false)
        .visible(this::meteorStyleOn)
        .build()
    );

    public final Setting<Double> avoidanceRadius = sgPlayerAvoidance.add(new DoubleSetting.Builder()
        .name("radius")
        .description("Distance at which a player triggers avoidance")
        .defaultValue(30.0)
        .min(0)
        .sliderMax(50)
        .visible(() -> meteorStyleOn() && this.playerAvoidance.get())
        .build()
    );

    public final Setting<Boolean> avoidanceIgnoreFriends = sgPlayerAvoidance.add(new BoolSetting.Builder()
        .name("ignore-friends")
        .description("Ignores players on your friends list")
        .defaultValue(true)
        .visible(() -> meteorStyleOn() && this.playerAvoidance.get())
        .build()
    );

    public final Setting<Boolean> predictiveAvoidance = sgPlayerAvoidance.add(new BoolSetting.Builder()
        .name("predictive-avoidance")
        .description("Predicts the flight paths of players holding spears, and avoids them in advance if their path would cross your avoidance radius. Spear holders get 1.5x the player radius")
        .defaultValue(true)
        .visible(() -> meteorStyleOn() && this.playerAvoidance.get())
        .build()
    );

    public final Setting<Boolean> avoidWitherSkulls = sgPlayerAvoidance.add(new BoolSetting.Builder()
        .name("avoid-wither-skulls")
        .description("Also avoids wither skulls")
        .defaultValue(true)
        .visible(() -> meteorStyleOn() && this.playerAvoidance.get())
        .build()
    );

    public final Setting<Double> witherSkullRadius = sgPlayerAvoidance.add(new DoubleSetting.Builder()
        .name("wither-skull-radius")
        .description("Distance at which a wither skull triggers avoidance")
        .defaultValue(10.0)
        .min(0)
        .sliderMax(50)
        .visible(() -> meteorStyleOn() && this.playerAvoidance.get() && this.avoidWitherSkulls.get())
        .build()
    );

    public final Setting<Boolean> avoidArrows = sgPlayerAvoidance.add(new BoolSetting.Builder()
        .name("avoid-arrows")
        .description("Also avoids arrows")
        .defaultValue(false)
        .visible(() -> meteorStyleOn() && this.playerAvoidance.get())
        .build()
    );

    public final Setting<Double> arrowRadius = sgPlayerAvoidance.add(new DoubleSetting.Builder()
        .name("arrow-radius")
        .description("Distance at which an arrow triggers avoidance")
        .defaultValue(50.0)
        .min(0)
        .sliderMax(50)
        .visible(() -> meteorStyleOn() && this.playerAvoidance.get() && this.avoidArrows.get())
        .build()
    );

    public final Setting<Boolean> avoidBlocks = sgPlayerAvoidance.add(new BoolSetting.Builder()
        .name("avoid-blocks")
        .description("Also avoids nearby blocks while moving away from threats")
        .defaultValue(true)
        .visible(() -> meteorStyleOn() && this.playerAvoidance.get())
        .build()
    );

    public final Setting<Double> blockAvoidanceRadius = sgPlayerAvoidance.add(new DoubleSetting.Builder()
        .name("block-radius")
        .description("Distance at which a block triggers avoidance")
        .defaultValue(3.0)
        .min(0)
        .sliderMax(10)
        .visible(() -> meteorStyleOn() && this.playerAvoidance.get() && this.avoidBlocks.get())
        .build()
    );

    public final Setting<Boolean> avoidanceLateral = sgPlayerAvoidance.add(new BoolSetting.Builder()
        .name("sidestep")
        .description("Tries to move sideways to an incoming threat rather than just away")
        .defaultValue(true)
        .visible(() -> meteorStyleOn() && this.playerAvoidance.get())
        .build()
    );

    public final Setting<Set<EntityType<?>>> otherAvoidedEntities = sgPlayerAvoidance.add(new EntityTypeListSetting.Builder()
        .name("other-entities")
        .description("Extra entities to avoid")
        .filter(type -> !isAvoidanceBuiltInEntity(type))
        .visible(() -> meteorStyleOn() && this.playerAvoidance.get())
        .build()
    );

    public final Setting<Double> otherEntitiesRadius = sgPlayerAvoidance.add(new DoubleSetting.Builder()
        .name("other-entities-radius")
        .description("Distance at which the extra entities trigger avoidance")
        .defaultValue(10.0)
        .min(0)
        .sliderMax(50)
        .visible(() -> meteorStyleOn() && this.playerAvoidance.get() && !this.otherAvoidedEntities.get().isEmpty())
        .build()
    );

    public final PanelSetting avoidancePanel = sgPlayerAvoidance.add(new PanelSetting(
        "player-avoidance-panel", "Distances you from threats when they get close", "Player avoidance", playerAvoidance,
        List.of(
            PanelSetting.Item.slider("Player radius", avoidanceRadius, 0, 50, 1, "blocks"),
            PanelSetting.Item.divider("Also avoid"),
            PanelSetting.Item.toggleSlider("Wither skulls", avoidWitherSkulls, witherSkullRadius, 0, 50, 1, "blocks").accent(PanelPreviews.SKULL),
            PanelSetting.Item.toggleSlider("Arrows", avoidArrows, arrowRadius, 0, 50, 1, "blocks").accent(PanelPreviews.ARROW),
            PanelSetting.Item.toggleSlider("Blocks", avoidBlocks, blockAvoidanceRadius, 0, 10, 0.1, "blocks").accent(PanelPreviews.BLOCK),
            PanelSetting.Item.entities("Other entities", otherAvoidedEntities, otherEntitiesRadius, 0, 50, 1, "blocks").accent(PanelPreviews.OTHER),
            PanelSetting.Item.divider("Behaviour"),
            PanelSetting.Item.toggle("Ignore friends", avoidanceIgnoreFriends),
            PanelSetting.Item.toggle("Predictive avoidance", predictiveAvoidance),
            PanelSetting.Item.toggle("Sidestep", avoidanceLateral)
        ),
        this::primaryColor, this::accentColor, onMode(Mode.AVOIDANCE)).keybind(playerAvoidanceKeybind).external()
        .preview(PanelPreviews.avoidance(avoidanceRadius, avoidWitherSkulls, witherSkullRadius, avoidArrows, arrowRadius, avoidBlocks, blockAvoidanceRadius, otherAvoidedEntities, otherEntitiesRadius, avoidanceLateral, predictiveAvoidance), 100));

    public final Setting<Boolean> antiSlam = sgLanding.add(new BoolSetting.Builder()
        .name("anti-slam")
        .description("Slows you down when landing to prevent fall damage")
        .defaultValue(true)
        .visible(this::meteorStyleOn)
        .build()
    );

    public final Setting<Double> antiSlamDistance = sgLanding.add(new DoubleSetting.Builder()
        .name("anti-slam-distance")
        .description("Distance from the ground where slowing begins")
        .defaultValue(10.0)
        .min(0.1)
        .sliderMax(30)
        .visible(() -> meteorStyleOn() && this.antiSlam.get())
        .build()
    );

    public final Setting<Double> antiSlamMinDistance = sgLanding.add(new DoubleSetting.Builder()
        .name("anti-slam-min-distance")
        .description("Distance from the ground where speed reaches the minimum value")
        .defaultValue(0.5)
        .min(0)
        .sliderMax(5)
        .visible(() -> meteorStyleOn() && this.antiSlam.get())
        .build()
    );

    public final Setting<Double> antiSlamMinSpeed = sgLanding.add(new DoubleSetting.Builder()
        .name("anti-slam-min-speed")
        .description("The speed to slow down to before landing")
        .defaultValue(0.2)
        .min(0)
        .sliderMax(1)
        .visible(() -> meteorStyleOn() && this.antiSlam.get())
        .build()
    );

    {
        sgExtras.add(new PanelSetting(
            "anti-slam-panel", "Slows you down when landing to prevent fall damage", "Anti-slam", antiSlam,
            List.of(
                PanelSetting.Item.slider("Start slowing at", antiSlamDistance, 0.1, 30, 0.5, "blocks"),
                PanelSetting.Item.slider("Fully slowed at", antiSlamMinDistance, 0, 5, 0.1, "blocks"),
                PanelSetting.Item.speed("Landing speed", antiSlamMinSpeed, 0, 1)
            ),
            this::primaryColor, this::accentColor, onTab(Tab.EXTRAS)).keybind(antiSlamKeybind)
            .preview(PanelPreviews.landing(antiSlamDistance, antiSlamMinDistance, antiSlamMinSpeed, this::verticalSpeedValue), 96));
    }

    public final Setting<Double> startSpeed = sgGeneral.add(new DoubleSetting.Builder()
        .name("minimum-horizontal-speed")
        .description("The speed you start at when moving horizontally (before acceleration starts)")
        .min(0)
        .defaultValue(2.999)
        .visible(this::meteorStyleOn)
        .build()
    );

    public final Setting<Double> horizontalSpeed = sgGeneral.add(new DoubleSetting.Builder()
        .name("maximum-horizontal-speed")
        .description("The fastest horizontal speed will go (blocks per tick)")
        .defaultValue(14.999)
        .min(0)
        .visible(this::meteorStyleOn)
        .build()
    );

    public final Setting<Double> accelerationPlateau = sgGeneral.add(new DoubleSetting.Builder()
        .name("horizontal-acceleration-plateau")
        .description("The horizontal speed where acceleration will tend to 0")
        .min(0.01)
        .defaultValue(14.999)
        .visible(this::meteorStyleOn)
        .build()
    );

    public final Setting<Double> accelerationStep = sgGeneral.add(new DoubleSetting.Builder()
        .name("horizontal-acceleration-step")
        .description("How fast horizontal speed ramps up. Only change this if you know what you are doing")
        .min(0.01)
        .max(5)
        .defaultValue(0.3)
        .visible(this::meteorStyleOn)
        .build()
    );

    public final Setting<Double> verticalStartSpeed = sgGeneral.add(new DoubleSetting.Builder()
        .name("minimum-vertical-speed")
        .description("The speed you start at when moving vertically, (before acceleration starts)")
        .min(0)
        .defaultValue(5.999)
        .visible(this::meteorStyleOn)
        .build()
    );

    public final Setting<Double> verticalSpeed = sgGeneral.add(new DoubleSetting.Builder()
        .name("maximum-vertical-speed")
        .description("The fastest vertical speed will go (blocks per tick)")
        .defaultValue(5.999)
        .min(0)
        .visible(this::meteorStyleOn)
        .build()
    );

    public final Setting<Double> verticalAccelerationPlateau = sgGeneral.add(new DoubleSetting.Builder()
        .name("vertical-acceleration-plateau")
        .description("The vertical speed where acceleration will tend to 0")
        .min(0.01)
        .defaultValue(5.999)
        .visible(this::meteorStyleOn)
        .build()
    );

    public final Setting<Double> verticalAccelerationStep = sgGeneral.add(new DoubleSetting.Builder()
        .name("vertical-acceleration-step")
        .description("How fast vertical speed ramps up. Only change this if you know what you are doing")
        .min(0.01)
        .max(5)
        .defaultValue(1.0)
        .visible(this::meteorStyleOn)
        .build()
    );

    {
        sgCore.add(new SpeedProfileSetting(
            "horizontal-speed", "Drag the dots: left = start speed, right = top speed, dashed line = plateau, dot on the curve = ramp-up. Hold shift for fine control",
            "Horizontal speed", startSpeed, horizontalSpeed, accelerationPlateau, accelerationStep,
            this::primaryColor, this::accentColor, onTab(Tab.CORE)));
    }

    {
        sgCore.add(new SpeedProfileSetting(
            "vertical-speed", "Same as horizontal speed, for going down (and up too, if accelerate-upward is on)",
            "Vertical speed", verticalStartSpeed, verticalSpeed, verticalAccelerationPlateau, verticalAccelerationStep,
            this::primaryColor, this::accentColor, onTab(Tab.CORE)));
    }

    public final Setting<Double> fallMultiplier = sgGeneral.add(new DoubleSetting.Builder()
        .name("fall-multiplier")
        .description("Multiplier for how fast you fall naturally")
        .defaultValue(0)
        .min(0)
        .visible(this::meteorStyleOn)
        .build()
    );

    public final Setting<Boolean> accelerateUpward = sgGeneral.add(new BoolSetting.Builder()
        .name("accelerate-upward")
        .description("Also accelerates upwards. Not recommended if vertical speed goes above 5.999")
        .defaultValue(false)
        .visible(this::meteorStyleOn)
        .build()
    );

    public final Setting<Boolean> autoTakeOff = sgGeneral.add(new BoolSetting.Builder()
        .name("auto-take-off")
        .description("Takes off automatically without needing to double jump")
        .defaultValue(false)
        .visible(this::meteorStyleOn)
        .build()
    );

    public final Setting<Boolean> stopInWater = sgGeneral.add(new BoolSetting.Builder()
        .name("stop-in-water")
        .description("Stops flying when you touch water")
        .defaultValue(false)
        .visible(this::meteorStyleOn)
        .build()
    );

    public final Setting<Boolean> dontGoIntoUnloadedChunks = sgGeneral.add(new BoolSetting.Builder()
        .name("no-unloaded-chunks")
        .description("Stops you from flying into unloaded chunks")
        .defaultValue(false)
        .visible(this::meteorStyleOn)
        .build()
    );

    public final Setting<Boolean> noCrash = sgGeneral.add(new BoolSetting.Builder()
        .name("no-crash")
        .description("Stops you from flying into walls")
        .defaultValue(false)
        .visible(this::meteorStyleOn)
        .build()
    );

    public final Setting<Integer> crashLookAhead = sgGeneral.add(new IntSetting.Builder()
        .name("crash-look-ahead")
        .description("Distance to look ahead for walls")
        .defaultValue(3)
        .range(1, 15)
        .sliderMin(1)
        .visible(this::meteorStyleOn)
        .build()
    );

    final Setting<Boolean> instaDrop = sgGeneral.add(new BoolSetting.Builder()
        .name("insta-drop")
        .description("Instantly drops you out of flight")
        .defaultValue(false)
        .visible(this::meteorStyleOn)
        .build()
    );

    public final Setting<Boolean> limitMaxHeight = sgGeneral.add(new BoolSetting.Builder()
        .name("limit-max-height")
        .description("Stops you from flying above a set height")
        .defaultValue(true)
        .visible(this::meteorStyleOn)
        .build()
    );

    public final Setting<Double> maxHeight = sgGeneral.add(new DoubleSetting.Builder()
        .name("max-height")
        .description("The max height that you will be able to reach")
        .defaultValue(500.0)
        .min(-128)
        .sliderMax(500)
        .visible(() -> meteorStyleOn() && this.limitMaxHeight.get())
        .build()
    );

    public final Setting<Boolean> rubberbandSpeedCap = sgGeneral.add(new BoolSetting.Builder()
        .name("rubberband-speed-cap")
        .description("Checks if rubberbanding is happening frequently near this value. If it is, it'll limit your speed for a little while for smoother flight.")
        .defaultValue(true)
        .visible(this::meteorStyleOn)
        .build()
    );

    public final Setting<Double> rubberbandSpeedCapThreshold = sgGeneral.add(new DoubleSetting.Builder()
        .name("rubberband-speed-cap-threshold")
        .description("The speed you think rubberbands are happening frequently at and to limit your speed to if so")
        .defaultValue(200.0)
        .min(0)
        .sliderMax(400)
        .visible(() -> meteorStyleOn() && this.rubberbandSpeedCap.get())
        .build()
    );

    {
        sgExtras.add(new PanelSetting(
            "flight-options-panel", "Extra flight behaviour", "Flight options",
            List.of(
                PanelSetting.Item.slider("Fall multiplier", fallMultiplier, 0, 5, 0.05, "x")
                    .icon(TileIcons.tint(TileIcons.fallMultiplier(), 255, 190, 70)),
                PanelSetting.Item.toggle("Accelerate upward", accelerateUpward)
                    .icon(TileIcons.tint(TileIcons.accelerateUpward(), 120, 230, 120)),
                PanelSetting.Item.toggle("Auto take-off", autoTakeOff)
                    .icon(TileIcons.tint(TileIcons.autoTakeOff(), 255, 235, 90)),
                PanelSetting.Item.toggle("Stop in water", stopInWater)
                    .icon(TileIcons.tint(TileIcons.stopInWater(), 70, 170, 255)),
                PanelSetting.Item.toggle("No unloaded chunks", dontGoIntoUnloadedChunks)
                    .icon(TileIcons.tint(TileIcons.noUnloadedChunks(), 190, 130, 255)),
                PanelSetting.Item.toggleSlider("No crash", noCrash, crashLookAhead, 1, 15, 1, "blocks")
                    .hint("Stops you from flying into walls. The slider is how far ahead to look for them")
                    .icon(TileIcons.tint(TileIcons.noCrash(), 255, 85, 85)),
                PanelSetting.Item.toggle("Insta drop", instaDrop)
                    .icon(TileIcons.tint(TileIcons.instaDrop(), 230, 100, 220)),
                PanelSetting.Item.toggleSlider("Height limit", limitMaxHeight, maxHeight, -128, 500, 1, "blocks")
                    .hint("Stops you from flying above a set height. The slider is the highest you can reach")
                    .icon(TileIcons.tint(TileIcons.heightLimit(), 80, 225, 235)),
                PanelSetting.Item.toggleSlider("Rubberband cap", rubberbandSpeedCap, rubberbandSpeedCapThreshold, 0, 400, 1, "blocks/s")
                    .hint("Holds your speed at the slider's value for 10 seconds after 3 rubberbands just above it within 3 seconds. Set the slider to the speed you rubberband at")
                    .icon(TileIcons.tint(TileIcons.rubberbandCap(), 255, 150, 50))
            ),
            this::primaryColor, this::accentColor, onTab(Tab.EXTRAS))
            .tiles(3)
            .compact());
    }

    public final Setting<Boolean> replace = sgInventory.add(new BoolSetting.Builder()
        .name("elytra-replace")
        .description("Replaces a broken elytra with a new one")
        .defaultValue(false)
        .visible(this::meteorStyleOn)
        .build()
    );

    public final Setting<Integer> replaceDurability = sgInventory.add(new IntSetting.Builder()
        .name("replace-durability")
        .description("Durability left on the elytra before it's replaced")
        .defaultValue(2)
        .sliderRange(1, 500)
        .visible(() -> meteorStyleOn() && this.replace.get())
        .build()
    );

    public final Setting<ChestSwapMode> chestSwap = sgInventory.add(new EnumSetting.Builder<ChestSwapMode>()
        .name("chest-swap")
        .description("Swaps to an elytra when toggling this module")
        .defaultValue(ChestSwapMode.Off)
        .visible(this::meteorStyleOn)
        .build()
    );

    public final Setting<Boolean> autoReplenish = sgInventory.add(new BoolSetting.Builder()
        .name("replenish-fireworks")
        .description("Moves fireworks into a chosen hotbar slot")
        .defaultValue(false)
        .visible(this::meteorStyleOn)
        .build()
    );

    public final Setting<Integer> replenishSlot = sgInventory.add(new IntSetting.Builder()
        .name("replenish-slot")
        .description("Hotbar slot to move fireworks into")
        .defaultValue(9)
        .range(1, 9)
        .sliderRange(1, 9)
        .visible(() -> meteorStyleOn() && this.autoReplenish.get())
        .build()
    );

    {
        sgExtras.add(new PanelSetting(
            "inventory-panel", "Elytra and firework handling", "Inventory",
            List.of(
                PanelSetting.Item.toggleSlider("Elytra replace", replace, replaceDurability, 1, 500, 1, "durability")
                    .hint("Replaces a broken elytra with a new one once it has this much durability left")
                    .icon(TileIcons.tint(TileIcons.elytraReplace(), 90, 220, 200)),
                PanelSetting.Item.choice("Chest swap", chestSwap)
                    .icon(TileIcons.tint(TileIcons.chestSwap(), 215, 165, 100)),
                PanelSetting.Item.toggleSlider("Replenish fireworks", autoReplenish, replenishSlot, 1, 9, 1, "slot")
                    .hint("Moves fireworks into this hotbar slot")
                    .icon(TileIcons.tint(TileIcons.replenishFireworks(), 255, 120, 80))
            ),
            this::primaryColor, this::accentColor, onTab(Tab.EXTRAS))
            .tiles(3)
            .compact());
    }

    public final Setting<Boolean> autoPilot = sgAutopilot.add(new BoolSetting.Builder()
        .name("auto-pilot")
        .description("Moves forward automatically while elytra flying")
        .defaultValue(false)
        .visible(this::meteorStyleOn)
        .build()
    );

    public final Setting<Boolean> useFireworks = sgAutopilot.add(new BoolSetting.Builder()
        .name("use-fireworks")
        .description("Uses fireworks automatically at an interval")
        .defaultValue(false)
        .visible(() -> meteorStyleOn() && this.autoPilot.get())
        .build()
    );

    public final Setting<Double> autoPilotFireworkDelay = sgAutopilot.add(new DoubleSetting.Builder()
        .name("firework-delay")
        .description("Seconds between automatic firework uses")
        .min(1)
        .defaultValue(8)
        .sliderMax(20)
        .visible(() -> meteorStyleOn() && this.autoPilot.get() && this.useFireworks.get())
        .build()
    );

    public final Setting<Double> autoPilotMinimumHeight = sgAutopilot.add(new DoubleSetting.Builder()
        .name("minimum-height")
        .description("Minimum height autopilot needs before it flies forward")
        .defaultValue(120)
        .min(-128)
        .sliderMax(260)
        .visible(() -> meteorStyleOn() && this.autoPilot.get())
        .build()
    );

    public final PanelSetting autopilotPanel = sgAutopilot.add(new PanelSetting(
        "auto-pilot-panel", "Moves forward automatically while elytra flying", "Autopilot", autoPilot,
        List.of(
            PanelSetting.Item.slider("Minimum height", autoPilotMinimumHeight, -128, 260, 1, "blocks"),
            PanelSetting.Item.toggleSlider("Fireworks", useFireworks, autoPilotFireworkDelay, 1, 20, 0.5, "seconds")
                .hint("Uses a firework automatically at this interval (seconds between each one)")
        ),
        this::primaryColor, this::accentColor, onMode(Mode.AUTOPILOT)).keybind(autoPilotKeybind).external()
        .preview(ModePreviews.autopilot(this.autoPilotMinimumHeight::get, this.useFireworks::get, this.autoPilotFireworkDelay::get), 110));

    public final Setting<Boolean> autohighway = sgAutohighway.add(new BoolSetting.Builder()
        .name("autohighway")
        .description("Locks onto the nearest highway and travels along it with Autonav's navigation, going round anything in the way")
        .defaultValue(false)
        .visible(this::meteorStyleOn)
        .build()
    );

    public final Setting<HighwayDirection> highwayDirection = sgAutohighway.add(new EnumSetting.Builder<HighwayDirection>()
        .name("highway-direction")
        .description("Which way to fly along the highway, relative to the world centre (0, 0)")
        .defaultValue(HighwayDirection.AwayFromCentre)
        .visible(() -> meteorStyleOn() && this.autohighway.get())
        .build()
    );

    public final PanelSetting autohighwayPanel = sgAutohighway.add(new PanelSetting(
        "autohighway-panel", "Locks onto the nearest highway and travels along it with Autonav's navigation, going round anything in the way", "Autohighway", autohighway,
        List.of(
            PanelSetting.Item.choice("Direction", highwayDirection)
        ),
        this::primaryColor, this::accentColor, onMode(Mode.AUTOHIGHWAY)).keybind(autohighwayKeybind).external()
        .preview(NavPreviews.autohighway(() -> this.highwayDirection.get() == HighwayDirection.TowardsCentre), 120));

    public final Setting<Boolean> overdrive = sgOverdrive.add(new BoolSetting.Builder()
        .name("overdrive")
        .description("Applies dark magic to force near-instant acceleration to max speed. Paused while Bypass Mode, Autonav or Autohighway is on")
        .defaultValue(false)
        .visible(this::meteorStyleOn)
        .build()
    );

    public final PanelSetting overdrivePanel = sgOverdrive.add(new PanelSetting(
        "overdrive-panel", "Applies dark magic to force near-instant acceleration to max speed. Paused while Bypass Mode, Autonav or Autohighway is on", "Overdrive", overdrive,
        List.of(),
        this::primaryColor, this::accentColor, onMode(Mode.OVERDRIVE)).keybind(overdriveKeybind).external()
        .notes("Forces near-instant acceleration to max speed.", "Paused while Bypass Mode, Autonav or Autohighway is on.")
        .preview(ModePreviews.overdrive(this::startSpeedValue, this::horizontalSpeedValue), 120));

    public final Setting<Boolean> autonav = sgAutonav.add(new BoolSetting.Builder()
        .name("autonav")
        .description("Input coords or click on a position in Xaero's world map and autonav will take you there!")
        .defaultValue(false)
        .visible(this::meteorStyleOn)
        .build()
    );

    public final Setting<MapClickButton> navButton = sgAutonav.add(new EnumSetting.Builder<MapClickButton>()
        .name("click-button")
        .description("Which button to use when selecting coords on Xaero's world map")
        .defaultValue(MapClickButton.Middle)
        .visible(() -> meteorStyleOn() && this.autonav.get())
        .build()
    );

    public final Setting<Boolean> autonavCloseMap = sgAutonav.add(new BoolSetting.Builder()
        .name("close-map-on-click")
        .description("Closes the map once you've selected a location")
        .defaultValue(true)
        .visible(() -> meteorStyleOn() && this.autonav.get())
        .build()
    );

    public final Setting<Boolean> avoidLava = sgAutonav.add(new BoolSetting.Builder()
        .name("avoid-lava")
        .description("Autonav will try to plot its way around lava")
        .defaultValue(true)
        .visible(() -> meteorStyleOn() && this.autonav.get())
        .build()
    );

    public final Setting<Boolean> avoidWater = sgAutonav.add(new BoolSetting.Builder()
        .name("avoid-water")
        .description("Autonav will try to plot its way around water")
        .defaultValue(false)
        .visible(() -> meteorStyleOn() && this.autonav.get())
        .build()
    );

    public final Setting<Double> autonavArrivalRadius = sgAutonav.add(new DoubleSetting.Builder()
        .name("arrival-radius")
        .description("How far from the coords is considered an acceptable point to end the route")
        .defaultValue(30.0)
        .min(1.0)
        .sliderMax(50.0)
        .visible(() -> meteorStyleOn() && this.autonav.get())
        .build()
    );

    public final Setting<Boolean> prioritiseHighways = sgAutonav.add(new BoolSetting.Builder()
        .name("prioritise-highways")
        .description("Autonav will identify highways that can get you to your location quicker")
        .defaultValue(false)
        .visible(() -> meteorStyleOn() && this.autonav.get())
        .build()
    );

    public final Setting<Integer> gotoX = sgAutonav.add(new IntSetting.Builder()
        .name("x-coords")
        .description("X coord to fly to")
        .defaultValue(0)
        .min(-30000000)
        .max(30000000)
        .noSlider()
        .visible(() -> meteorStyleOn() && this.autonav.get())
        .build()
    );

    public final Setting<Integer> gotoZ = sgAutonav.add(new IntSetting.Builder()
        .name("z-coords")
        .description("Z coord to fly to")
        .defaultValue(0)
        .min(-30000000)
        .max(30000000)
        .noSlider()
        .visible(() -> meteorStyleOn() && this.autonav.get())
        .build()
    );

    public final ButtonSetting autonavGo = sgAutonav.add(new ButtonSetting(
        "go", "Start flying to the coords input above", "Go", () -> meteorStyleOn() && this.autonav.get()));

    public final PanelSetting autonavPanel = sgAutonav.add(new PanelSetting(
        "autonav-panel", "Input coords or click on a position in Xaero's world map and autonav will take you there!", "Autonav", autonav,
        List.of(
            PanelSetting.Item.number("X coordinate", gotoX, -30000000, 30000000, "").hint("X coord to fly to. Click the box and type"),
            PanelSetting.Item.number("Z coordinate", gotoZ, -30000000, 30000000, "").hint("Z coord to fly to. Click the box and type"),
            PanelSetting.Item.button("Fly to the coords", autonavGo),
            PanelSetting.Item.divider("Route"),
            PanelSetting.Item.toggle("Avoid lava", avoidLava).accent(NavPreviews.LAVA),
            PanelSetting.Item.toggle("Avoid water", avoidWater).accent(NavPreviews.WATER),
            PanelSetting.Item.toggle("Prioritise highways", prioritiseHighways).accent(NavPreviews.HIGHWAY),
            PanelSetting.Item.slider("Arrival radius", autonavArrivalRadius, 1, 50, 1, "blocks"),
            PanelSetting.Item.choice("Map click button", navButton),
            PanelSetting.Item.toggle("Close map on click", autonavCloseMap),
            PanelSetting.Item.divider("Keys"),
            PanelSetting.Item.keybind("Go key", autonavGoKeybind),
            PanelSetting.Item.keybind("Cancel key", cancelKeybind)
        ),
        this::primaryColor, this::accentColor, onMode(Mode.AUTONAV)).keybind(autonavKeybind).external()
        .preview(NavPreviews.autonav(avoidLava::get, avoidWater::get, prioritiseHighways::get, autonavArrivalRadius::get,
            () -> navButton.get().name(), autonavCloseMap::get), 120));

    // mode panels share one spot so they're all as tall as the tallest, otherwise the
    // window resized on every pick
    {
        PanelSetting.sameHeight(autopilotPanel, autohighwayPanel, autonavPanel, overdrivePanel, bypassPanel,
            endlessElytraPanel, avoidancePanel, mappingPanel, buildingModePanel);
        autohighwayPanel.previewSizeOf(autonavPanel);
    }

    public final Setting<Boolean> autoArrangeHud = sgVisuals.add(new BoolSetting.Builder()
        .name("auto-arrange-HUD")
        .description("Arranges the HUD on the screen for you")
        .defaultValue(true)
        .visible(this::meteorStyleOn)
        .build()
    );

    public final Setting<Boolean> speedometer = sgVisuals.add(new BoolSetting.Builder()
        .name("speedometer")
        .description("Shows a speedometer HUD while VolytraFly is on")
        .defaultValue(true)
        .onChanged(enabled -> { if (enabled && Utils.canUpdate()) SpeedometerHud.ensureAdded(); })
        .visible(this::meteorStyleOn)
        .build()
    );

    public final Setting<Double> speedometerScale = sgVisuals.add(new DoubleSetting.Builder()
        .name("speedometer-scale")
        .description("Size of the speedometer")
        .defaultValue(HudLayout.defaultSpeedometerScale())
        .min(0.3)
        .sliderRange(0.5, 10)
        .visible(() -> meteorStyleOn() && this.speedometer.get())
        .build()
    );

    public final Setting<Boolean> modeLights = sgVisuals.add(new BoolSetting.Builder()
        .name("switches")
        .description("Shows a panel with lights for each toggleable mode")
        .defaultValue(true)
        .onChanged(enabled -> { if (enabled && Utils.canUpdate()) ModeLightsHud.ensureAdded(); })
        .visible(this::meteorStyleOn)
        .build()
    );

    public final Setting<Boolean> fuelGauge = sgVisuals.add(new BoolSetting.Builder()
        .name("fuel-gauge")
        .description("Shows a gauge next to the speedometer for elytra durability")
        .defaultValue(true)
        .onChanged(enabled -> { if (enabled && Utils.canUpdate()) ElytraFuelHud.ensureAdded(); })
        .visible(this::meteorStyleOn)
        .build()
    );

    public final Setting<Double> fuelGaugeScale = sgVisuals.add(new DoubleSetting.Builder()
        .name("fuel-gauge-scale")
        .description("Size of the fuel gauge")
        .defaultValue(HudLayout.defaultFuelGaugeScale())
        .min(0.3)
        .sliderRange(0.5, 3)
        .visible(() -> meteorStyleOn() && this.fuelGauge.get())
        .build()
    );

    public final Setting<Boolean> volytraAssistant = sgVisuals.add(new BoolSetting.Builder()
        .name("volytra-assistant")
        .description("A friendly assistant to explain what VolytraFly is doing while you fly")
        .defaultValue(true)
        .onChanged(enabled -> { if (enabled && Utils.canUpdate()) VolytraAssistantHud.ensureAdded(); })
        .visible(this::meteorStyleOn)
        .build()
    );

    public final Setting<FutureSightMode> futureSight = sgVisuals.add(new EnumSetting.Builder<FutureSightMode>()
        .name("future-sight-mode")
        .description("Creates targets showing where a player will be in the next second. Ignore Friends leaves friends out")
        .defaultValue(FutureSightMode.Off)
        .visible(this::meteorStyleOn)
        .build()
    );

    public final Setting<Boolean> autonavRoute = sgVisuals.add(new BoolSetting.Builder()
        .name("autonav-route")
        .description("Shows autonav's plotted route")
        .defaultValue(true)
        .visible(this::meteorStyleOn)
        .build()
    );

    public final Setting<Boolean> navProgress = sgVisuals.add(new BoolSetting.Builder()
        .name("autonav-progress")
        .description("Shows a loading bar above the Volytra Assistant with how far along the way to the Autonav destination you are, and an estimated time of arrival")
        .defaultValue(true)
        .onChanged(enabled -> { if (enabled && Utils.canUpdate()) AutonavProgressHud.ensureAdded(); })
        .visible(this::meteorStyleOn)
        .build()
    );

    public final Setting<Boolean> mappingVisual = sgVisuals.add(new BoolSetting.Builder()
        .name("mapping-mode-visual")
        .description("While Mapping Mode is on, outlines the outer edge of the chunks that have loaded")
        .defaultValue(true)
        .visible(this::meteorStyleOn)
        .build()
    );

    public final Setting<Boolean> explorationVisual = sgVisuals.add(new BoolSetting.Builder()
        .name("exploration-visual")
        .description("While Exploration is on, shades every chunk it has mapped on one flat surface beneath the world")
        .defaultValue(true)
        .visible(this::meteorStyleOn)
        .build()
    );

    public final Setting<Boolean> crtOverlay = sgVisuals.add(new BoolSetting.Builder()
        .name("CRT-overlay")
        .description("Keeps a retro CRT look on the visuals")
        .defaultValue(true)
        .visible(this::meteorStyleOn)
        .build()
    );

    public final Setting<Boolean> recommendedFont = sgVisuals.add(new BoolSetting.Builder()
        .name("recommended-font")
        .description("Keeps the visuals on Minecraft's normal font. Turn this off to use Meteor's custom font instead")
        .defaultValue(true)
        .visible(this::meteorStyleOn)
        .build()
    );

    public final Setting<SettingColor> speedometerColor = sgVisuals.add(new ColorSetting.Builder()
        .name("primary-colour")
        .description("Main colour of VolytraFly's visuals")
        .defaultValue(new SettingColor(255, 128, 0, 255))
        .visible(this::meteorStyleOn)
        .build()
    );

    public final Setting<SettingColor> greenColor = sgVisuals.add(new ColorSetting.Builder()
        .name("secondary-colour")
        .description("Secondary colour of VolytraFly's visuals")
        .defaultValue(new SettingColor(0, 255, 70, 255))
        .visible(this::meteorStyleOn)
        .build()
    );

    public final Setting<Integer> menuWidth = sgVisuals.add(new IntSetting.Builder()
        .name("menu-width")
        .description("How wide VolytraFly's menu is, as a percentage of its usual width. Applies when you let go of the slider")
        .defaultValue(100)
        .range(70, 150)
        .sliderRange(70, 150)
        .visible(() -> false)
        .build()
    );

    {
        PanelSizing.widthFrom(() -> menuWidth.get() / 100.0, () -> rebuildFlip = !rebuildFlip);
        PanelSizing.ownsWindowWhen(() -> !meteorStyleOn());
    }

    // all HUD elements + visuals in one tile grid, same look as Flight Extras
    {
        sgVisuals.add(new PanelSetting(
            "hud-elements-panel", "Which HUD elements and visuals VolytraFly shows", "HUD elements",
            List.of(
                PanelSetting.Item.toggleSlider("Speedometer", speedometer, speedometerScale, 0.5, 10, 0.1, "x")
                    .hint("Shows a speedometer HUD while VolytraFly is on. The slider is its size")
                    .icon(TileIcons.tint(TileIcons.speedometer(), 255, 160, 50)),
                PanelSetting.Item.toggleSlider("Fuel gauge", fuelGauge, fuelGaugeScale, 0.5, 3, 0.1, "x")
                    .hint("Shows a gauge next to the speedometer for elytra durability. The slider is its size")
                    .icon(TileIcons.tint(TileIcons.fuelGauge(), 110, 230, 110)),
                PanelSetting.Item.toggle("Switches", modeLights)
                    .hint("Shows a panel with lights for each toggleable mode")
                    .icon(TileIcons.tint(TileIcons.switches(), 255, 230, 90)),
                PanelSetting.Item.toggle("Volytra Assistant", volytraAssistant)
                    .hint("A friendly assistant to explain what VolytraFly is doing while you fly")
                    .icon(TileIcons.tint(TileIcons.assistant(), 255, 140, 200)),
                PanelSetting.Item.choice("Future Sight", futureSight)
                    .hint("Creates targets showing where a player will be in the next second. Click again to leave friends out, once more to turn it off")
                    .icon(TileIcons.tint(TileIcons.futureSight(() -> futureSight.get() == FutureSightMode.IgnoreFriends), 180, 130, 255)),
                PanelSetting.Item.toggle("Autonav route", autonavRoute)
                    .hint("Shows autonav's plotted route")
                    .icon(TileIcons.tint(TileIcons.autonavRoute(), 80, 200, 255)),
                PanelSetting.Item.toggle("Progress bar", navProgress)
                    .hint("Shows a loading bar above the Volytra Assistant with how far along the way to the Autonav destination you are, and an estimated time of arrival")
                    .icon(TileIcons.tint(TileIcons.progressBar(), 120, 235, 140)),
                PanelSetting.Item.toggle("Mapping visual", mappingVisual)
                    .hint("While Mapping Mode is on, outlines the outer edge of the chunks that have loaded inside its render radius")
                    .icon(TileIcons.tint(TileIcons.mapping(), 90, 220, 190)),
                PanelSetting.Item.toggle("Exploration shading", explorationVisual)
                    .hint("While Exploration is on, shades every chunk it has mapped on one flat surface beneath the world. The shading stays until you turn Exploration off")
                    .icon(TileIcons.tint(TileIcons.exploration(), 255, 190, 80))
            ),
            this::primaryColor, this::accentColor, onTab(Tab.VISUALS))
            .tiles(3)
            .compact());
    }

    {
        sgVisuals.add(new PanelSetting(
            "look-panel", "How all of VolytraFly's visuals look", "Look and colours",
            List.of(
                PanelSetting.Item.toggle("CRT overlay", crtOverlay)
                    .icon(TileIcons.tint(TileIcons.crtOverlay(), 140, 255, 160)),
                PanelSetting.Item.toggle("Recommended font", recommendedFont)
                    .hint("Keeps the visuals on Minecraft's normal font. Turn this off to use Meteor's custom font instead (needs Meteor's custom font to be on, and is slower)")
                    .icon(TileIcons.tint(TileIcons.recommendedFont(), 200, 210, 255)),
                PanelSetting.Item.toggle("Auto-arrange HUD", autoArrangeHud)
                    .icon(TileIcons.tint(TileIcons.autoArrangeHud(), 80, 170, 255)),
                PanelSetting.Item.intSlider("Menu width", menuWidth, 70, 150, "%")
                    .hint("How wide VolytraFly's menu is, compared with usual. It resizes when you let go of the slider")
                    .icon(TileIcons.tint(TileIcons.menuWidth(), 255, 150, 120)),
                PanelSetting.Item.color("Primary colour", speedometerColor)
                    .icon(TileIcons.colourSwatch(speedometerColor)),
                PanelSetting.Item.color("Secondary colour", greenColor)
                    .icon(TileIcons.colourSwatch(greenColor))
            ),
            this::primaryColor, this::accentColor, onTab(Tab.VISUALS))
            .tiles(3)
            .compact());
    }

    VolytraFlySettings() {
        super(Categories.Movement, "volytra-fly", "Max-speed elytra flight for 6b6t");
    }

    // make sure each enabled visual has its HUD element
    void ensureVisualsAdded() {
        if (!Utils.canUpdate()) return;
        if (speedometer.get()) SpeedometerHud.ensureAdded();
        if (modeLights.get()) ModeLightsHud.ensureAdded();
        if (volytraAssistant.get()) VolytraAssistantHud.ensureAdded();
        if (navProgress.get()) AutonavProgressHud.ensureAdded();
        if (fuelGauge.get()) ElytraFuelHud.ensureAdded();
    }

    // entities that already have their own avoidance options (players, wither skulls, arrows)
    private static boolean isAvoidanceBuiltInEntity(EntityType<?> type) {
        String path = BuiltInRegistries.ENTITY_TYPE.getKey(type).getPath();
        return path.equals("player") || path.equals("wither_skull") || path.equals("arrow");
    }
}
