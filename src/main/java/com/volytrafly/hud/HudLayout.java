package com.volytrafly.hud;

import com.volytrafly.modules.movement.volytrafly.VolytraFly;
import meteordevelopment.meteorclient.systems.hud.Hud;
import meteordevelopment.meteorclient.systems.hud.HudElement;
import meteordevelopment.meteorclient.utils.render.color.Color;

import static meteordevelopment.meteorclient.MeteorClient.mc;

/** Shared layout for the VolytraFly HUD cluster */
public final class HudLayout {
    // scales at 4K (2160 tall)
    private static final double REFERENCE_HEIGHT = 2160;
    private static final double SPEEDOMETER_SCALE_4K = 4.0;
    private static final double FUEL_GAUGE_SCALE_4K = 2.5;

    // position reported by another element counts as current for this long
    private static final long FRESH_MS = 500;

    private static double speedoX, speedoY, speedoScale;
    private static double speedoUnitY;
    private static long speedoAt;

    private static double panelTopEdge;   // crisp outer edge of the switches panel top border
    private static long panelAt;

    private static double assistantTopEdge;   // same for the Assistant
    private static long assistantAt;

    private HudLayout() {}

    // default scales by resolution

    private static double resolutionFactor() {
        try {
            var window = mc.getWindow();
            if (window.getHeight() > 0) {
                return window.getHeight() / REFERENCE_HEIGHT;
            }
        } catch (RuntimeException ignored) {
            // falls through to the 4K values
        }
        return 1.0;
    }

    private static double round2(double value) {
        return Math.round(value * 100.0) / 100.0;
    }

    public static double defaultSpeedometerScale() {
        return round2(SPEEDOMETER_SCALE_4K * resolutionFactor());
    }

    public static double defaultFuelGaugeScale() {
        return round2(FUEL_GAUGE_SCALE_4K * resolutionFactor());
    }

    static Color baseColor(VolytraFly module) {
        return module != null ? module.speedometerColor.get() : new Color(255, 128, 0, 255);
    }

    // true while a Flashback replay is playing
    static boolean inFlashbackReplay() {
        Object server = mc.getSingleplayerServer();
        return server != null && server.getClass().getName().startsWith("com.moulberry.flashback");
    }

    // turns Meteor's HUD on so the visuals show
    static boolean alreadyAdded(Class<? extends HudElement> type) {
        Hud hud = Hud.get();
        hud.active = true;
        for (HudElement element : hud) {
            if (type.isInstance(element)) return true;
        }
        return false;
    }

    public static boolean enabled(VolytraFly module) {
        return module == null || module.autoArrangeHud.get();
    }

    static void reportSpeedometer(double x, double y, double scale) {
        speedoX = x;
        speedoY = y;
        speedoScale = scale;
        speedoAt = System.currentTimeMillis();
    }

    static void reportSpeedometerUnitY(double unitY) {
        speedoUnitY = unitY;
    }

    // called by the switches panel with its top border edge
    static void reportPanelTop(double topEdge) {
        panelTopEdge = topEdge;
        panelAt = System.currentTimeMillis();
    }

    static void reportAssistantTop(double topEdge) {
        assistantTopEdge = topEdge;
        assistantAt = System.currentTimeMillis();
    }

    private static boolean speedometerMissing() {
        return System.currentTimeMillis() - speedoAt >= FRESH_MS;
    }

    // gap between crisp border lines of stacked pieces, and above the dial
    private static double gap() {
        return 4 * speedoScale;
    }

    // top-left for the fuel gauge, null if no speedometer
    static double[] fuelPosition(double fuelSize, double unitOffset) {
        if (speedometerMissing()) return null;
        return new double[]{speedoX - fuelSize, speedoUnitY - unitOffset};
    }

    // top-left of a neon box (switches panel or assistant)
    static double[] boxPosition(double height, double glowMargin, boolean aboveSwitches) {
        if (speedometerMissing()) return null;

        double x = speedoX + SpeedometerHud.DIAL_INSET * speedoScale - glowMargin;

        double supportTop;
        if (aboveSwitches && System.currentTimeMillis() - panelAt < FRESH_MS) {
            supportTop = panelTopEdge;
        } else {
            supportTop = speedoY + SpeedometerHud.DIAL_INSET * speedoScale;
        }

        double y = supportTop - gap() + glowMargin - height;
        return new double[]{x, y};
    }

    static double[] progressPosition(double height, double glowMargin) {
        if (speedometerMissing()) return null;

        long now = System.currentTimeMillis();
        double x = speedoX + SpeedometerHud.DIAL_INSET * speedoScale - glowMargin;

        double supportTop;
        if (now - assistantAt < FRESH_MS) {
            supportTop = assistantTopEdge;
        } else if (now - panelAt < FRESH_MS) {
            supportTop = panelTopEdge;
        } else {
            supportTop = speedoY + SpeedometerHud.DIAL_INSET * speedoScale;
        }

        return new double[]{x, supportTop - gap() + glowMargin - height};
    }

    static int mix(int from, int to, double t) {
        return (int) Math.round(from + (to - from) * t);
    }
}
