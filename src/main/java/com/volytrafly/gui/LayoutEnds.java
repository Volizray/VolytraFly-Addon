package com.volytrafly.gui;

import meteordevelopment.meteorclient.events.render.Render2DEvent;
import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.orbit.EventHandler;

/**
 * adds PanelSizing's LayoutEnd to the settings window once its boxes are on screen
 */
// the event bus calls the handlers by reflection, which is why they look unused
@SuppressWarnings("unused")
public class LayoutEnds {
    @EventHandler
    private void onRender(Render2DEvent event) {
        PanelSizing.ensureLayoutEnd();
    }

    @EventHandler
    private void onTick(TickEvent.Post event) {
        PanelSizing.ensureLayoutEnd();
    }
}
