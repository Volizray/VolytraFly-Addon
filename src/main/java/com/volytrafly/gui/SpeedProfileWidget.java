package com.volytrafly.gui;

import com.mojang.blaze3d.platform.InputConstants;
import com.volytrafly.hud.Glow;
import meteordevelopment.meteorclient.gui.GuiTheme;
import meteordevelopment.meteorclient.gui.renderer.GuiRenderer;
import meteordevelopment.meteorclient.utils.render.color.Color;
import meteordevelopment.meteorclient.utils.render.color.SettingColor;

import java.util.Locale;

/** speed-up preview + sliders. shows blocks/s, settings are per tick */
public class SpeedProfileWidget extends PanelBox {
    private enum Row { NONE, START, TOP, PLATEAU, STEP }

    private static final double TICKS_PER_SECOND = 20;
    private static final int SIM_TICKS = 2400;   // up to 2 min so slow curves still reach the end
    private static final double NEAR_TOP = 0.995;   // 99.5% of top speed counts as reached
    private static final double STEP_MIN = 0.01, STEP_MAX = 5;
    private static final SettingColor WARNING = new SettingColor(255, 70, 70, 255);
    private static final String[] ELYTRA = {
        "XX.....XX",
        ".XXX.XXX.",
        "..XXXXX..",
        "...XXX...",
        "....X...."
    };
    private static final String[] NAMES = { "Start Speed", "Top speed", "Acceleration stops at", "Curve Strength" };
    private static final Row[] ROWS = { Row.START, Row.TOP, Row.PLATEAU, Row.STEP };

    // vertical layout in gui units. gaps between sections are GAP, the 'Advanced' divider takes one slider row
    private static final double PAD = 8, GAP = 10, ROW = 26;
    // picture left of the sliders, as tall as the whole slider block
    private static final double SIDE = 240, SIDE_GAP = 12;

    private final SpeedProfileSetting s;
    private final double[] curve = new double[SIM_TICKS + 1];

    private Row dragging = Row.NONE;
    private double frozenScale;
    private boolean wasDown;
    private long lastNanos;
    private double scroll;
    // help line stays one line, too long text slides
    private final TickerText infoTicker = new TickerText();

    // typing a number into a value
    private Row editing = Row.NONE;
    private final NumberTyper typer = new NumberTyper();

    // slider geometry, recomputed every frame
    private double trackX, trackW, scaleMax = 1;

    public SpeedProfileWidget(GuiTheme theme, SpeedProfileSetting setting) {
        super(theme);
        this.s = setting;
    }

    private double labelWidth;
    private double sizedWidth;
    // not enough room for the picture beside the sliders: picture on top, sliders under it
    private boolean stacked;

    @Override
    protected void onCalculateSize() {
        double u = theme.scale(1);
        double names = 0;
        for (String n : NAMES) names = Math.max(names, theme.textWidth(n));
        labelWidth = names + u * 16;
        // wide enough for the longest help line beside the title (capped, past that it slides)
        double infoNeed = 0;
        for (String t : INFO_TEXTS) infoNeed = Math.max(infoNeed, theme.textWidth(t, t.length(), false));
        infoNeed = Math.min(u * 38 + theme.textWidth(s.heading, s.heading.length(), true) + theme.textWidth("- ")
            + infoNeed + theme.textWidth("Reset") + u * 16, u * 440);
        width = PanelSizing.claim(Math.max(Math.max(u * PanelSizing.MIN, u * (SIDE + SIDE_GAP) + labelWidth + u * 140 + u * 28), infoNeed), u);
        sizedWidth = PanelSizing.width(u);
        stacked = sizedWidth - u * 20 < u * (SIDE + SIDE_GAP) + labelWidth + u * 140 - 0.5;
        double th = theme.textHeight(), tth = theme.textHeight(true);
        double header = Math.max(PanelSizing.buttonHeight(th, u), tth);
        height = u * PAD + header + u * GAP + u * ROW * (ROWS.length + 1) + u * PAD
            + (stacked ? u * GAP + u * ROW * (ROWS.length + 1) : 0) + u * PanelWidget.BOX_GAP;
    }

    // height of the drawn box, without the gap below it
    private double boxH() {
        return height - theme.scale(1) * PanelWidget.BOX_GAP;
    }

