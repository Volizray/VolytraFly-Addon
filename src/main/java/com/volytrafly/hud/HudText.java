package com.volytrafly.hud;

import com.volytrafly.modules.movement.volytrafly.VolytraFly;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import meteordevelopment.meteorclient.renderer.text.VanillaTextRenderer;
import meteordevelopment.meteorclient.systems.hud.Hud;
import meteordevelopment.meteorclient.systems.hud.HudRenderer;
import meteordevelopment.meteorclient.systems.modules.Modules;
import meteordevelopment.meteorclient.utils.render.color.Color;

import static meteordevelopment.meteorclient.MeteorClient.mc;

/** Text drawing and measuring for the Volytra HUDs, safe with Meteor's custom font */
final class HudText {
    // HudRenderer.SCALE_TO_HEIGHT is 1/18, font height = scale * 18
    private static final double HEIGHT_PER_SCALE = 18.0;

    // chars below this use a flat array instead of a map
    private static final int FLAT = 256;

    private static final int MAX_SIZES = 64;

    private static final class Metrics {
        final double scale;
        final double[] advance = new double[FLAT];
        final boolean[] known = new boolean[FLAT];
        final Int2ObjectOpenHashMap<Double> wide = new Int2ObjectOpenHashMap<>();
        double shadowExtra = Double.NaN;
        double height = Double.NaN;
        double heightShadow = Double.NaN;

        Metrics(double scale) {
            this.scale = scale;
        }
    }

    private static final Int2ObjectOpenHashMap<Metrics> SIZES = new Int2ObjectOpenHashMap<>();
    private static boolean lastCustomFont;

    private HudText() {}

    static double snap(double scale) {
        return heightOf(scale) / HEIGHT_PER_SCALE;
    }

    private static int heightOf(double scale) {
        return Math.max(1, (int) Math.round(scale * HEIGHT_PER_SCALE));
    }

    static boolean customFontActive() {
        return customFont();
    }

    // "Recommended font" visual: on (default) locks Volytra HUDs to the normal MC font
    private static boolean recommendedFont() {
        VolytraFly module = Modules.get().get(VolytraFly.class);
        return module == null || module.recommendedFont.get();
    }

    private static boolean customFont() {
        if (recommendedFont()) return false;
        Hud hud = Hud.get();
        return hud != null && hud.hasCustomFont();
    }

    private static Metrics metrics(double scale) {
        boolean custom = customFont();
        if (custom != lastCustomFont) {
            // font switched, old measurements are stale
            SIZES.clear();
            lastCustomFont = custom;
        }
        int height = heightOf(scale);
        Metrics m = SIZES.get(height);
        if (m == null) {
            if (SIZES.size() >= MAX_SIZES) SIZES.clear();
            m = new Metrics(height / HEIGHT_PER_SCALE);
            SIZES.put(height, m);
        }
        return m;
    }

    static double width(HudRenderer renderer, String text, boolean shadow, double scale) {
        if (text.isEmpty()) return 0;

        // vanilla font never builds anything, ask it directly
        if (!customFont()) return vanillaWidth(renderer, text, shadow, scale);

        Metrics m = metrics(scale);
        double total = 0;
        for (int i = 0; i < text.length(); i++) {
            total += advance(renderer, m, text.charAt(i));
        }
        if (shadow) {
            if (Double.isNaN(m.shadowExtra)) {
                m.shadowExtra = renderer.textWidth("0", true, m.scale) - renderer.textWidth("0", false, m.scale);
            }
            total += m.shadowExtra;
        }
        return total;
    }

    private static double advance(HudRenderer renderer, Metrics m, char c) {
        if (c < FLAT) {
            if (!m.known[c]) {
                m.advance[c] = renderer.textWidth(String.valueOf(c), false, m.scale);
                m.known[c] = true;
            }
            return m.advance[c];
        }
        Double cached = m.wide.get(c);
        if (cached == null) {
            cached = renderer.textWidth(String.valueOf(c), false, m.scale);
            m.wide.put(c, cached);
        }
        return cached;
    }

    static double height(HudRenderer renderer, boolean shadow, double scale) {
        if (!customFont()) return vanillaHeight(renderer, shadow, scale);

        Metrics m = metrics(scale);
        if (shadow) {
            if (Double.isNaN(m.heightShadow)) m.heightShadow = renderer.textHeight(true, m.scale);
            return m.heightShadow;
        }
        if (Double.isNaN(m.height)) m.height = renderer.textHeight(false, m.scale);
        return m.height;
    }

    // line height at Meteor's default HUD text scale
    static double height(HudRenderer renderer) {
        Hud hud = Hud.get();
        return height(renderer, true, hud != null ? hud.getTextScale() : 1);
    }

    // draws at this scale, snapped to match width/height
    static void draw(HudRenderer renderer, String text, double x, double y, Color color, boolean shadow, double scale) {
        double snapped = snap(scale);
        if (!recommendedFont()) {
            renderer.text(text, x, y, color, shadow, snapped);
            return;
        }

        // recommended font: use Meteor's vanilla text renderer ourselves
        VanillaTextRenderer vanilla = VanillaTextRenderer.INSTANCE;
        boolean startedHere = !vanilla.isBuilding();
        // 26.1.2: begin() takes a scale and applies its own multiplier, which made the text come out
        // too big. layout here assumes exactly font size * scale * 2, so set the scale after begin()
        if (startedHere) vanilla.begin(snapped);
        try {
            forceVanillaScale(vanilla, snapped * 2);
            vanilla.render(text, x, y, color, shadow);
        } finally {
            if (startedHere) vanilla.end();
        }
    }

    private static java.lang.reflect.Field scaleField;
    private static boolean scaleFieldMissing;

    // VanillaTextRenderer's scale field, set reflectively because it isn't accessible the same way on every Meteor build
    private static void forceVanillaScale(VanillaTextRenderer vanilla, double scale) {
        if (scaleFieldMissing) return;
        try {
            if (scaleField == null) {
                for (Class<?> c = vanilla.getClass(); c != null && scaleField == null; c = c.getSuperclass()) {
                    try {
                        java.lang.reflect.Field f = c.getDeclaredField("scale");
                        if (f.getType() == double.class) {
                            f.setAccessible(true);
                            scaleField = f;
                        }
                    } catch (NoSuchFieldException ignored) {
                        // try the superclass
                    }
                }
                if (scaleField == null) {
                    scaleFieldMissing = true;
                    return;
                }
            }
            scaleField.setDouble(vanilla, scale);
        } catch (ReflectiveOperationException | RuntimeException e) {
            scaleFieldMissing = true;
        }
    }

    // vanilla font measured the way Meteor's vanilla HUD text does it
    private static double vanillaWidth(HudRenderer renderer, String text, boolean shadow, double scale) {
        if (!recommendedFont()) return renderer.textWidth(text, shadow, snap(scale));
        return (mc.font.width(text) + (shadow ? 1 : 0)) * snap(scale) * 2;
    }

    private static double vanillaHeight(HudRenderer renderer, boolean shadow, double scale) {
        if (!recommendedFont()) return renderer.textHeight(shadow, snap(scale));
        return (mc.font.lineHeight + (shadow ? 1 : 0)) * snap(scale) * 2;
    }
}
