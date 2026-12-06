package com.volytrafly.gui;

import meteordevelopment.meteorclient.gui.GuiTheme;
import meteordevelopment.meteorclient.gui.renderer.GuiRenderer;
import meteordevelopment.meteorclient.utils.render.color.Color;
import meteordevelopment.meteorclient.utils.render.color.SettingColor;

/** two equal buttons for an ActionRowSetting, lit while its thing is on */
public class ActionRowWidget extends PanelBox {
    private final ActionRowSetting a;
    private double sizedWidth;
    // Meteor can rebuild mid-click, a fresh widget mustn't count the held button
    private boolean wasDown = ClickGuard.heldFromOwnClick();

    public ActionRowWidget(GuiTheme theme, ActionRowSetting setting) {
        super(theme);
        this.a = setting;
        // first thing built on every settings build, so reset the shared box width here
        PanelSizing.reset();
    }

    private double buttonHeight(double u) {
        return PanelSizing.buttonHeight(theme.textHeight(), u);
    }

    @Override
    protected void onCalculateSize() {
        double u = theme.scale(1);
        // fit the longer label, never under the min box width
        double btn = Math.max(theme.textWidth(a.left.text()), theme.textWidth(a.right.text())) + u * 12;
        width = PanelSizing.claim(Math.max(u * PanelSizing.MIN, 2 * btn + u * 3), u);
        sizedWidth = PanelSizing.width(u);
        height = buttonHeight(u);
    }

    // stretch over the name column like the panels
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
        try {
            renderBody(r, mouseX, mouseY, u);
        } finally {
            x = ox;
            y = oy;
            width = ow;
        }
    }

    private void renderBody(GuiRenderer r, double mouseX, double mouseY, double u) {
        SettingColor col = a.primary.get();
        double gap = u * 3, bh = Math.round(buttonHeight(u));
        double bwRaw = (width - gap) / 2;
        boolean down = ClickGuard.leftDown();
        double th = theme.textHeight();
        ActionRowSetting.Button[] buttons = {a.left, a.right};
        boolean pressed = false;

        for (int i = 0; i < buttons.length; i++) {
            ActionRowSetting.Button b = buttons[i];
            // edges on whole pixels, the two buttons share them
            double bx0 = x + i * (bwRaw + gap);
            double bx = Math.round(bx0), bw = Math.round(bx0 + bwRaw) - bx, by = y;
            boolean over = mouseY >= by && mouseY <= by + bh && mouseX >= bx && mouseX <= bx + bw;
            if (over && down && !wasDown && !pressed) {
                ClickGuard.handled();
                b.press();
                pressed = true;
            }
            boolean on = b.isLit();

            r.quad(bx, by, bw, bh, rgb(col, on ? 85 : over ? 55 : 24));
            if (on) {
                r.quad(bx - u * 2, by - u * 2, bw + u * 4, bh + u * 4, rgb(col, 22));
                double bar = u * 2;
                r.quad(bx, by + bh - bar, bw, bar, whiten(col, 0.5));
            }
            outline(r, bx, by, bw, bh, u, rgb(col, on ? 255 : over ? 220 : 120));

            String text = fit(b.text(), bw - u * 6);
            Color textColor = on ? whiten(col, 0.7) : over ? whiten(col, 0.5) : rgb(col, 215);
            r.text(text, bx + (bw - theme.textWidth(text)) / 2, by + (bh - th) / 2, textColor, false);
        }
        wasDown = down;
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