    // stretch over Meteor's empty name column, all boxes same width
    @Override
    protected void renderBox(GuiRenderer r, double mouseX, double mouseY, double delta) {
        double ox = x, ow = width, oy = y;
        double u = theme.scale(1);
        if (parent != null) x = Math.min(x, parent.x);
        // whole pixels only: a half pixel edge makes borders and buttons look squashed at some window sizes
        x = Math.round(x);
        y = Math.round(y);
        // exactly the chosen width, filling the window only when the gap is just its frame
        double[] box = PanelSizing.place(this, x, u);
        x = box[0];
        width = box[1] - box[0];
        // wider box appeared, relayout. compare to last sized width or it fires every frame
        if (Math.abs(PanelSizing.width(u) - sizedWidth) > 0.01) invalidate();
        try {
            renderBody(r, mouseX, mouseY);
        } finally {
            x = ox;
            y = oy;
            width = ow;
        }
    }

    private void renderBody(GuiRenderer r, double mouseX, double mouseY) {
        double u = theme.scale(1);
        double th = theme.textHeight(), tth = theme.textHeight(true);
        double left = x + u * 10, right = x + width - u * 10;   // text stays between these
        SettingColor primary = s.primary.get(), green = s.secondary.get();

        long nowNanos = System.nanoTime();
        double dt = lastNanos == 0 ? 0 : Math.min(0.1, (nowNanos - lastNanos) / 1.0e9);
        lastNanos = nowNanos;

        double start = s.start.get(), top = s.top.get(), plateau = s.plateau.get(), step = s.step.get();
        scaleMax = dragging != Row.NONE && dragging != Row.STEP ? frozenScale
            : Math.max(1, Math.max(Math.max(start, top), plateau) * 1.15);
        buildCurve(start, top, plateau, step);

        // dark panel, glowing edge
        r.quad(x, y, width, boxH(), black(95));
        double line = Math.max(1, Math.round(u));
        for (int i = 0; i < 2; i++) {
            double e = i * line;
            int a = i == 0 ? 120 : 30;
            r.quad(x - e, y - e, width + 2 * e, line, rgb(primary, a));
            r.quad(x - e, y + boxH() + e - line, width + 2 * e, line, rgb(primary, a));
            r.quad(x - e, y - e, line, boxH() + 2 * e, rgb(primary, a));
            r.quad(x + width + e - line, y - e, line, boxH() + 2 * e, rgb(primary, a));
        }

        // title row: name + reset button
        String reset = "Reset";
        double bh = Math.round(PanelSizing.buttonHeight(th, u)), header = Math.max(bh, tth), by = Math.round(y + u * PAD + (header - bh) / 2);
        double resetW = Math.ceil(theme.textWidth(reset) + u * 16);
        double resetX = Math.round(right - resetW);
        boolean overReset = mouseX >= resetX && mouseX <= resetX + resetW && mouseY >= by && mouseY <= by + bh;
        button(r, reset, resetX, by, resetW, bh, overReset, primary, u);
        String title = fit(s.heading, resetX - left - u * 8, true);
        if (!title.isEmpty()) r.text(title, left, y + u * PAD + (header - tth) / 2, whiten(primary, 0.55, 255), true);

        // live preview: elytra flies, speed follows the settings, loops
        double sy = y + u * PAD + header + u * GAP, sh = u * ROW * (ROWS.length + 1), sx = left,
            sw = stacked ? right - left : Math.max(u * SIDE, Math.min((right - left) / 2, right - left - u * SIDE_GAP - labelWidth - u * 168));
        r.quad(sx, sy, sw, sh, black(80));
        outline(r, sx, sy, sw, sh, u, rgb(primary, 70));

        int reach = ticksToTop(start, top, plateau, step);
        double cycle = Math.max(2.0, Math.min(SIM_TICKS / TICKS_PER_SECOND, (reach < 0 ? 4 * TICKS_PER_SECOND : reach) / TICKS_PER_SECOND + 1.2));
        double clock = nowNanos / 1.0e9;
        double tick = Math.min((clock % cycle) * TICKS_PER_SECOND, SIM_TICKS);
        double v = curveAt(tick);
        SettingColor gc = zone(primary, green, top <= 0 ? 0 : v / top);

        // speed lines use one scale for all graphs so speeds compare
        double lines = lineSpeed(v * TICKS_PER_SECOND);
        scroll += dt * lines * u * 520;
        for (int i = 0; i < 14; i++) {
            double lane = (i * 0.618034) % 1.0;
            double ly = sy + u * 6 + lane * (sh - u * 12);
            double rate = 0.6 + (i % 3) * 0.3;
            double xpos = sw - ((i * 0.37 % 1.0) * sw + scroll * rate) % sw;
            double len = Math.min(sw - xpos, u * (6 + (i % 3) * 4) + Math.min(1, lines) * u * 55);
            r.quad(sx + xpos, ly, len, u * 1.2, rgb(gc, 70 + (i % 3) * 25));
        }

        // elytra with a gentle bob
        double ex = sx + sw * 0.32, ey = sy + sh / 2 + Math.sin(clock * 2.2) * u * 3;
        double px = u * 3;
        for (int row = 0; row < ELYTRA.length; row++)
            for (int col = 0; col < ELYTRA[row].length(); col++)
                if (ELYTRA[row].charAt(col) == 'X') {
                    double qx = ex - ELYTRA[row].length() * px / 2 + col * px, qy = ey - ELYTRA.length * px / 2 + row * px;
                    r.quad(qx - u, qy - u, px + 2 * u, px + 2 * u, rgb(gc, 40));
                    r.quad(qx, qy, px, px, whiten(gc, 0.7, 255));
                }

        // big speed number like the speedometer
        String reading = bps(v);
        String unit = "blocks/s";
        double rwid = theme.textWidth(reading, reading.length(), true), uwid = theme.textWidth(unit);
        r.text(reading, sx + sw - rwid - uwid - u * 14, sy + u * 6, whiten(gc, 0.55, 255), true);
        r.text(unit, sx + sw - uwid - u * 8, sy + u * 6 + tth - th, rgb(gc, 200), false);

        // sliders
        double rowH = u * ROW;
        // sliders right of the picture, level with it
        double titleLeft = left;
        double rowsTop = stacked ? sy + sh + u * GAP : sy;
        if (!stacked) left += sw + u * SIDE_GAP;
        double valueW = u * 70;
        double labelW = Math.min(labelWidth, Math.max(u * 70, right - left - valueW - u * 12 - u * 50));
        trackX = left + labelW;
        trackW = right - valueW - trackX - u * 12;
        double rad = u * 5;

        boolean down = ClickGuard.leftDown();
        boolean inside = mouseX >= x && mouseX <= x + width && mouseY >= y && mouseY <= y + boxH();
        Row hover = Row.NONE, valueHit = Row.NONE;
        for (int i = 0; i < ROWS.length; i++) {
            double ry = rowY(i, rowsTop, rowH);
            if (mouseX >= left && mouseX <= right && mouseY >= ry && mouseY < ry + rowH) {
                hover = ROWS[i];
                if (mouseX >= right - valueW - u * 2) valueHit = ROWS[i];
            }
        }
        if (down && !wasDown) {
            // click off the typing box ends typing
            if (editing != Row.NONE && valueHit != editing) commitEdit();
            if (inside) {
                if (overReset) {
                    s.start.reset(); s.top.reset(); s.plateau.reset(); s.step.reset();
                } else if (valueHit != Row.NONE) {
                    if (editing != valueHit) startEdit(valueHit);
                } else if (hover != Row.NONE) {
                    dragging = hover;
                    frozenScale = scaleMax;
                }
            }
        }
        if (!down) dragging = Row.NONE;
        wasDown = down;
        if (dragging != Row.NONE) drag(mouseX);
        if (editing != Row.NONE && typer.poll(nowNanos)) commitEdit();
        start = s.start.get(); top = s.top.get(); plateau = s.plateau.get(); step = s.step.get();

        double[] fractions = {
            start / scaleMax, top / scaleMax, plateau / scaleMax,
            Math.log(Math.max(STEP_MIN, step) / STEP_MIN) / Math.log(STEP_MAX / STEP_MIN)
        };
        String[] values = { tick(start), tick(top), tick(plateau), String.format(Locale.ROOT, "%.2f", step) };

        for (int i = 0; i < ROWS.length; i++) {
            double ry = rowY(i, rowsTop, rowH), cy = ry + rowH / 2;
            boolean active = dragging == ROWS[i] || (dragging == Row.NONE && hover == ROWS[i]);
            SettingColor col = ROWS[i] == Row.TOP ? green : ROWS[i] == Row.STEP ? WARNING : primary;
            if (active) r.quad(left - u * 4, ry, right - left + u * 8, rowH, rgb(col, 16));

            if (i == 2) {
                double bandMid = ry - rowH / 2;   // divider sits mid-row
                r.text("Advanced", left, bandMid - th / 2, rgb(primary, 130), false);
                r.quad(left + theme.textWidth("Advanced") + u * 8, bandMid - u / 2, right - left - theme.textWidth("Advanced") - u * 8, u, rgb(primary, 40));
            }

            r.text(fit(NAMES[i], labelW - u * 8, false), left, cy - th / 2, ROWS[i] == Row.STEP ? rgb(WARNING, 255) : whiten(primary, 0.5, active ? 255 : 220), false);

            double f = Math.max(0, Math.min(1, fractions[i]));
            double fillW = trackW * f, kx = trackX + fillW;
            r.quad(trackX, cy - u * 2, trackW, u * 4, rgb(col, 42));
            double[] extra = {6 * u, 4 * u, 2 * u};
            for (int g = 0; g < 3; g++) r.quad(trackX, cy - 2 * u - extra[g], fillW, 4 * u + 2 * extra[g], rgb(col, Glow.ALPHA[g] / 2));
            r.quad(trackX, cy - u * 2, fillW, u * 4, rgb(col, 255));
            r.quad(trackX, cy - u * 0.5, fillW, u, whiten(col, 0.6, 210));

            double sz = active ? rad + u * 1.5 : rad;
            for (int g = 0; g < 3; g++) {
                double e = (9 - g * 3) * u * (active ? 1 : 0.6);
                r.quad(kx - sz - e, cy - sz - e, (sz + e) * 2, (sz + e) * 2, rgb(col, Glow.ALPHA[g]));
            }
            r.quad(kx - sz - u, cy - sz - u, (sz + u) * 2, (sz + u) * 2, whiten(col, 0.8, 255));
            r.quad(kx - sz, cy - sz, sz * 2, sz * 2, rgb(col, 255));

            // click the number to type
            double boxX = right - valueW, boxY = cy - th / 2 - u * 4, boxH = th + u * 8;
            boolean typing = editing == ROWS[i];
            boolean overValue = valueHit == ROWS[i] && dragging == Row.NONE;
            if (typing) {
                r.quad(boxX, boxY, valueW, boxH, rgb(col, 55));
                outline(r, boxX, boxY, valueW, boxH, u, rgb(col, 255));
                String shown = typer.text() + ((clock % 1.0) < 0.5 ? "_" : " ");
                r.text(fit(shown, valueW - u * 8, false), boxX + u * 5, cy - th / 2, whiten(col, 0.8, 255), false);
            } else {
                if (overValue) {
                    r.quad(boxX, boxY, valueW, boxH, rgb(col, 28));
                    outline(r, boxX, boxY, valueW, boxH, u, rgb(col, 140));
                }
                String value = fit(values[i], valueW - u * 8, false);
                r.text(value, right - u * 4 - theme.textWidth(value), cy - th / 2, ROWS[i] == Row.STEP ? rgb(WARNING, 255) : whiten(col, 0.55, 255), false);
            }
        }

        // one line: hovered slider's help, else what the preview is doing
        Row focus = dragging != Row.NONE ? dragging : hover;
        String info;
        if (editing != Row.NONE) {
            focus = editing;
            info = editing == Row.STEP ? "Careful! Type 0.01 to 5, then press Enter" : "Type blocks per tick, then press Enter";
        } else if (valueHit != Row.NONE && dragging == Row.NONE) {
            info = "Click the number to type your own";
        } else {
            info = focus != Row.NONE ? hint(focus) : summary(start, top, plateau, step);
        }
        SettingColor infoColor = focus == Row.STEP ? WARNING : primary;
        Color infoCol = focus == Row.STEP ? rgb(infoColor, 255) : whiten(infoColor, focus != Row.NONE ? 0.6 : 0.3, 230);
        // on the title row after the title, before reset like the other settings
        double infoX = titleLeft + theme.textWidth(title, title.length(), true) + u * 6;
        double room = resetX - u * 12 - infoX - theme.textWidth("- ");
        String infoLine = infoTicker.view(theme, info, room);
        if (!infoLine.isEmpty()) r.text("- " + infoLine, infoX, y + u * PAD + (header - th) / 2, infoCol, false);
    }

