package com.volytrafly.gui;

import meteordevelopment.meteorclient.gui.widgets.WWidget;

/** invisible, sits last in the settings window so PanelSizing runs after layout */
final class LayoutEnd extends WWidget {
    @Override
    protected void onCalculateSize() {
        width = 0;
        height = 0;
    }

    @Override
    protected void onCalculateWidgetPositions() {
        super.onCalculateWidgetPositions();
        PanelSizing.finishLayout(this);
    }
}
