package com.volytrafly.gui;

import meteordevelopment.meteorclient.gui.GuiTheme;
import meteordevelopment.meteorclient.gui.renderer.GuiRenderer;
import meteordevelopment.meteorclient.utils.render.color.Color;
import meteordevelopment.meteorclient.utils.render.color.SettingColor;

/** neon button row for a TabsSetting, open menu is lit */
public class TabsWidget extends PanelBox {
    private static final double GAP = 6;

    private final TabsSetting t;
    private double sizedWidth;
    // start from the current mouse state, switching menus makes Meteor rebuild while the button is still held
    private boolean wasDown = ClickGuard.heldFromOwnClick();

    public TabsWidget(GuiTheme theme, TabsSetting setting) {
        super(theme);
        this.t = setting;
        // reset shared width here (built first), sizing reruns and would never settle
        if (setting.flip == null) PanelSizing.reset();
    }

    private int perRow = 1;
    // room one button needs for its label, icon and switch (px, set when sizing)
    private double fitBtn;
    // button too narrow for content, wrap to more rows
    private boolean needFit;
    private double fitFactor = PanelSizing.factor();

    // narrowest label when wrapping at a space
    private double twoLineWidth(String label) {
        double best = theme.textWidth(label);
        for (int i = label.indexOf(' '); i >= 0; i = label.indexOf(' ', i + 1))
            best = Math.min(best, Math.max(theme.textWidth(label.substring(0, i)), theme.textWidth(label.substring(i + 1))));
        return best;
    }

    // right room for the on/off switch (0 on plain buttons)
    private double switchSpace(double u) {
        return t.flip != null ? u * 38 : 0;
    }

    // buttons have a small animated picture at the left? (mode buttons and the top menu)
    private boolean hasIcons() {
        return t.icons != null && t.icons.size() >= t.labels.size();
    }

    // picture square side
    private double iconSide(double u) {
        return buttonHeight(u) - u * 7;
    }

    // left room for the picture
    private double iconSpace(double u) {
        return hasIcons() ? iconSide(u) + u * 5 : 0;
    }

    // plain menu buttons are slim, mode buttons tall enough for the switch
    private boolean slim() {
        return t.flip == null;
    }

    // all buttons same height: one text line, 1.5x the old slim height
    private double buttonHeight(double u) {
        return PanelSizing.buttonHeight(theme.textHeight(), u);
    }

    private double gapUnits() {
        return slim() ? 3 : GAP;
    }

    // side padding kept free of text
    private double sidePad(double u) {
        return u * (slim() ? 6 : 12);
    }

    // all buttons same size, one row or a grid if columns is set
    @Override
    protected void onCalculateSize() {
        double u = theme.scale(1);
        double gap = u * gapUnits(), btn = 0;
        // preferred width leaves equal room both sides, so the text can sit dead centre
        for (String label : t.labels) btn = Math.max(btn, twoLineWidth(label) + u * 10 + 2 * Math.max(switchSpace(u), iconSpace(u)));
        int n = t.labels.size();
        perRow = t.columns > 0 ? Math.min(t.columns, n) : n;
        // single row only asks for min width, buttons shrink (labels wrap) to whatever the other boxes settle on
        boolean singleRow = t.columns <= 0;
        double need = singleRow ? 0 : perRow * btn + (perRow - 1) * gap;
        width = PanelSizing.claim(Math.max(u * PanelSizing.MIN, need), u);
        sizedWidth = PanelSizing.width(u);
        double widest = 0;
        for (String label : t.labels) widest = Math.max(widest, (slim() ? theme.textWidth(label) : twoLineWidth(label)) + sidePad(u) + switchSpace(u) + iconSpace(u));
        fitBtn = widest;
        if (PanelSizing.squeezed(u) || needFit) {
            // not enough room: wrap into more rows
            int fits = (int) Math.max(1, Math.floor((sizedWidth + gap) / (fitBtn + gap) + 1e-6));
            perRow = Math.max(1, Math.min(perRow, fits));
            // even rows, not a full one and a lonely button
            if (!sectioned() && perRow < n) perRow = (n + (n + perRow - 1) / perRow - 1) / ((n + perRow - 1) / perRow);
        }
        height = totalHeight(u);
    }

    // sections = captioned button groups, none = one block

    private boolean sectioned() {
        return t.sectionStarts != null && t.sectionStarts.length > 0 && t.sectionTitles != null;
    }

    private int sectionCount() {
        return sectioned() ? t.sectionStarts.length : 1;
    }

    private int sectionStart(int s) {
        return sectioned() ? t.sectionStarts[s] : 0;
    }

    private int sectionEnd(int s) {
        return sectioned() && s + 1 < t.sectionStarts.length ? t.sectionStarts[s + 1] : t.labels.size();
    }

    private int sectionOf(int i) {
        int found = 0;
        for (int s = 0; s < sectionCount(); s++) if (i >= sectionStart(s)) found = s;
        return found;
    }