    private void startEdit(Row row) {
        editing = row;
        typer.begin(row == Row.STEP ? String.format(Locale.ROOT, "%.2f", s.step.get()) : tick(row == Row.START ? s.start.get() : row == Row.TOP ? s.top.get() : s.plateau.get()));
    }

    // apply typed number, junk dropped
    private void commitEdit() {
        Row row = editing;
        editing = Row.NONE;
        double typed;
        try {
            typed = Double.parseDouble(typer.text());
        } catch (NumberFormatException e) {
            return;
        }
        if (row == Row.STEP) {
            s.step.set(Math.max(STEP_MIN, Math.min(STEP_MAX, Math.round(typed * 1000) / 1000.0)));
            return;
        }
        double perTick = Math.round(typed * 1000) / 1000.0;
        switch (row) {
            case START -> s.start.set(Math.max(0, Math.min(perTick, s.top.get())));
            case TOP -> s.top.set(Math.max(perTick, s.start.get()));
            case PLATEAU -> s.plateau.set(Math.max(0.01, perTick));
            default -> { }
        }
    }

    private static double rowY(int i, double rowsTop, double rowH) {
        return rowsTop + (i >= 2 ? i + 1 : i) * rowH;
    }

    // every help line, so the panel can be wide enough for the longest
    private static final String[] INFO_TEXTS = {
        "Careful! Type 0.01 to 5, then press Enter", "Type blocks per tick, then press Enter", "Click the number to type your own",
        "How fast you are going the moment you take off", "The fastest you will ever go",
        "Acceleration weakens as you near this speed and stops at it", "Careful! Only change this if you know what you are doing",
        "You always fly at 9999.99 blocks per second", "You are already near top speed when you take off",
        "You reach top speed in 99 seconds. Drag a slider to change it", "You level off at 9999.99 blocks per second"
    };

