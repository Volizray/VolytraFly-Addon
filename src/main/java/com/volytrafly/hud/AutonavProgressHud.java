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

/** Autonav progress bar, neon box like VolytraAssistantHud, sits right above it */
public class AutonavProgressHud extends HudElement {
    public static final HudElementInfo<AutonavProgressHud> INFO = new HudElementInfo<>(
        VolytraFlyAddon.HUD_GROUP,
        "volytrafly-autonav-progress",
        "A loading bar showing how far along the way Autonav is, with an estimated time of arrival",
        AutonavProgressHud::new
    );

    private static final String TITLE = "Autonav";
    private static final double SAMPLE_PROGRESS = 0.42;
    private static final double SAMPLE_ETA_SECONDS = 95;
    private static final int[] SAMPLE_DESTINATION = {1200, -3400};

    private static final double TITLE_SCALE = 0.5;
    private static final double TEXT_SCALE = 0.6;
    private static final double TITLE_GAP = 4;
    private static final double ROW_GAP = 4;
    private static final double BAR_HEIGHT = 6;

    private static final double SEGMENT_STEP = Math.toRadians(6);

    private final Color scratch = new Color(255, 255, 255, 255);

    private final CrtEffect crt = new CrtEffect();

    private boolean layoutValid;
    private double layoutSpeedometerScale;
    private boolean layoutCustomFont;
    private double layoutWidth, layoutHeight;

    private double shownProgress = 0;
    private long lastLiveMs;
    private static final long LIVE_GRACE_MS = 1500;

    public AutonavProgressHud() {
        super(INFO);
    }

    // adds a progress bar to the HUD above the Assistant's default spot
    public static void ensureAdded() {
        if (HudLayout.alreadyAdded(AutonavProgressHud.class)) return;

        Hud hud = Hud.get();

        VolytraFly module = Modules.get().get(VolytraFly.class);
        HudRenderer renderer = HudRenderer.INSTANCE;
        double speedometerScale = module != null ? module.speedometerScale.get() : HudLayout.defaultSpeedometerScale();
        int speedometerSize = (int) Math.ceil(SpeedometerHud.BASE_SIZE * speedometerScale);

        int textHeight = (int) Math.ceil(HudText.height(renderer));
        int speedometerBottomOffset = 8 + textHeight * 3;
        int gap = 6;

        // stack: speedometer, switches panel (if on), assistant
        double stackHeight = speedometerSize + gap;
        if (module == null || module.modeLights.get()) {
            stackHeight += Math.ceil(ModeLightsHud.panelHeight(renderer, module)) + gap;
        }
        if (module == null || module.volytraAssistant.get()) {
            stackHeight += Math.ceil(VolytraAssistantHud.boxHeight(renderer, module)) + gap;
        }

        double scale = ModeLightsHud.panelScale(renderer, module);
        double glowMargin = (Glow.RADII[0] + 1.5) * scale;
        int xOffset = (int) Math.round(-(4 + SpeedometerHud.DIAL_INSET * speedometerScale - glowMargin));

        hud.add(INFO, xOffset, -(int) Math.round(speedometerBottomOffset + stackHeight), XAnchor.Right, YAnchor.Bottom);
    }

