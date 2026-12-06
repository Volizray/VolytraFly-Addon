package com.volytrafly.hud;

import com.volytrafly.VolytraFlyAddon;
import com.volytrafly.modules.movement.volytrafly.VolytraFly;
import meteordevelopment.meteorclient.systems.hud.Hud;
import meteordevelopment.meteorclient.systems.hud.HudElement;
import meteordevelopment.meteorclient.systems.hud.HudElementInfo;
import meteordevelopment.meteorclient.systems.hud.HudRenderer;
import meteordevelopment.meteorclient.systems.hud.XAnchor;
import meteordevelopment.meteorclient.systems.hud.YAnchor;
import meteordevelopment.meteorclient.systems.hud.screens.HudEditorScreen;
import meteordevelopment.meteorclient.systems.modules.Modules;
import meteordevelopment.meteorclient.utils.render.color.Color;

import static com.volytrafly.hud.HudLayout.mix;

/** Switches panel, same look as SpeedometerHud */
public class ModeLightsHud extends HudElement {
    public static final HudElementInfo<ModeLightsHud> INFO = new HudElementInfo<>(
        VolytraFlyAddon.HUD_GROUP,
        "volytrafly-switches",
        "Switch panel for VolytraFly's toggleable modes",
        ModeLightsHud::new
    );

    // grid and light sizes in px at scale 1
    static final int MAX_ROWS = 5;
    static final double LIGHT_DIAMETER = 12;
    static final double ROW_GAP = 10;
    private static final double COLUMN_GAP = 16;
    private static final double LABEL_GAP = 7;
    static final double LABEL_SCALE = 0.55;

    static final double CONTENT_PADDING = 9;
    static final double CORNER_RADIUS = 8;
    static final double BORDER_THICKNESS = 2;

    private static final double SEGMENT_STEP = Math.toRadians(6);

    private final Color scratch = new Color(255, 255, 255, 255);

    private final CrtEffect crt = new CrtEffect();

    private boolean layoutValid;
    private double layoutSpeedometerScale;
    private boolean layoutCustomFont;
    private double layoutWidth, layoutHeight, layoutInset;

    public ModeLightsHud() {
        super(INFO);
    }

    // adds a switches panel above the speedometer's default spot
    public static void ensureAdded() {
        if (HudLayout.alreadyAdded(ModeLightsHud.class)) return;

        Hud hud = Hud.get();

        VolytraFly module = Modules.get().get(VolytraFly.class);
        double speedometerScale = module != null ? module.speedometerScale.get() : HudLayout.defaultSpeedometerScale();
        int speedometerSize = (int) Math.ceil(SpeedometerHud.BASE_SIZE * speedometerScale);

        int textHeight = (int) Math.ceil(HudText.height(HudRenderer.INSTANCE));
        int speedometerBottomOffset = 8 + textHeight * 3;
        int gap = 6;

        double scale = fitScale(HudRenderer.INSTANCE, buildLights(module, false), speedometerScale);
        double glowMargin = (Glow.RADII[0] + 1.5) * scale;
        int xOffset = (int) Math.round(-(4 + SpeedometerHud.DIAL_INSET * speedometerScale - glowMargin));

        hud.add(INFO, xOffset, -(speedometerBottomOffset + speedometerSize + gap), XAnchor.Right, YAnchor.Bottom);
    }

    // scale the panel is drawn at, makes it as wide as the speedometer's outer circle
    static double panelScale(HudRenderer renderer, VolytraFly module) {
        double speedometerScale = module != null ? module.speedometerScale.get() : HudLayout.defaultSpeedometerScale();
        return fitScale(renderer, buildLights(module, false), speedometerScale);
    }

    static double panelHeight(HudRenderer renderer, VolytraFly module) {
        double scale = panelScale(renderer, module);
        double rowHeight = Math.max(LIGHT_DIAMETER * scale, HudText.height(renderer, true, LABEL_SCALE * scale));
        int rows = Math.min(MAX_ROWS, buildLights(module, false).length);
        double gridHeight = rows * rowHeight + (rows - 1) * ROW_GAP * scale;
        double outerMargin = BORDER_THICKNESS * scale / 2 + Glow.RADII[0] * scale + 1.5 * scale;
        return outerMargin * 2 + CONTENT_PADDING * scale * 2 + gridHeight;
    }

    private static double borderWidthAt(HudRenderer renderer, Light[] lights, double scale) {
        double maxLabelWidth = 0;
        for (Light light : lights) {
            maxLabelWidth = Math.max(maxLabelWidth, HudText.width(renderer, light.label(), true, LABEL_SCALE * scale));
        }
        double cellWidth = (LIGHT_DIAMETER + LABEL_GAP) * scale + maxLabelWidth;
        int rows = Math.min(MAX_ROWS, lights.length);
        int columns = (int) Math.ceil(lights.length / (double) rows);
        double gridWidth = columns * cellWidth + (columns - 1) * COLUMN_GAP * scale;
        return CONTENT_PADDING * 2 * scale + gridWidth + BORDER_THICKNESS * scale;
    }

