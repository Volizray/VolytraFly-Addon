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
import net.minecraft.world.entity.Entity;

import java.lang.ref.WeakReference;
import java.util.Locale;

import static meteordevelopment.meteorclient.MeteorClient.mc;
import static com.volytrafly.hud.HudLayout.mix;

/** Speedometer with a transparent background */
public class SpeedometerHud extends HudElement {
    public static final HudElementInfo<SpeedometerHud> INFO = new HudElementInfo<>(
        VolytraFlyAddon.HUD_GROUP,
        "volytrafly-speedometer",
        "Speedometer for VolytraFly. Shows your horizontal speed in blocks per second, up to maximum-horizontal-speed.",
        SpeedometerHud::new
    );

    // element size in px at speedometer-scale 1
    static final double BASE_SIZE = 190;

    // dial ring outer edge is DIAL_INSET px (scale 1) inside the element
    static final double DIAL_INSET = 10;
    static final double DIAL_RADIUS = BASE_SIZE / 2 - DIAL_INSET;

    private static final double TICKS_PER_SECOND = 20;

    private static final double START_ANGLE = Math.toRadians(135);
    private static final double SWEEP = Math.toRadians(270);
    private static final double SEGMENT_STEP = Math.toRadians(4);

    // reading shown in the HUD editor when not live
    private static final double PREVIEW_FRACTION = 0.62;

    private int maxR = 0, maxG = 255, maxB = 70;

    private final Color scratch = new Color(255, 255, 255, 255);

    private final CrtEffect crt = new CrtEffect();

    private double shownSpeed;

    // real horizontal speed, blocks per tick
    private double measuredSpeed;
    // weak: HUD ticking stops outside a world
    private WeakReference<Entity> lastEntity;
    private double lastX, lastZ;

    // rubberband handling, see tick()
    private static final int IGNORE_TICKS_AFTER_CORRECTION = 3;
    private static final double MIN_PLAUSIBLE_BLOCKS_PER_TICK = 8;
    private int lastCorrections;
    private int ignoreTicks;

    public SpeedometerHud() {
        super(INFO);
    }

    // adds a speedometer to the HUD (bottom right, above Meteor's coords text)
    public static void ensureAdded() {
        if (HudLayout.alreadyAdded(SpeedometerHud.class)) return;

        Hud hud = Hud.get();

        int textHeight = (int) Math.ceil(HudText.height(HudRenderer.INSTANCE));
        hud.add(INFO, -4, -(8 + textHeight * 3), XAnchor.Right, YAnchor.Bottom);
    }

    // measures whatever the camera is following
    @Override
    public void tick(HudRenderer renderer) {
        // nothing to measure while it isn't showing (off, module off, HUD editor closed)
        // reading restarts from zero next time
        VolytraFly gate = Modules.get().get(VolytraFly.class);
        boolean wanted = gate != null && gate.speedometer.get() && (gate.isActive() || HudLayout.inFlashbackReplay());
        if (!wanted && !HudEditorScreen.isOpen() && !crt.visible()) {
            lastEntity = null;
            measuredSpeed = 0;
            return;
        }

        Entity entity = mc.getCameraEntity();
        if (entity == null) entity = mc.player;

        if (entity == null) {
            lastEntity = null;
            measuredSpeed = 0;
            return;
        }

        double px = entity.getX();
        double pz = entity.getZ();

        VolytraFly module = Modules.get().get(VolytraFly.class);

        // rubberband = one big jump, would read as a huge speed for a tick
        if (module != null) {
            int corrections = module.getPositionCorrections();
            if (corrections != lastCorrections) {
                lastCorrections = corrections;
                ignoreTicks = IGNORE_TICKS_AFTER_CORRECTION;
            }
        }

        if (lastEntity == null || entity != lastEntity.get()) {
            // different entity or first tick, nothing to compare to
            measuredSpeed = 0;
        } else {
            double moved = Math.hypot(px - lastX, pz - lastZ);

            // how far the module moved the player last game tick
            double intended = module != null ? module.getIntendedDistanceLastTick() : 0;
            boolean flying = intended > 1.0E-4;

            // timer budget keeps the per-tick total at or under the module top speed
            double maxPlausible = Math.max(MIN_PLAUSIBLE_BLOCKS_PER_TICK,
                (module != null ? module.horizontalSpeed.get() : 15) * 1.5);

            // while flying, a tick much further than asked for is a teleport
            boolean teleported = moved > maxPlausible || (flying && moved > intended * 2 + 0.5);

            if (ignoreTicks > 0) {
                ignoreTicks--;
                if (flying) measuredSpeed = intended;
            } else if (teleported) {
                if (flying) measuredSpeed = intended;
            } else {
                measuredSpeed = moved;
            }
        }

        if (lastEntity == null || lastEntity.get() != entity) lastEntity = new WeakReference<>(entity);
        lastX = px;
        lastZ = pz;
    }

