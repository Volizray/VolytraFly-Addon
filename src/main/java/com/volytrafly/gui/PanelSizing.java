package com.volytrafly.gui;

import meteordevelopment.meteorclient.MeteorClient;
import meteordevelopment.meteorclient.gui.widgets.WWidget;
import meteordevelopment.meteorclient.gui.widgets.containers.WContainer;
import meteordevelopment.meteorclient.gui.widgets.containers.WView;
import meteordevelopment.meteorclient.gui.widgets.containers.WWindow;

/** keeps all boxes the widest one's width, stored in gui units */
public final class PanelSizing {
    // min width in gui units, boxes only grow past it when their content needs it
    static final double MIN = 200;
    // never squeezed below this (gui units), a window this small is past saving anyway
    private static final double FLOOR = 260;

    private static double units = 0;
    // share of the width asked for by non-panels (menu/mode buttons, action row)
    private static double baseUnits = 0;

    // the user's Menu width setting (1 = the usual width)
    private static java.util.function.DoubleSupplier chosen = () -> 1;
    private static double factor = 1;
    // set by a new Menu width so the rebuilt menu keeps what it asked for (see reset)
    private static boolean keepClaims = false;
    // set by a new Menu width, cleared once the menu has been scrolled back to the top
    private static boolean scrollReset = false;

    // rebuild the window on width change so every box is remade
    private static Runnable rebuild = () -> {};

    // do boxes set the window width? not in Meteor menu, its sliders would stick out
    private static java.util.function.BooleanSupplier ownsWindow = () -> true;

    public static void ownsWindowWhen(java.util.function.BooleanSupplier owns) {
        ownsWindow = owns;
    }

    public static void widthFrom(java.util.function.DoubleSupplier source, Runnable rebuildWindow) {
        chosen = source;
        rebuild = rebuildWindow;
        factor = source.getAsDouble();
    }

    // wait for mouse up or the slider moves mid-drag
    static double factor() {
        if (!ClickGuard.leftDown()) {
            double now = chosen.getAsDouble();
            if (now != factor) {
                factor = now;
                keepClaims = true;
                scrollReset = true;
                rebuild.run();
            }
        }
        return factor;
    }

    // a natural width in gui units with the setting applied. narrowing stops at FLOOR
    private static double scaled(double natural) {
        return Math.max(natural * factor(), Math.min(natural, FLOOR));
    }

    // what a box of this natural width (px) is drawn at
    static double sized(double px, double u) {
        return limit(scaled(px / u) * u, u);
    }

    // one height for every button in the menu
    static double buttonHeight(double th, double u) {
        return 1.5 * (th + u * 4);
    }

    private PanelSizing() {}

    // menu buttons build first, reset so each menu gets its own width
    static void reset() {
        // same menu after a width change: keep needs, avoids a second flicker
        if (keepClaims) return;
        units = 0;
        baseUnits = 0;
    }

    // max box width (px): window minus frame, scrollbar and margin
    static double maxWidth(double u) {
        double screen = MeteorClient.mc.getWindow().getWidth();
        return Math.max(u * FLOOR, screen - Math.max(u * 64, screen * 0.06));
    }

    // px clamped to the room there is
    static double limit(double px, double u) {
        return Math.min(px, maxWidth(u));
    }

    // boxes want more than they get, drop the usual layout
    static boolean squeezed(double u) {
        return units * u > width(u) + 1;
    }

    // register what a box needs (px), returns the shared width (px)
    static double claim(double neededPx, double u) {
        keepClaims = false;
        baseUnits = Math.max(baseUnits, neededPx / u);
        units = Math.max(units, neededPx / u);
        return width(u);
    }

    // claim() for a panel, kept apart from the base width
    static double claimPanel(double neededPx, double u) {
        keepClaims = false;
        units = Math.max(units, neededPx / u);
        return width(u);
    }

    // width asked for by the menu buttons alone (px), the narrowest any panel can get
    static double baseWidth(double u) {
        return sized(baseUnits * u, u);
    }