    private static String hint(Row row) {
        return switch (row) {
            case START -> "How fast you are going the moment you take off";
            case TOP -> "The fastest you will ever go";
            case PLATEAU -> "Acceleration weakens as you near this speed and stops at it";
            case STEP -> "Careful! Only change this if you know what you are doing";
            default -> "";
        };
    }

    private String summary(double start, double top, double plateau, double step) {
        if (start >= top - 1e-9) return "You always fly at " + bps(top) + " blocks per second";
        int reach = ticksToTop(start, top, plateau, step);
        if (reach == 0) return "You are already near top speed when you take off";
        if (reach >= 0) {
            double secs = reach / TICKS_PER_SECOND;
            String time = secs < 10 ? String.format(Locale.ROOT, "%.1f", secs) : String.valueOf(Math.round(secs));
            return "You reach top speed in " + time + " seconds. Drag a slider to change it";
        }
        double v = Math.min(start, top);
        for (int i = 0; i < 2400; i++) v = Math.min(v + gain(v, step, plateau), top);
        return "You level off at " + bps(v) + " blocks per second";
    }

    private void drag(double mouseX) {
        boolean fine = InputConstants.isKeyDown(InputConstants.KEY_LSHIFT) || InputConstants.isKeyDown(InputConstants.KEY_RSHIFT);
        double norm = Math.max(0, Math.min(1, (mouseX - trackX) / trackW));
        double v = norm * scaleMax;
        switch (dragging) {
            case START -> s.start.set(Math.min(snap(v, fine), s.top.get()));
            case TOP -> s.top.set(Math.max(snap(v, fine), s.start.get()));
            case PLATEAU -> s.plateau.set(Math.max(0.01, snap(v, fine)));
            case STEP -> {
                double st = STEP_MIN * Math.pow(STEP_MAX / STEP_MIN, norm);
                double places = fine ? 1000 : 100;
                s.step.set(Math.max(STEP_MIN, Math.min(STEP_MAX, Math.round(st * places) / places)));
            }
            default -> { }
        }
    }