    // scale where the content roughly fills the speedometer's outer circle
    private static double fitScale(HudRenderer renderer, Light[] lights, double speedometerScale) {
        double target = 2 * SpeedometerHud.DIAL_RADIUS * speedometerScale;
        double scale = 1.0;
        for (int i = 0; i < 8; i++) {
            double w = borderWidthAt(renderer, lights, scale);
            if (w <= 0) return 1.0;
            double next = scale * target / w;
            if (Math.abs(next - scale) < 1e-4) {
                scale = next;
                break;
            }
            scale = next;
        }
        return scale;
    }

    @Override
    public void render(HudRenderer renderer) {
        VolytraFly module = Modules.get().get(VolytraFly.class);
        boolean editor = HudEditorScreen.isOpen();

        boolean live = module != null && module.modeLights.get()
            && (module.isActive() || HudLayout.inFlashbackReplay());

        // hidden, fully off
        double currentSpeedometerScale = module != null ? module.speedometerScale.get() : HudLayout.defaultSpeedometerScale();
        if (!live && !editor && !crt.visible() && layoutValid
            && currentSpeedometerScale == layoutSpeedometerScale && HudText.customFontActive() == layoutCustomFont) {
            setSize(layoutWidth, layoutHeight);
            double oy = y;
            if (HudLayout.enabled(module)) {
                double[] p = HudLayout.boxPosition(layoutHeight, layoutInset, false);
                if (p != null) oy = p[1];
            }
            HudLayout.reportPanelTop(oy + layoutInset);
            crt.update(renderer.delta, false, module == null || module.crtOverlay.get());
            return;
        }

        Color base = HudLayout.baseColor(module);
        int baseR = base.r, baseG = base.g, baseB = base.b;

        Light[] lights = buildLights(module, editor && !live);

        double speedometerScale = module != null ? module.speedometerScale.get() : HudLayout.defaultSpeedometerScale();
        double scale = fitScale(renderer, lights, speedometerScale);

        // grid metrics
        double lightDiameter = LIGHT_DIAMETER * scale;
        double lightRadius = lightDiameter / 2;
        double rowGap = ROW_GAP * scale;
        double columnGap = COLUMN_GAP * scale;
        double labelGap = LABEL_GAP * scale;
        double labelScale = LABEL_SCALE * scale;

        double textHeight = HudText.height(renderer, true, labelScale);
        double rowHeight = Math.max(lightDiameter, textHeight);

        double maxLabelWidth = 0;
        for (Light light : lights) {
            maxLabelWidth = Math.max(maxLabelWidth, HudText.width(renderer, light.label(), true, labelScale));
        }
        double cellWidth = lightDiameter + labelGap + maxLabelWidth;

        int rows = Math.min(MAX_ROWS, lights.length);
        int columns = (int) Math.ceil(lights.length / (double) rows);

        // border always as wide as the speedometer's outer circle
        double speedometerOuterWidth = 2 * SpeedometerHud.DIAL_RADIUS * speedometerScale;
        double pathWidth = speedometerOuterWidth - BORDER_THICKNESS * scale;
        double innerWidth = pathWidth - CONTENT_PADDING * scale * 2;
        double gridStartOffset = 0;
        if (columns > 1) {
            columnGap = Math.max(0, (innerWidth - columns * cellWidth) / (columns - 1));
        } else {
            gridStartOffset = Math.max(0, (innerWidth - cellWidth) / 2);
        }
        double gridHeight = rows * rowHeight + (rows - 1) * rowGap;

        // border margin so the glow isn't clipped at the HUD edge, like the speedometer dial ring
        double contentPadding = CONTENT_PADDING * scale;
        double cornerRadius = CORNER_RADIUS * scale;
        double borderHalfThickness = BORDER_THICKNESS * scale / 2;
        double outerMargin = borderHalfThickness + Glow.RADII[0] * scale + 1.5 * scale;

        double width = outerMargin * 2 + pathWidth;
        double height = outerMargin * 2 + contentPadding * 2 + gridHeight;

        // always set size so the HUD editor can drag it
        setSize(width, height);

        layoutValid = true;
        layoutSpeedometerScale = speedometerScale;
        layoutCustomFont = HudText.customFontActive();
        layoutWidth = width;
        layoutHeight = height;
        layoutInset = outerMargin - borderHalfThickness;

        double ox = x, oy = y;
        if (HudLayout.enabled(module)) {
            double[] p = HudLayout.boxPosition(height, outerMargin - borderHalfThickness, false);
            if (p != null) {
                ox = p[0];
                oy = p[1];
            }
        }
        HudLayout.reportPanelTop(oy + outerMargin - borderHalfThickness);

        crt.update(renderer.delta, live || editor, module == null || module.crtOverlay.get());
        if (!crt.visible()) return;
        crt.begin(renderer, ox, oy, width, height);

        double x0 = ox + outerMargin;
        double y0 = oy + outerMargin;
        double x1 = x0 + pathWidth;
        double y1 = y0 + contentPadding * 2 + gridHeight;

        drawBorder(x0, y0, x1, y1, cornerRadius, borderHalfThickness, scale, baseR, baseG, baseB);

        double contentX = x0 + contentPadding + gridStartOffset;
        double contentY = y0 + contentPadding;

        for (int i = 0; i < lights.length; i++) {
            Light light = lights[i];
            int col = i / rows;
            int row = i % rows;

            double cellX = contentX + col * (cellWidth + columnGap);
            double cellY = contentY + row * (rowHeight + rowGap);
            double lightCx = cellX + lightRadius;
            double lightCy = cellY + rowHeight / 2;

            drawLight(lightCx, lightCy, lightRadius, light.on(), baseR, baseG, baseB);

            double textX = lightCx + lightRadius + labelGap;
            double textY = lightCy - textHeight / 2;
            if (light.on()) {
                setColor(mix(baseR, 255, 0.25), mix(baseG, 255, 0.25), mix(baseB, 255, 0.25), 255);
            } else {
                setColor(mix(baseR, 0, 0.55), mix(baseG, 0, 0.55), mix(baseB, 0, 0.55), 180);
            }
            crtText(renderer, light.label(), textX, textY, scratch, labelScale);
        }

        crt.end(baseR, baseG, baseB);
    }