    @Override
    public void render(HudRenderer renderer) {
        VolytraFly module = Modules.get().get(VolytraFly.class);
        boolean editor = HudEditorScreen.isOpen();

        boolean live = module != null && module.navProgress.get() && module.isAutonavProgressLive()
            && (module.isActive() || HudLayout.inFlashbackReplay());

        double target = live ? module.getAutonavProgress() : (editor ? SAMPLE_PROGRESS : 0);
        double eta = live ? module.getAutonavEtaSeconds() : SAMPLE_ETA_SECONDS;
        long nowMs = System.currentTimeMillis();
        if (live) lastLiveMs = nowMs;
        if (!live && !editor) {
            // new trip starts from an empty bar, but not after a short blip
            if (nowMs - lastLiveMs > LIVE_GRACE_MS) shownProgress = 0;
        } else shownProgress += (target - shownProgress) * Math.min(1.0, Math.max(0, renderer.delta) * 6.0);
        double progress = Math.max(0, Math.min(1, shownProgress));

        // hidden, fully off
        double currentSpeedometerScale = module != null ? module.speedometerScale.get() : HudLayout.defaultSpeedometerScale();
        if (!live && !editor && !crt.visible() && layoutValid
            && currentSpeedometerScale == layoutSpeedometerScale && HudText.customFontActive() == layoutCustomFont) {
            setSize(layoutWidth, layoutHeight);
            crt.update(renderer.delta, false, module == null || module.crtOverlay.get());
            return;
        }

        Color base = HudLayout.baseColor(module);
        int baseR = base.r, baseG = base.g, baseB = base.b;

        // same scale (so width/border/glow) as the switches panel
        double scale = ModeLightsHud.panelScale(renderer, module);
        double contentPadding = ModeLightsHud.CONTENT_PADDING * scale;
        double cornerRadius = ModeLightsHud.CORNER_RADIUS * scale;
        double borderHalfThickness = ModeLightsHud.BORDER_THICKNESS * scale / 2;
        double outerMargin = borderHalfThickness + Glow.RADII[0] * scale + 1.5 * scale;

        double speedometerScale = module != null ? module.speedometerScale.get() : HudLayout.defaultSpeedometerScale();
        double borderOuterWidth = 2 * SpeedometerHud.DIAL_RADIUS * speedometerScale;
        double pathWidth = borderOuterWidth - ModeLightsHud.BORDER_THICKNESS * scale;
        double width = outerMargin * 2 + pathWidth;

        double titleScale = TITLE_SCALE * scale;
        double titleHeight = HudText.height(renderer, true, titleScale);
        double titleGap = TITLE_GAP * scale;
        double textScale = TEXT_SCALE * scale;
        double textHeight = HudText.height(renderer, true, textScale);
        double rowGap = ROW_GAP * scale;
        double barHeight = BAR_HEIGHT * scale;
        double height = outerMargin * 2 + contentPadding * 2 + titleHeight + titleGap + textHeight + rowGap + barHeight;

        // always set size so the HUD editor can drag it
        setSize(width, height);

        layoutValid = true;
        layoutSpeedometerScale = speedometerScale;
        layoutCustomFont = HudText.customFontActive();
        layoutWidth = width;
        layoutHeight = height;

        double ox = x, oy = y;
        if (HudLayout.enabled(module)) {
            double[] p = HudLayout.progressPosition(height, outerMargin - borderHalfThickness);
            if (p != null) {
                ox = p[0];
                oy = p[1];
            }
        }

        crt.update(renderer.delta, live || editor, module == null || module.crtOverlay.get());
        if (!crt.visible()) return;
        crt.begin(renderer, ox, oy, width, height);

        double x0 = ox + outerMargin;
        double y0 = oy + outerMargin;
        double x1 = x0 + pathWidth;
        double y1 = y0 + contentPadding * 2 + titleHeight + titleGap + textHeight + rowGap + barHeight;

        drawBorder(x0, y0, x1, y1, cornerRadius, borderHalfThickness, scale, baseR, baseG, baseB);

        double contentX = x0 + contentPadding;
        double contentRight = x1 - contentPadding;
        double textY = y0 + contentPadding;

        // title, dimmed like an unlit switch
        setColor(mix(baseR, 0, 0.35), mix(baseG, 0, 0.35), mix(baseB, 0, 0.35), 220);
        crtText(renderer, TITLE, contentX, textY, scratch, titleScale);

        // destination at the right of the title row, only while heading somewhere
        int[] dest = live ? module.getAutonavDestination() : (editor ? SAMPLE_DESTINATION : null);
        if (dest != null) {
            double room = contentRight - contentX - HudText.width(renderer, TITLE, true, titleScale) - titleGap * 2;
            String coords = "X " + dest[0] + "  Z " + dest[1];
            if (HudText.width(renderer, coords, true, titleScale) > room) coords = dest[0] + ", " + dest[1];
            if (HudText.width(renderer, coords, true, titleScale) <= room) {
                setColor(mix(baseR, 255, 0.25), mix(baseG, 255, 0.25), mix(baseB, 255, 0.25), 235);
                crtText(renderer, coords, contentRight - HudText.width(renderer, coords, true, titleScale), textY, scratch, titleScale);
            }
        }
        textY += titleHeight + titleGap;

        // percent left, ETA right
        boolean arrived = live && module.getAutonavProgress() >= 1.0;
        String percent = (int) Math.floor(progress * 100 + 1.0E-6) + "%";
        String etaText = arrived ? "Arrived" : eta < 0 ? "ETA --" : "ETA " + formatDuration(eta);
        setColor(mix(baseR, 255, 0.25), mix(baseG, 255, 0.25), mix(baseB, 255, 0.25), 255);
        crtText(renderer, percent, contentX, textY, scratch, textScale);
        crtText(renderer, etaText, contentRight - HudText.width(renderer, etaText, true, textScale), textY, scratch, textScale);
        textY += textHeight + rowGap;

        // dim track + glowing fill
        double barWidth = contentRight - contentX;
        pill(contentX, textY, contentX + barWidth, textY + barHeight, mix(baseR, 0, 0.7), mix(baseG, 0, 0.7), mix(baseB, 0, 0.7), 170);
        double fillWidth = barWidth * progress;
        if (fillWidth >= 0.5) {
            double glow = 1.5 * scale;
            pill(contentX - glow, textY - glow, contentX + fillWidth + glow, textY + barHeight + glow, baseR, baseG, baseB, 40);
            pill(contentX, textY, contentX + fillWidth, textY + barHeight, baseR, baseG, baseB, 235);
            // bright core on top of the fill
            double core = Math.max(0.5, barHeight * 0.25);
            pill(contentX, textY + barHeight * 0.2, contentX + fillWidth, textY + barHeight * 0.2 + core,
                mix(baseR, 255, 0.6), mix(baseG, 255, 0.6), mix(baseB, 255, 0.6), 190);
        }

        crt.end(baseR, baseG, baseB);
    }