    // snap to tenths, whole numbers become x.999 like the defaults, shift = thousandths
    private static double snap(double v, boolean fine) {
        v = Math.max(0, v);
        if (fine) return Math.round(v * 1000) / 1000.0;
        double tenth = Math.round(v * 10) / 10.0;
        return tenth >= 1 && tenth == Math.rint(tenth) ? tenth - 0.001 : tenth;
    }

    private void buildCurve(double start, double top, double plateau, double step) {
        double v = Math.min(start, top);
        for (int i = 0; i <= SIM_TICKS; i++) {
            curve[i] = v;
            v = Math.min(v + gain(v, step, plateau), top);
        }
    }

    // same formula as the flight code
    private static double gain(double v, double step, double plateau) {
        return plateau <= 0 ? 0 : step * (Math.max(0, plateau - v) / plateau);
    }

    // ticks until 99.5% of top speed, -1 if never
    private int ticksToTop(double start, double top, double plateau, double step) {
        double v = Math.min(start, top), goal = top * NEAR_TOP;
        for (int i = 0; i < 2400; i++) {
            if (v >= goal - 1e-9) return i;
            double next = Math.min(v + gain(v, step, plateau), top);
            if (next <= v) return -1;
            v = next;
        }
        return -1;
    }

    private double curveAt(double tick) {
        int i = (int) Math.min(SIM_TICKS - 1, Math.max(0, Math.floor(tick)));
        double f = Math.min(1, Math.max(0, tick - i));
        return curve[i] + (curve[i + 1] - curve[i]) * f;
    }