    private double captionHeight(double u) {
        return sectioned() ? theme.textHeight() + u * 5 : 0;
    }

    private double sectionGap(double u) {
        return u * 9;
    }

    private int rowsIn(int s) {
        int count = sectionEnd(s) - sectionStart(s);
        return Math.max(1, (count + perRow - 1) / perRow);
    }

    // y from widget top to where section s starts (its caption if any)
    private double sectionTop(int s, double u) {
        double gap = u * gapUnits(), bh = buttonHeight(u), top = 0;
        for (int i = 0; i < s; i++) top += captionHeight(u) + rowsIn(i) * bh + (rowsIn(i) - 1) * gap + sectionGap(u);
        return top;
    }

    private double totalHeight(double u) {
        int last = sectionCount() - 1;
        double gap = u * gapUnits(), bh = buttonHeight(u);
        return sectionTop(last, u) + captionHeight(u) + rowsIn(last) * bh + (rowsIn(last) - 1) * gap;
    }

    // stretch over the name column, same width as the panels
    @Override
    protected void renderBox(GuiRenderer r, double mouseX, double mouseY, double delta) {
        double u = theme.scale(1);
        double ox = x, ow = width, oy = y;
        if (parent != null) x = Math.min(x, parent.x);
        // whole pixels only: a half pixel edge makes borders and text look squashed at some window sizes
        x = Math.round(x);
        y = Math.round(y);
        // exactly the chosen width, filling the window only when the gap is just its frame
        double[] box = PanelSizing.place(this, x, u);
        x = box[0];
        width = box[1] - box[0];
        if (Math.abs(PanelSizing.width(u) - sizedWidth) > 0.01) invalidate();
        // new Menu width: try the usual rows again
        if (fitFactor != PanelSizing.factor()) {
            fitFactor = PanelSizing.factor();
            needFit = false;
            invalidate();
        }
        try {
            renderBody(r, mouseX, mouseY, u);
        } finally {
            x = ox;
            y = oy;
            width = ow;
        }
    }

    private void renderBody(GuiRenderer r, double mouseX, double mouseY, double u) {
        SettingColor col = t.primary.get();
        int n = t.labels.size();
        int open = t.selected.getAsInt();
        double gap = u * gapUnits(), bh = Math.round(buttonHeight(u));
        double bwRaw = (width - gap * (perRow - 1)) / perRow;
        // buttons narrower than what they hold (window too small for this gui scale): ask for another layout
        if (!needFit && perRow > 1 && bwRaw < fitBtn - u * 4) {
            needFit = true;
            invalidate();
        }
        boolean down = ClickGuard.leftDown();
        double th = theme.textHeight();

        // section captions with a thin rule out to the right
        if (sectioned()) {
            for (int sec = 0; sec < sectionCount(); sec++) {
                String title = t.sectionTitles.get(sec);
                double cy = y + sectionTop(sec, u), tw = theme.textWidth(title);
                r.text(title, x + u * 1, cy, rgb(col, 175), false);
                r.quad(x + u * 1 + tw + u * 7, cy + th / 2, Math.max(0, width - tw - u * 8), u, rgb(col, 55));
            }
        }

        for (int i = 0; i < n; i++) {
            int sec = sectionOf(i), inSec = i - sectionStart(sec), row = inSec / perRow;
            // edges on whole pixels, neighbouring buttons share them
            double bx0 = x + (inSec % perRow) * (bwRaw + gap);
            double bx = Math.round(bx0), bw = Math.round(bx0 + bwRaw) - bx;
            double by = Math.round(y + sectionTop(sec, u) + captionHeight(u) + row * (bh + gap));
            boolean over = mouseY >= by && mouseY <= by + bh && mouseX >= bx && mouseX <= bx + bw;
            // switch at the right end: click it flips the feature, click elsewhere picks the button
            double sw = u * 28, sh = u * 14, sx = bx + bw - sw - u * 6, sy = by + (bh - sh) / 2;
            boolean overSwitch = t.flip != null && mouseX >= sx && mouseX <= sx + sw && mouseY >= sy && mouseY <= sy + sh;
            if (over && down && !wasDown) {
                ClickGuard.handled();
                if (overSwitch) t.flip.accept(i);
                else if (i != open) t.select.accept(i);
            }
            boolean on = i == open;

            // open menu: filled, glowing, bar underneath
            r.quad(bx, by, bw, bh, rgb(col, on ? 85 : over ? 55 : 24));
            if (on) {
                r.quad(bx - u * 2, by - u * 2, bw + u * 4, bh + u * 4, rgb(col, 22));
                double bar = u * 2;
                r.quad(bx, by + bh - bar, bw, bar, whiten(col, 0.5));
            }
            outline(r, bx, by, bw, bh, u, rgb(col, on ? 255 : over ? 220 : 120));

            double iconRoom = iconSpace(u);
            double textW = Math.max(0, bw - sidePad(u) - switchSpace(u) - iconRoom), free = bx + iconRoom;
            java.util.List<String> parts = split(t.labels.get(i), textW);
            // centre on the whole button, nudged only if that would run into the picture or the switch
            double widestPart = 0;
            for (String part : parts) widestPart = Math.max(widestPart, theme.textWidth(part));
            double lo = free + widestPart / 2, hi = bx + bw - switchSpace(u) - widestPart / 2;
            double textCx = lo > hi ? (lo + hi) / 2 : Math.max(lo, Math.min(hi, bx + bw / 2));
            double block = parts.size() * th + (parts.size() - 1) * u;
            double ty = by + (bh - block) / 2 - 0;
            boolean running = t.lit != null && t.lit.test(i);
            // switched-off modes read dimmer
            int idleAlpha = t.lit != null && !running ? 140 : 215;
            Color text = on ? whiten(col, 0.7) : over ? whiten(col, 0.5) : rgb(col, idleAlpha);
            for (int l = 0; l < parts.size(); l++)
                r.text(parts.get(l), textCx - theme.textWidth(parts.get(l)) / 2, ty + l * (th + u), text, false);

            // mode picture moves while on or hovered, still and dim while off
            if (hasIcons()) {
                // mode buttons light with their switch, plain menu buttons with the open menu
                boolean lively = t.flip != null ? running : on;
                boolean animate = lively || over;
                double side = iconSide(u);
                PanelCanvas cv = new PanelCanvas(r, theme, System.nanoTime() / 1.0e9, 0, col, col, 1);
                t.icons.get(i).draw(cv, bx + u * 5 + side / 2, by + bh / 2, side, col, lively ? 1 : over || on ? 0.7 : 0.4, animate ? System.nanoTime() / 1.0e9 : 0.8);
            }

            // on/off switch, square on the right when on
            if (t.flip != null) {
                if (running) r.quad(sx - u * 2, sy - u * 2, sw + u * 4, sh + u * 4, rgb(col, 45));
                r.quad(sx, sy, sw, sh, rgb(col, running ? 80 : 24));
                outline(r, sx, sy, sw, sh, u, rgb(col, running ? 230 : overSwitch ? 170 : 100));
                double kn = sh - u * 6, kx = running ? sx + sw - kn - u * 3 : sx + u * 3;
                r.quad(kx, sy + (sh - kn) / 2, kn, kn, running ? whiten(col, 0.7) : rgb(col, overSwitch ? 190 : 130));
            }
        }
        wasDown = down;
    }