    @Override
    public void render(HudRenderer renderer) {
        VolytraFly module = Modules.get().get(VolytraFly.class);
        double scale = module != null ? module.speedometerScale.get() : HudLayout.defaultSpeedometerScale();
        double size = BASE_SIZE * scale;

        if (module != null) {
            Color green = module.greenColor.get();
            maxR = green.r;
            maxG = green.g;
            maxB = green.b;
        }

        setSize(size, size);
        HudLayout.reportSpeedometer(x, y, scale);

        boolean live = module != null && module.speedometer.get() && (module.isActive() || HudLayout.inFlashbackReplay());
        boolean editor = HudEditorScreen.isOpen();
        crt.update(renderer.delta, live || editor, module == null || module.crtOverlay.get());
        if (!crt.visible()) return;
        crt.begin(renderer, x, y, size, size);

        // turn-off animation: module is already off
        boolean dataLive = live || !editor;

        // dial is in blocks per second (module speeds are per tick)
        double max = (module != null ? module.horizontalSpeed.get() : 15) * TICKS_PER_SECOND;
        if (max < 0.001) max = 0.001;

        double target = dataLive ? measuredSpeed * TICKS_PER_SECOND : max * PREVIEW_FRACTION;
        double dt = Math.min(0.25, Math.max(0, renderer.delta));
        shownSpeed += (target - shownSpeed) * (1 - Math.exp(-dt * 14));

        double fraction = Math.max(0, Math.min(1, shownSpeed / max));

        Color base = HudLayout.baseColor(module);
        int baseR = base.r, baseG = base.g, baseB = base.b;

        double cx = x + size / 2;
        double cy = y + size / 2;
        double outer = DIAL_RADIUS * scale;
        double ringThickness = 5 * scale;
        double ringMid = outer - ringThickness / 2;

        // dim track, last quarter green
        band(cx, cy, outer - ringThickness, outer, 1, baseR, baseG, baseB, 42);

        // ticks: 10 intervals, longer tick + label every second one
        double tickOuter = outer - ringThickness - 3 * scale;
        double labelRadius = tickOuter - 8 * scale - 9 * scale;
        double labelInnerEdge = labelRadius;
        for (int i = 0; i <= 10; i++) {
            double f = i / 10.0;
            double angle = START_ANGLE + SWEEP * f;
            boolean major = i % 2 == 0;
            double len = (major ? 8 : 5) * scale;
            double half = Math.toRadians(major ? 0.9 : 0.55);
            int[] c = zoneColor(f, baseR, baseG, baseB);
            boolean lit = f <= fraction + 1e-6;
            sector(cx, cy, tickOuter - len, tickOuter, angle - half, angle + half, c[0], c[1], c[2], lit ? 230 : 110);

            if (major) {
                String label = formatSpeed(max * f, max);
                double labelScale = 0.42 * scale;
                double w = HudText.width(renderer, label, false, labelScale);
                double h = HudText.height(renderer, false, labelScale);
                setColor(c[0], c[1], c[2], lit ? 235 : 150);
                crtText(renderer, label, cx + Math.cos(angle) * labelRadius - w / 2, cy + Math.sin(angle) * labelRadius - h / 2, scratch, false, labelScale);

                // how far the label box reaches towards the centre
                double reach = (w * Math.abs(Math.cos(angle)) + h * Math.abs(Math.sin(angle))) / 2;
                labelInnerEdge = Math.min(labelInnerEdge, labelRadius - reach);
            }
        }

        // filled neon arc + glow
        if (fraction > 0.002) {
            double[] extra = {9 * scale, 6 * scale, 3.5 * scale};
            int[] glowAlpha = {14, 28, 52};
            for (int i = 0; i < extra.length; i++) {
                band(cx, cy, ringMid - ringThickness / 2 - extra[i], ringMid + ringThickness / 2 + extra[i], fraction, baseR, baseG, baseB, glowAlpha[i]);
            }
            band(cx, cy, ringMid - ringThickness / 2, ringMid + ringThickness / 2, fraction, baseR, baseG, baseB, 255);
            // bright core for the neon tube look
            band(cx, cy, ringMid - 0.9 * scale, ringMid + 0.9 * scale, fraction, baseR, baseG, baseB, 210, 0.6);
        }

        // neon circle round the centre, inside the numbers
        double dialThickness = 2 * scale;
        double[] dialGlow = {5 * scale, 3.5 * scale, 2 * scale};
        double dialRadius = labelInnerEdge - dialThickness / 2 - dialGlow[0] - 1.5 * scale;
        // fallback if text measurements come back odd
        if (!(dialRadius > 10 * scale)) dialRadius = outer * 0.55;
        int[] dialGlowAlpha = {14, 28, 52};
        for (int i = 0; i < dialGlow.length; i++) {
            sector(cx, cy, dialRadius - dialThickness / 2 - dialGlow[i], dialRadius + dialThickness / 2 + dialGlow[i],
                0, Math.PI * 2, baseR, baseG, baseB, dialGlowAlpha[i]);
        }
        sector(cx, cy, dialRadius - dialThickness / 2, dialRadius + dialThickness / 2, 0, Math.PI * 2, baseR, baseG, baseB, 235);
        sector(cx, cy, dialRadius - 0.4 * scale, dialRadius + 0.4 * scale, 0, Math.PI * 2,
            mix(baseR, 255, 0.6), mix(baseG, 255, 0.6), mix(baseB, 255, 0.6), 200);

        double needleAngle = START_ANGLE + SWEEP * fraction;
        int[] needle = zoneColor(fraction, baseR, baseG, baseB);
        double needleLength = outer - ringThickness - 6 * scale;
        needle(cx, cy, needleAngle, needleLength, 10 * scale, 4.2 * scale, needle, 38, 0);
        needle(cx, cy, needleAngle, needleLength, 10 * scale, 2.4 * scale, needle, 90, 0);
        needle(cx, cy, needleAngle, needleLength, 10 * scale, 1.4 * scale, needle, 255, 0.35);

        // hub
        sector(cx, cy, 0, 6.5 * scale, 0, Math.PI * 2, 0, 0, 0, 120);
        sector(cx, cy, 4.6 * scale, 6.5 * scale, 0, Math.PI * 2, needle[0], needle[1], needle[2], 255);

        // digital readout, "Blocks Per Second" under it
        String reading = formatSpeed(shownSpeed, max);
        double readingScale = 0.95 * scale;
        double rw = HudText.width(renderer, reading, true, readingScale);
        double rh = HudText.height(renderer, true, readingScale);
        double readingY = cy + dialRadius + dialThickness / 2 + dialGlow[0] + 4 * scale;
        setColor(mix(needle[0], 255, 0.55), mix(needle[1], 255, 0.55), mix(needle[2], 255, 0.55), 255);
        crtText(renderer, reading, cx - rw / 2, readingY, scratch, true, readingScale);

        String unit = "Blocks Per Second";
        double unitScale = 0.4 * scale;
        double uw = HudText.width(renderer, unit, false, unitScale);
        setColor(needle[0], needle[1], needle[2], 200);
        crtText(renderer, unit, cx - uw / 2, readingY + rh + 1 * scale, scratch, false, unitScale);
        HudLayout.reportSpeedometerUnitY(readingY + rh + 1 * scale);

        crt.end(baseR, baseG, baseB);
    }