    // drawing helpers

    // shorten with '..' until it fits
    private String fit(String text, double maxWidth, boolean title) {
        if (theme.textWidth(text, text.length(), title) <= maxWidth) return text;
        String cut = text;
        while (cut.length() > 1 && theme.textWidth(cut + "..", cut.length() + 2, title) > maxWidth) cut = cut.substring(0, cut.length() - 1);
        String out = cut + "..";
        // not even one letter fits: draw nothing rather than run into the neighbouring button
        return theme.textWidth(out, out.length(), title) <= maxWidth ? out : "";
    }

    private void button(GuiRenderer r, String label, double bx, double by, double bw, double bh, boolean hover, SettingColor col, double u) {
        r.quad(bx, by, bw, bh, rgb(col, hover ? 70 : 28));
        outline(r, bx, by, bw, bh, u, rgb(col, hover ? 255 : 150));
        r.text(label, bx + (bw - theme.textWidth(label)) / 2, by + (bh - theme.textHeight()) / 2, hover ? whiten(col, 0.5, 255) : rgb(col, 230), false);
    }

    private void outline(GuiRenderer r, double ox, double oy, double w, double h, double t, Color c) {
        // whole pixel borders, a fractional gui scale otherwise gives uneven or missing lines
        t = Math.max(1, Math.round(t));
        r.quad(ox, oy, w, t, c);
        r.quad(ox, oy + h - t, w, t, c);
        r.quad(ox, oy, t, h, c);
        r.quad(ox + w - t, oy, t, h, c);
    }

    // speedometer colour rule: base, turning secondary over the last quarter
    private static SettingColor zone(SettingColor base, SettingColor top, double fraction) {
        double t = Math.max(0, Math.min(1, (fraction - 0.75) / 0.25));
        return new SettingColor(mix(base.r, top.r, t), mix(base.g, top.g, t), mix(base.b, top.b, t), 255);
    }

    // speed as stored, blocks/tick: 14.999, 0.7
    private static String tick(double perTick) {
        String t = String.format(Locale.ROOT, "%.3f", perTick).replaceAll("0+$", "");
        return t.endsWith(".") ? t.substring(0, t.length() - 1) : t;
    }

    // line travel: linear to 200 b/s, then eases off to avoid blur
    private static double lineSpeed(double blocksPerSecond) {
        final double ref = 200;
        return blocksPerSecond <= ref ? Math.max(0, blocksPerSecond) / ref : 1 + Math.log(blocksPerSecond / ref) * 0.35;
    }

    // preview and summaries use blocks/s
    private static String bps(double perTick) {
        return String.format(Locale.ROOT, "%.1f", perTick * TICKS_PER_SECOND).replaceAll("\\.0$", "");
    }

    private static int mix(int from, int to, double t) {
        return (int) Math.round(from + (to - from) * t);
    }

    // new Color each time, renderer may keep text colours till frame end
    private static Color black(int a) {
        return new Color(0, 0, 0, a);
    }

    private static Color rgb(SettingColor c, int a) {
        return new Color(c.r, c.g, c.b, a);
    }

    private static Color whiten(SettingColor c, double amount, int a) {
        return new Color(mix(c.r, 255, amount), mix(c.g, 255, amount), mix(c.b, 255, amount), a);
    }
}