    static String formatDuration(double seconds) {
        long total = Math.max(0, Math.round(seconds));
        if (total < 60) return total + "s";
        if (total < 3600) return (total / 60) + "m " + String.format("%02d", total % 60) + "s";
        return (total / 3600) + "h " + String.format("%02d", (total % 3600) / 60) + "m";
    }

    // drawing helpers, same neon border as switches panel / assistant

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
            x1 - cornerRadius, y0 + halfThickness, x0 + cornerRadius, y0 + halfThickness, r, g, b, a); // top
        quad(x0 + cornerRadius, y1 - halfThickness, x1 - cornerRadius, y1 - halfThickness,
            x1 - cornerRadius, y1 + halfThickness, x0 + cornerRadius, y1 + halfThickness, r, g, b, a); // bottom
        quad(x0 - halfThickness, y0 + cornerRadius, x0 + halfThickness, y0 + cornerRadius,
            x0 + halfThickness, y1 - cornerRadius, x0 - halfThickness, y1 - cornerRadius, r, g, b, a); // left
        quad(x1 - halfThickness, y0 + cornerRadius, x1 + halfThickness, y0 + cornerRadius,
            x1 + halfThickness, y1 - cornerRadius, x1 - halfThickness, y1 - cornerRadius, r, g, b, a); // right

        sector(x0 + cornerRadius, y0 + cornerRadius, innerR, outerR, Math.PI, 1.5 * Math.PI, r, g, b, a);       // top-left
        sector(x1 - cornerRadius, y0 + cornerRadius, innerR, outerR, 1.5 * Math.PI, 2 * Math.PI, r, g, b, a);   // top-right
        sector(x1 - cornerRadius, y1 - cornerRadius, innerR, outerR, 0, 0.5 * Math.PI, r, g, b, a);             // bottom-right
        sector(x0 + cornerRadius, y1 - cornerRadius, innerR, outerR, 0.5 * Math.PI, Math.PI, r, g, b, a);       // bottom-left
    }

    private void pill(double x0, double y0, double x1, double y1, int r, int g, int b, int a) {
        double h = y1 - y0;
        double radius = h / 2;
        if (x1 - x0 <= h) {
            quad(x0, y0, x1, y0, x1, y1, x0, y1, r, g, b, a);
            return;
        }
        quad(x0 + radius, y0, x1 - radius, y0, x1 - radius, y1, x0 + radius, y1, r, g, b, a);
        sector(x0 + radius, y0 + radius, 0, radius, 0.5 * Math.PI, 1.5 * Math.PI, r, g, b, a); // left end
        sector(x1 - radius, y0 + radius, 0, radius, 1.5 * Math.PI, 2.5 * Math.PI, r, g, b, a); // right end
    }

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
