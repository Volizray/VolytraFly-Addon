package com.volytrafly;

import com.volytrafly.autonav.ButtonSetting;
import com.volytrafly.gui.ActionRowSetting;
import com.volytrafly.gui.ActionRowWidget;
import com.volytrafly.gui.LayoutEnds;
import com.volytrafly.gui.PanelSetting;
import com.volytrafly.gui.PanelWidget;
import com.volytrafly.gui.SpeedProfileSetting;
import com.volytrafly.gui.SpeedProfileWidget;
import com.volytrafly.gui.TabsSetting;
import com.volytrafly.gui.TabsWidget;
import com.volytrafly.hud.AutonavProgressHud;
import com.volytrafly.hud.AutonavRouteVisual;
import com.volytrafly.hud.VolytraAssistantHud;
import com.volytrafly.hud.ElytraFuelHud;
import com.volytrafly.hud.FutureSightVisual;
import com.volytrafly.hud.MappingVisual;
import com.volytrafly.hud.ModeLightsHud;
import com.volytrafly.hud.SpeedometerHud;
import com.volytrafly.modules.movement.volytrafly.VolytraFly;
import com.mojang.logging.LogUtils;
import meteordevelopment.meteorclient.MeteorClient;
import meteordevelopment.meteorclient.addons.GithubRepo;
import meteordevelopment.meteorclient.addons.MeteorAddon;
import meteordevelopment.meteorclient.gui.widgets.WLabel;
import meteordevelopment.meteorclient.gui.widgets.containers.WTable;
import meteordevelopment.meteorclient.gui.widgets.pressable.WButton;
import meteordevelopment.meteorclient.gui.utils.SettingsWidgetFactory;
import meteordevelopment.meteorclient.systems.hud.Hud;
import meteordevelopment.meteorclient.systems.hud.HudGroup;
import meteordevelopment.meteorclient.systems.modules.Modules;
import org.slf4j.Logger;

public class VolytraFlyAddon extends MeteorAddon {
    public static final Logger LOG = LogUtils.getLogger();
    public static final HudGroup HUD_GROUP = new HudGroup("VolytraFly");

    @Override
    public void onInitialize() {
        LOG.info("Initializing VolytraFly");

        SettingsWidgetFactory.registerCustomFactory(ButtonSetting.class, theme -> (table, setting) -> {
            ButtonSetting button = (ButtonSetting) setting;
            WButton widget = table.add(theme.button(button.buttonText)).expandCellX().widget();
            widget.action = () -> button.action.run();
        });

        SettingsWidgetFactory.registerCustomFactory(SpeedProfileSetting.class, theme -> (table, setting) -> {
            table.add(new SpeedProfileWidget(theme, (SpeedProfileSetting) setting)).expandCellX();
            blankName(table);
        });

        // reset/style buttons
        SettingsWidgetFactory.registerCustomFactory(ActionRowSetting.class, theme -> (table, setting) -> {
            table.add(new ActionRowWidget(theme, (ActionRowSetting) setting)).expandCellX();
            blankName(table);
        });

        // tab row
        SettingsWidgetFactory.registerCustomFactory(TabsSetting.class, theme -> (table, setting) -> {
            table.add(new TabsWidget(theme, (TabsSetting) setting)).expandCellX();
            blankName(table);
        });

        // panels
        SettingsWidgetFactory.registerCustomFactory(PanelSetting.class, theme -> (table, setting) -> {
            table.add(new PanelWidget(theme, (PanelSetting) setting)).expandCellX();
            blankName(table);
        });

        VolytraFly module = new VolytraFly();
        module.autonavGo.action = module::goToTypedCoords;
        Modules.get().add(module);

        Hud.get().register(SpeedometerHud.INFO);
        Hud.get().register(ModeLightsHud.INFO);
        Hud.get().register(VolytraAssistantHud.INFO);
        Hud.get().register(AutonavProgressHud.INFO);
        Hud.get().register(ElytraFuelHud.INFO);

        // these visuals live outside the module
        MeteorClient.EVENT_BUS.subscribe(new FutureSightVisual());
        MeteorClient.EVENT_BUS.subscribe(new AutonavRouteVisual());
        MeteorClient.EVENT_BUS.subscribe(new MappingVisual());
        MeteorClient.EVENT_BUS.subscribe(new LayoutEnds());
    }

    // meteor adds a name label left of every setting, our widgets have their own heading so blank it
    private static void blankName(WTable table) {
        int n = table.cells.size();
        if (n >= 2 && table.cells.get(n - 2).widget() instanceof WLabel label) {
            label.set("");
            label.tooltip = null;
        }
    }

    @Override
    public String getPackage() {
        return "com.volytrafly";
    }

    @Override
    public GithubRepo getRepo() {
        return new GithubRepo("Volizray", "VolytraFly-Addon");
    }
}