    // one light: label + whether its mode is on
    private record Light(String label, boolean on) {}

    // lights to draw, one per toggleable mode
    private static Light[] buildLights(VolytraFly module, boolean preview) {
        if (module == null || preview) {
            return new Light[]{
                new Light("Mapping", true),
                new Light("Building", false),
                new Light("Bypass", true),
                new Light("Endless Elytra", false),
                new Light("Avoidance", false),
                new Light("Anti Slam", true),
                new Light("Autopilot", false),
                new Light("Autohighway", true),
                new Light("Autonav", false),
                new Light("Overdrive", true)
            };
        }

        return new Light[]{
            new Light("Mapping", module.mappingMode.get()),
            new Light("Building", module.buildingMode.get()),
            new Light("Bypass", module.bypassMode.get()),
            new Light("Endless Elytra", module.endlessElytra.get()),
            new Light("Avoidance", module.playerAvoidance.get()),
            new Light("Anti Slam", module.antiSlam.get()),
            new Light("Autopilot", module.autoPilot.get()),
            new Light("Autohighway", module.autohighway.get()),
            new Light("Autonav", module.autonav.get()),
            new Light("Overdrive", module.overdrive.get())
        };
    }

    private void drawLight(double cx, double cy, double radius, boolean on, int r, int g, int b) {
        if (on) {
            double[] extra = {radius * 1.6, radius, radius * 0.45};
            int[] glowAlpha = {16, 32, 58};
            for (int i = 0; i < extra.length; i++) {
                sector(cx, cy, 0, radius + extra[i], 0, Math.PI * 2, r, g, b, glowAlpha[i]);
            }
            // bright core
            sector(cx, cy, 0, radius, 0, Math.PI * 2, r, g, b, 255);
            sector(cx, cy, 0, radius * 0.45, 0, Math.PI * 2, mix(r, 255, 0.65), mix(g, 255, 0.65), mix(b, 255, 0.65), 225);
            // thin dark rim against the glow
            sector(cx, cy, radius * 0.9, radius, 0, Math.PI * 2, 0, 0, 0, 70);
        } else {
            // unlit: darker version of the colour, no glow
            sector(cx, cy, 0, radius, 0, Math.PI * 2, mix(r, 0, 0.6), mix(g, 0, 0.6), mix(b, 0, 0.6), 220);
        }
    }

    // rounded neon border around the panel, same layering
    private void drawBorder(double x0, double y0, double x1, double y1,
                            double cornerRadius, double halfThickness, double scale, int r, int g, int b) {
        for (int i = 0; i < Glow.RADII.length; i++) {
            double glowHalf = halfThickness + Glow.RADII[i] * scale;
            roundedRectBand(x0, y0, x1, y1, cornerRadius, glowHalf, r, g, b, Glow.ALPHA[i]);
        }
        roundedRectBand(x0, y0, x1, y1, cornerRadius, halfThickness, r, g, b, 235);
        roundedRectBand(x0, y0, x1, y1, cornerRadius, 0.4 * scale,
            mix(r, 255, 0.6), mix(g, 255, 0.6), mix(b, 255, 0.6), 200);
    }