    // one line tall, long mode names squeeze onto two max
    private static final int MAX_LINES = 2;

    // break at spaces into the fewest lines that fit (max two, an overlong word is cut later)
    private java.util.List<String> wrap(String text, double maxWidth) {
        java.util.List<String> out = new java.util.ArrayList<>();
        if (theme.textWidth(text) <= maxWidth) { out.add(text); return out; }
        String line = "";
        for (String word : text.split(" ")) {
            String next = line.isEmpty() ? word : line + " " + word;
            if (line.isEmpty() || theme.textWidth(next) <= maxWidth) line = next;
            else { out.add(line); line = word; }
        }
        if (!line.isEmpty()) out.add(line);
        // too many lines: keep the first ones, last carries the rest (shortened with '..')
        while (out.size() > MAX_LINES) {
            int last = out.size() - 1;
            out.set(last - 1, out.get(last - 1) + " " + out.remove(last));
        }
        return out;
    }

    // one line if it fits, else as many as the buttons were sized for
    private java.util.List<String> split(String text, double maxWidth) {
        java.util.List<String> parts = new java.util.ArrayList<>();
        if (slim()) { parts.add(fit(text, maxWidth)); return parts; }
        for (String l : wrap(text, maxWidth)) parts.add(fit(l, maxWidth));
        return parts;
    }

    private String fit(String text, double maxWidth) {
        if (theme.textWidth(text) <= maxWidth) return text;
        String cut = text;
        while (cut.length() > 1 && theme.textWidth(cut + "..") > maxWidth) cut = cut.substring(0, cut.length() - 1);
        // not even a letter + dots fit, draw nothing
        return theme.textWidth(cut + "..") <= maxWidth ? cut + ".." : "";
    }

    private static void outline(GuiRenderer r, double ox, double oy, double w, double h, double th, Color c) {
        // whole pixel borders, a fractional gui scale otherwise gives uneven or missing lines
        th = Math.max(1, Math.round(th));
        r.quad(ox, oy, w, th, c);
        r.quad(ox, oy + h - th, w, th, c);
        r.quad(ox, oy, th, h, c);
        r.quad(ox + w - th, oy, th, h, c);
    }

    // new Color each time, renderer may keep text colours till frame end
    private static Color rgb(SettingColor c, int a) {
        return new Color(c.r, c.g, c.b, Math.max(0, Math.min(255, a)));
    }

    private static Color whiten(SettingColor c, double amount) {
        return new Color(mix(c.r, amount), mix(c.g, amount), mix(c.b, amount), 255);
    }

    private static int mix(int from, double t) {
        return (int) Math.round(from + (255 - from) * t);
    }
}