    // kept as asked and cut down here, so the box grows back when the window does
    static double width(double u) {
        // whole pixels to stay on the grid
        return Math.floor(sized(units * u, u));
    }

    // settings window frame + padding (gui units)
    private static final double FRAME = 24;
    // what narrow() leaves beyond the box and the frame (gui units): the table's own padding
    private static final double MARGIN = 3;

    // box {left, right} in whole px. starts at table left, covers the name column
    // exact Menu width, centred if something else holds the window wider
    static double[] place(WWidget self, double left, double u) {
        double right = left + width(u);
        for (WWidget p = self.parent; p != null; p = p.parent) {
            if (p instanceof WWindow) {
                double gap = Math.max(0, left - p.x);
                double edge = p.x + p.width - gap;
                double spare = edge - right;
                if (spare <= u * FRAME) {
                    right = Math.max(right, edge);
                } else {
                    left += spare / 2;
                    right += spare / 2;
                }
                break;
            }
        }
        return new double[] {Math.round(left), Math.round(right)};
    }

    // before each box draws, covers the first frame before LayoutEnd exists
    static void fitWindow(WWidget self, double u) {
        if (self.parent == null || !ownsWindow.getAsBoolean()) return;
        scrollToTopIfAsked(self);
        WWidget window = windowOf(self);
        if (window != null) narrow(self, window, u);
    }

    // height changes with width, old scroll may be past the end
    private static void scrollToTopIfAsked(WWidget self) {
        if (!scrollReset) return;
        scrollReset = false;
        for (WWidget p = self.parent; p != null; p = p.parent) {
            if (p instanceof WView) {
                toTop(p);
                p.invalidate();
                return;
            }
        }
    }

    private static WWidget windowOf(WWidget self) {
        for (WWidget p = self.parent; p != null; p = p.parent) {
            if (p instanceof WWindow) return p;
        }
        return null;
    }

    // narrow the window to the boxes, keep centred. does nothing if already narrow
    private static void narrow(WWidget self, WWidget window, double u) {
        double want = width(u) + 2 * Math.max(0, self.parent.x - window.x) + u * MARGIN;
        if (window.width <= want + 1) return;
        double old = window.width;
        // header lines keep their stretched width, remeasure from scratch
        forgetStretch(window);
        window.calculateSize();
        window.width = want;
        window.x += (old - want) / 2;
        window.calculateWidgetPositions();
    }

    private static void forgetStretch(WWidget widget) {
        if (!(widget instanceof WContainer c)) {
            widget.width = 0;
            return;
        }
        for (var cell : c.cells) forgetStretch(cell.widget());
    }

    // narrowing mid-layout breaks widgets after it, so LayoutEnd goes last
    // and narrows before the first draw (no flicker)
    private static WWidget lastBox;
    private static double lastU;

    static void noteBox(WWidget self, double u) {
        lastBox = self;
        lastU = u;
    }

    static void finishLayout(WWidget end) {
        if (lastBox == null || !ownsWindow.getAsBoolean()) return;
        WWidget window = windowOf(end);
        if (window != null && window == windowOf(lastBox)) narrow(lastBox, window, lastU);
    }

    // add LayoutEnd between frames so no list changes mid-walk
    static void ensureLayoutEnd() {
        if (lastBox == null || !ownsWindow.getAsBoolean() || lastBox.parent == null) return;
        for (WWidget p = lastBox.parent; p != null; p = p.parent) {
            // WView is a container already, so one check is enough
            if (!(p instanceof WView view)) continue;
            for (var cell : view.cells) {
                if (cell.widget() instanceof LayoutEnd) return;
            }
            view.add(new LayoutEnd());
            return;
        }
    }

    // back to the top of the menu: the view keeps its scroll offset in fields it doesn't expose
    private static void toTop(WWidget view) {
        for (Class<?> c = view.getClass(); c != null; c = c.getSuperclass()) {
            for (String name : new String[] {"scroll", "targetScroll"}) {
                try {
                    var f = c.getDeclaredField(name);
                    f.setAccessible(true);
                    f.setDouble(view, 0);
                } catch (ReflectiveOperationException ignored) {
                }
            }
        }
    }
}
