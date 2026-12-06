package com.volytrafly.gui;

import meteordevelopment.meteorclient.gui.GuiTheme;
import meteordevelopment.meteorclient.gui.renderer.GuiRenderer;
import meteordevelopment.meteorclient.gui.widgets.WWidget;

/** shared by menu boxes: report position to PanelSizing + fit the window */
abstract class PanelBox extends WWidget {
    protected final GuiTheme theme;

    PanelBox(GuiTheme theme) {
        this.theme = theme;
    }

    @Override
    protected void onCalculateWidgetPositions() {
        super.onCalculateWidgetPositions();
        PanelSizing.noteBox(this, theme.scale(1));
    }

    @Override
    protected final void onRender(GuiRenderer r, double mouseX, double mouseY, double delta) {
        PanelSizing.fitWindow(this, theme.scale(1));
        renderBox(r, mouseX, mouseY, delta);
    }

    protected abstract void renderBox(GuiRenderer r, double mouseX, double mouseY, double delta);
}