    // drawing helpers

    // part of the dial ring from the sweep start to fraction f1, in small segments
    private void band(double cx, double cy, double r0, double r1, double f1,
                      int baseR, int baseG, int baseB, int alpha) {
        band(cx, cy, r0, r1, f1, baseR, baseG, baseB, alpha, 0);
    }

    private void band(double cx, double cy, double r0, double r1, double f1,
                      int baseR, int baseG, int baseB, int alpha, double whiten) {
        double fStep = SEGMENT_STEP / SWEEP;
        int steps = Math.max(1, (int) Math.ceil(f1 / fStep));
        for (int i = 0; i < steps; i++) {
            double a = f1 * i / steps;
            double b = f1 * (i + 1) / steps;
            int[] c = zoneColor((a + b) / 2, baseR, baseG, baseB);
            sector(cx, cy, r0, r1, START_ANGLE + SWEEP * a, START_ANGLE + SWEEP * b,
                mix(c[0], 255, whiten), mix(c[1], 255, whiten), mix(c[2], 255, whiten), alpha);
        }
    }

    private int[] zoneColor(double fraction, int baseR, int baseG, int baseB) {
        double t = Math.max(0, Math.min(1, (fraction - 0.75) / 0.25));
        return new int[]{mix(baseR, maxR, t), mix(baseG, maxG, t), mix(baseB, maxB, t)};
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

    // needle along angle, short tail behind the centre out to length
    private void needle(double cx, double cy, double angle, double length, double tail,
                        double width, int[] color, int alpha, double whiten) {
        double dx = Math.cos(angle), dy = Math.sin(angle);
        double perpX = -dy;
        double half = width / 2;

        setColor(mix(color[0], 255, whiten), mix(color[1], 255, whiten), mix(color[2], 255, whiten), alpha);

        double tipX = cx + dx * length, tipY = cy + dy * length;
        double tailX = cx - dx * tail, tailY = cy - dy * tail;

        tri(tipX, tipY, cx + perpX * half, cy + dx * half, cx - perpX * half, cy - dx * half);
        tri(tailX, tailY, cx + perpX * half, cy + dx * half, cx - perpX * half, cy - dx * half);
    }

    // triangle in the scratch colour, same winding as Meteor's quads
    private void tri(double x1, double y1, double x2, double y2, double x3, double y3) {
        crt.triangle(x1, y1, x2, y2, x3, y3, scratch);
    }

    private void crtText(HudRenderer renderer, String text, double tx, double ty, Color color, boolean shadow, double scale) {
        double a = crt.alpha();
        double squash = crt.scaleY();
        if (a <= 0.02 || squash < 0.25) return;

        double w = HudText.width(renderer, text, shadow, scale);
        double h = HudText.height(renderer, shadow, scale);
        double centerX = crt.mapX(tx + w / 2, ty + h / 2);
        double centerY = crt.mapY(ty + h / 2);

        // text keeps its size, just fades
        double w2 = HudText.width(renderer, text, shadow, scale);
        double h2 = HudText.height(renderer, shadow, scale);

        int oldAlpha = color.a;
        color.a = (int) Math.round(oldAlpha * a);
        HudText.draw(renderer, text, centerX - w2 / 2, centerY - h2 / 2, color, shadow, scale);
        color.a = oldAlpha;
    }

    private void setColor(int r, int g, int b, int a) {
        scratch.set(r, g, b, a);
    }

    // whole numbers on a big dial, one decimal on a small one
    private static String formatSpeed(double value, double max) {
        if (max >= 10) return String.valueOf(Math.round(value));
        return String.format(Locale.ROOT, "%.1f", value);
    }
}