    private void roundedRectBand(double x0, double y0, double x1, double y1,
                                 double cornerRadius, double halfThickness, int r, int g, int b, int a) {
        double innerR = Math.max(0, cornerRadius - halfThickness);
        double outerR = cornerRadius + halfThickness;

        quad(x0 + cornerRadius, y0 - halfThickness, x1 - cornerRadius, y0 - halfThickness,
            x1 - cornerRadius, y0 + halfThickness, x0 + cornerRadius, y0 + halfThickness, r, g, b, a);
        quad(x0 + cornerRadius, y1 - halfThickness, x1 - cornerRadius, y1 - halfThickness,
            x1 - cornerRadius, y1 + halfThickness, x0 + cornerRadius, y1 + halfThickness, r, g, b, a); // bottom
        quad(x0 - halfThickness, y0 + cornerRadius, x0 + halfThickness, y0 + cornerRadius,
            x0 + halfThickness, y1 - cornerRadius, x0 - halfThickness, y1 - cornerRadius, r, g, b, a);
        quad(x1 - halfThickness, y0 + cornerRadius, x1 + halfThickness, y0 + cornerRadius,
            x1 + halfThickness, y1 - cornerRadius, x1 - halfThickness, y1 - cornerRadius, r, g, b, a);

        sector(x0 + cornerRadius, y0 + cornerRadius, innerR, outerR, Math.PI, 1.5 * Math.PI, r, g, b, a);       // top-left
        sector(x1 - cornerRadius, y0 + cornerRadius, innerR, outerR, 1.5 * Math.PI, 2 * Math.PI, r, g, b, a);
        sector(x1 - cornerRadius, y1 - cornerRadius, innerR, outerR, 0, 0.5 * Math.PI, r, g, b, a);
        sector(x0 + cornerRadius, y1 - cornerRadius, innerR, outerR, 0.5 * Math.PI, Math.PI, r, g, b, a);
    }

    // ring sector r0..r1, angle a0..a1 (radians, clockwise on screen)
    private void sector(double cx, double cy, double r0, double r1, double a0, double a1,
                        int r, int g, int b, int a) {
        setColor(r, g, b, a);

        int steps = Math.max(1, (int) Math.ceil(Math.abs(a1 - a0) / SEGMENT_STEP));
        double px = Math.cos(a0), py = Math.sin(a0);

        for (int i = 1; i <= steps; i++) {
            double angle = a0 + (a1 - a0) * i / steps;
            double nx = Math.cos(angle), ny = Math.sin(angle);

            tri(cx + px * r0, cy + py * r0, cx + px * r1, cy + py * r1, cx + nx * r1, cy + ny * r1);
            tri(cx + px * r0, cy + py * r0, cx + nx * r1, cy + ny * r1, cx + nx * r0, cy + ny * r0);

            px = nx;
            py = ny;
        }
    }

    // quad (2 triangles) in one flat colour
    private void quad(double x1, double y1, double x2, double y2, double x3, double y3,
                                            double x4, double y4, int r, int g, int b, int a) {
        setColor(r, g, b, a);
        tri(x1, y1, x2, y2, x3, y3);
        tri(x1, y1, x3, y3, x4, y4);
    }

    private void tri(double x1, double y1, double x2, double y2, double x3, double y3) {
        // CRT: squash, fade, scanlines on this shape only
        crt.triangle(x1, y1, x2, y2, x3, y3, scratch);
    }

    private void crtText(HudRenderer renderer, String text, double tx, double ty, Color color, double scale) {
        double a = crt.alpha();
        double squash = crt.scaleY();
        if (a <= 0.02 || squash < 0.25) return;

        double w = HudText.width(renderer, text, true, scale);
        double h = HudText.height(renderer, true, scale);
        double centerX = crt.mapX(tx + w / 2, ty + h / 2);
        double centerY = crt.mapY(ty + h / 2);

        // text keeps its size, just fades
        double w2 = HudText.width(renderer, text, true, scale);
        double h2 = HudText.height(renderer, true, scale);

        int oldAlpha = color.a;
        color.a = (int) Math.round(oldAlpha * a);
        HudText.draw(renderer, text, centerX - w2 / 2, centerY - h2 / 2, color, true, scale);
        color.a = oldAlpha;
    }

    private void setColor(int r, int g, int b, int a) {
        scratch.set(r, g, b, a);
    }
}
