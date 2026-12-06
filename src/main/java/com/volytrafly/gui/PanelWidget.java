package com.volytrafly.gui;

import com.mojang.blaze3d.platform.InputConstants;
import com.volytrafly.gui.PanelSetting.Item;
import meteordevelopment.meteorclient.gui.GuiTheme;
import meteordevelopment.meteorclient.gui.screens.settings.ColorSettingScreen;
import meteordevelopment.meteorclient.gui.screens.settings.EntityTypeListSettingScreen;
import meteordevelopment.meteorclient.gui.renderer.GuiRenderer;
import meteordevelopment.meteorclient.MeteorClient;
import meteordevelopment.meteorclient.settings.EntityTypeListSetting;
import meteordevelopment.meteorclient.settings.Setting;
import meteordevelopment.meteorclient.utils.misc.Keybind;
import meteordevelopment.meteorclient.utils.render.color.Color;
import meteordevelopment.meteorclient.utils.render.color.SettingColor;

import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** neon panel for a PanelSetting: title row, then equal-height rows */
public class PanelWidget extends PanelBox {
    // vertical layout, gui units
    private static final double PAD = 8, GAP = 10, ROW = 26;
    // gap under every box (gui units), never drawn in
    static final double BOX_GAP = 5;
    private static final int[] GLOW_ALPHA = {5, 10, 20};

    private final PanelSetting p;

    // size this was last computed for, relayout if the visible rows change
    private boolean sizedOn;
    private int sizedRows;
    private double sizedPreview;
    private double sizedWidth;

    private double labelWidth, trackX, trackW;
    // tiles per row and picture-beside-rows, both depend on the room (worked out when measuring)
    private int cols = 1;
    private boolean sideOn;
    // picture width when above the rows, huge = beside them
    private double previewW = 1e9;
    private Item dragging, editing;
    // mouse over the keybind reset button (set while drawing the title row)
    private boolean overKeyReset;
    // start from current mouse state, rebuild mid-click would flip switches back
    private boolean wasDown = ClickGuard.heldFromOwnClick();
    private long lastNanos;
    // preview clock, only ticks while drawn
    private double animClock;
    private final NumberTyper typer = new NumberTyper();

    private String sizedKeyName = "";

    // keybind being set (one menu-wide) + keys held when it started
    private static Setting<Keybind> listening;
    private static final Map<Integer, Boolean> KEYS_WAS = new HashMap<>();
    private static boolean midWas, rightWas;
    // all the named key constants so no raw key numbers
    private static final int[] KEY_CODES = Arrays.stream(InputConstants.class.getFields())
        .filter(f -> f.getName().startsWith("KEY_") && f.getType() == int.class && Modifier.isStatic(f.getModifiers()))
        .mapToInt(f -> {
            try {
                return f.getInt(null);
            } catch (IllegalAccessException e) {
                return -1;
            }
        })
        .filter(k -> k > 0)
        .distinct()
        .toArray();

    public PanelWidget(GuiTheme theme, PanelSetting setting) {
        super(theme);
        this.p = setting;
    }

    // height of the drawn box, without the gap below it
    private double boxH() {
        return height - theme.scale(1) * BOX_GAP;
    }

    private List<Item> visibleRows() {
        List<Item> out = new ArrayList<>();
        if (!p.isOn()) return out;
        for (Item it : p.items) if (it.shown.getAsBoolean()) out.add(it);
        return out;
    }

    private double heightFor(int rows, double u, double th, double tth) {
        double header = headerHeight(u, th, tth) + helpBlock(u, th);
        // off: title row and help text only
        if (!p.isOn()) return u * PAD + header + u * PAD;
        double h = u * PAD + header;
        if (showsPreview() && sideLayout()) {
            // picture goes left of the rows, take the taller of the two
            h += u * GAP + Math.max(previewPx(u, th), rows * rowPx(u, th));
            return h + u * PAD;
        }
        if (showsPreview()) h += u * GAP + previewPx(u, th);
        if (rows > 0) h += u * GAP + (p.tiles > 0 ? tileBlock(rows, u, th) : rows * rowPx(u, th));
        return h + u * PAD;
    }

    private double rowPx(double u, double th) {
        return Math.max(u * ROW, PanelSizing.buttonHeight(th, u) + u * 4);
    }

    // title row

    private double headerBase(double u, double th, double tth) {
        return Math.max(PanelSizing.buttonHeight(th, u), tth);
    }

    // help text sits on this row beside the title, no extra height
    private double headerHeight(double u, double th, double tth) {
        return headerBase(u, th, tth);
    }

    // every panel with an on/off setting shows its switch here, mode panels too
    private boolean hasSwitch() {
        return p.master != null;
    }

    private static final int HELP_MAX_LINES = 3;
    private static final String SWITCH_HELP = "Turns this feature on or off";
    private static final String RESET_HELP = "Puts every setting in this box back to its default. The key and the on/off switch are left alone";
    private static final String KEY_BUTTON_HELP = "Click, then press a key to turn this feature on and off with it. Backspace clears it";
    private static final String TILE_PREFIX_LONGEST = "Click to go to the next option. ";

    // lines reserved for help, sized for the longest text so the panel never resizes
    private int helpLines = 1;
    // previewSizeOf: other panel's label column + help lines, so both picture boxes match
    private double twinLabelWidth;
    private int minHelpLines = 1;

    private double helpPx(double u, double th) {
        return helpLines * th + (helpLines - 1) * u * 2;
    }

    private double helpBlock(double u, double th) {
        return u * 3 + helpPx(u, th);
    }

    private static String desc(Setting<?> s) {
        return s == null ? null : s.description;
    }

    // every line the help can show, for counting reserved lines
    private List<String> helpTexts() {
        List<String> out = new ArrayList<>();
        out.add(p.description == null ? "" : p.description);
        out.add(KEY_HELP);
        out.add(SWITCH_HELP);
        out.add(RESET_HELP);
        out.add(KEY_BUTTON_HELP);
        String pre = p.tiles > 0 ? TILE_PREFIX_LONGEST : "";
        for (Item it : p.items) {
            if (it.kind == Item.Kind.DIVIDER) continue;
            String[] all = {it.hint, desc(it.toggle), desc(it.value), desc(it.list), desc(it.choice), desc(it.button), desc(it.color), desc(it.keybind)};
            for (String d : all) if (d != null && !d.isEmpty()) out.add(pre + d);
        }
        return out;
    }

    // no confirm here, only the menu's Reset to Defaults asks
    private void pressReset() {
        for (Item it : p.items) {
            if (it.toggle != null) it.toggle.reset();
            if (it.value != null) it.value.reset();
            if (it.list != null) it.list.reset();
            if (it.choice != null) it.choice.reset();
            if (it.color != null) it.color.reset();
        }
    }

    // hover text for the title buttons, null if none
    private String headerHelp(boolean overSwitch, boolean overReset, boolean overKey, boolean overKeyReset) {
        if (overSwitch) return SWITCH_HELP;
        if (overReset) return RESET_HELP;
        if (overKeyReset) return "Puts this key back to its default";
        if (overKey) return KEY_BUTTON_HELP;
        return null;
    }

    private double resetLabelWidth() {
        return theme.textWidth("Reset");
    }

    private String keyName() {
        return p.keybind == null ? "" : "Key: " + p.keybind.get();
    }

    // keybind button text: key name or the waiting prompt
    private String keyText() {
        return listening != null && listening == p.keybind ? "Press a key.." : keyName();
    }

    // as wide as the longer text so it doesn't jump while waiting, plus the reset icon
    private double keyWidth(double u) {
        if (p.keybind == null) return 0;
        return Math.min(u * 170, Math.max(theme.textWidth("Press a key.."), theme.textWidth(keyName())) + u * 14 + keyIconWidth(u));
    }

    // room for the reset icon at the right end of the keybind button
    private double keyIconWidth(double u) {
        return u * 22;
    }

    private static final PanelSetting.Icon RESET_ICON = TileIcons.resetAll();

    // keybinds list: x where the keybind button starts
    private double rowKeyX() {
        return trackX;
    }

    // keybinds list: x where the reset icon starts
    private double rowIconX(double u) {
        return x + width - u * 10 - u * 4 - keyIconWidth(u);
    }

    private double titleWidth() {
        return theme.textWidth(p.heading, p.heading.length(), true);
    }

    // everything right of the title: reset, keybind, switch + gaps
    private double controlsWidth(double u) {
        double w = resetLabelWidth() + u * 16;
        if (p.keybind != null) w += u * 6 + keyWidth(u);
        if (hasSwitch()) w += u * 12 + u * 34;
        return w;
    }

    // min width the title and buttons fit in
    private double headerNeed(double u) {
        return u * 20 + titleWidth() + u * 14 + controlsWidth(u);
    }

    // tile layout (grid instead of rows)
    private double tileGap(double u) {
        return p.compact ? u * 4 : u * 8;
    }

    // tile name lines, 1 or 2. worked out when sizing
    private int nameLines = 1;
    private boolean hasIcons;

    // picture row height at top of a tile
    private double iconPx(double u) {
        return hasIcons ? u * 30 : 0;
    }

    // compact tiles, same stack with tighter spacing
    private boolean compact() {
        return p.compact && p.tiles > 0;
    }

    private double tileHeight(double u, double th) {
        if (compact()) return u * 35 + nameLines * th + (nameLines - 1) * u * 2 + th;
        return u * 36.5 + (1 + nameLines) * th + (nameLines - 1) * u * 2 + iconPx(u);
    }

    // narrowest label when it can wrap at a space
    private double twoLineWidth(String label) {
        double best = theme.textWidth(label);
        for (int i = label.indexOf(' '); i >= 0; i = label.indexOf(' ', i + 1))
            best = Math.min(best, Math.max(theme.textWidth(label.substring(0, i)), theme.textWidth(label.substring(i + 1))));
        return best;
    }

    private List<String> tileName(String text, double maxWidth) {
        return nameLines <= 1 ? List.of(fit(text, maxWidth, false)) : wrap(text, maxWidth, nameLines);
    }

    private double tileBlock(int count, double u, double th) {
        int gridRows = (count + cols - 1) / cols;
        return gridRows * tileHeight(u, th) + (gridRows - 1) * tileGap(u);
    }

    private static final double SIDE_GAP = 12;

    // would like the picture beside the rows instead of above, closer to square
    private boolean wantsSide() {
        return p.preview != null && p.tiles == 0 && !p.items.isEmpty();
    }

    // picture beside the rows, only when the room is there (set while measuring)
    private boolean sideLayout() {
        return sideOn;
    }

    // width the rows need beside a picture
    private double sideNeed(double u, double th) {
        return labelWidth + u * 190 + sideWidth(u, th) + u * SIDE_GAP;
    }

    // picture width beside rows: at least graphic + captions, grows into spare width
    private double sideWidth(double u, double th) {
        return Math.max(Math.max(u * 300, p.preview.minWidth(u, th)), Math.max(u * p.previewHeight, p.preview.height(u, th)));
    }

    private boolean showsPreview() {
        return p.preview != null && p.isOn();
    }

    // picture height, grows if it needs the room
    private double previewPx(double u, double th) {
        return Math.max(u * p.previewHeight, p.preview.height(u, th, previewW));
    }

    // width one tile needs to fit its longest text
    private double tileNeed(double u) {
        double need = 0;
        for (Item it : p.items) {
            if (it.kind == Item.Kind.DIVIDER) continue;
            double w = twoLineWidth(it.label);
            if (hasSlider(it)) w = Math.max(w, theme.textWidth("1000 " + it.unit) + u * 14);
            if (it.kind == Item.Kind.CHOICE)
                for (Enum<?> e : it.choice.get().getDeclaringClass().getEnumConstants())
                    w = Math.max(w, theme.textWidth(e.name().replaceAll("(?<=[a-z])(?=[A-Z])", " ")));
            need = Math.max(need, w + (p.compact ? u * 8 : u * 10));
        }
        return need;
    }

    // preferred width in px. also sets the label column, draw needs it
    private double neededWidth(double u, double th) {
        double names = 0;
        for (Item it : p.items) {
            double w = theme.textWidth(it.kind == Item.Kind.ENTITY_LIST ? it.label + " (999)" : it.label) + (it.indent ? u * 14 : 0)
                + (it.kind == Item.Kind.TOGGLE_SLIDER ? u * 16 : 0) + (it.kind == Item.Kind.ENTITY_LIST ? u * 16 : 0);
            names = Math.max(names, w);
        }
        labelWidth = names + u * 16;
        double minW = Math.max(u * PanelSizing.MIN, headerNeed(u));   // title + buttons must fit
        if (p.tiles > 0) return Math.max(minW, p.tiles * tileNeed(u) + (p.tiles - 1) * tileGap(u) + u * 20);
        double need = Math.max(minW, labelWidth + u * 190 + (wantsSide() ? sideWidth(u, th) + u * SIDE_GAP : 0));
        if (p.previewTwin != null) {
            // match the other panel's width and label column
            PanelWidget twin = new PanelWidget(theme, p.previewTwin);
            need = Math.max(need, twin.neededWidth(u, th));
            twinLabelWidth = twin.labelWidth;
        }
        return need;
    }

    // lays out the width-dependent stuff, returns height for this many rows
    private double measure(double widthPx, int rows, double u, double th, double tth) {
        sizedKeyName = keyName();
        int lines = 1;
        for (String t : helpTexts()) lines = Math.max(lines, wrap(t, widthPx - u * 20, HELP_MAX_LINES).size());
        helpLines = Math.max(lines, minHelpLines);
        // not enough room: fewer tiles per row, picture above the rows instead of beside them
        if (p.tiles > 0) {
            double gap = tileGap(u);
            cols = (int) Math.max(1, Math.min(p.tiles, Math.floor((widthPx - u * 20 + gap) / (tileNeed(u) + gap) + 1e-6)));
        } else {
            cols = 1;
        }
        sideOn = wantsSide() && widthPx + 0.5 >= sideNeed(u, th);
        // same width the picture is drawn at (see renderBody)
        double inner = widthPx - u * 20;
        previewW = sideOn ? 1e9 : p.heightGroup.size() > 1 ? inner : Math.min(inner, Math.max(inner / 2, u * 300));
        nameLines = 1;
        hasIcons = false;
        if (p.tiles > 0) {
            for (Item it : p.items) {
                if (it.iconDraw != null) {
                    hasIcons = true;
                    break;
                }
            }
            // tiles reserve 2 name lines so heights match across panels
            nameLines = 2;
        }
        return heightFor(rows, u, th, tth);
    }

    // group height: a bit over median panel. returns {target, own full height}
    private double[] groupHeights(double u, double th, double tth) {
        double[] hs = new double[p.heightGroup.size()];
        double mine = 0;
        for (int i = 0; i < hs.length; i++) {
            PanelSetting other = p.heightGroup.get(i);
            PanelWidget w = other == p ? this : new PanelWidget(theme, other);
            double widthPx = Math.max(PanelSizing.baseWidth(u), PanelSizing.sized(w.neededWidth(u, th), u));
            hs[i] = w.measure(widthPx, other.items.size(), u, th, tth);
            if (other == p) mine = hs[i];
        }
        double[] sorted = hs.clone();
        java.util.Arrays.sort(sorted);
        return new double[] {sorted[sorted.length / 2] * 1.15, mine};
    }

    @Override
    protected void onCalculateSize() {
        double u = theme.scale(1);
        double th = theme.textHeight(), tth = theme.textHeight(true);
        width = PanelSizing.claimPanel(neededWidth(u, th), u);
        sizedWidth = PanelSizing.width(u);

        List<Item> rows = visibleRows();
        sizedOn = p.isOn();
        sizedRows = rows.size();
        double twinHeight = 0;
        if (p.previewTwin != null && p.isOn()) {
            // measure the other panel at our width, share its help lines + height
            PanelWidget twin = new PanelWidget(theme, p.previewTwin);
            twin.neededWidth(u, th);
            twinHeight = twin.outerHeight(sizedWidth, u, th, tth);
            minHelpLines = twin.helpLines;
        }
        height = Math.max(outerHeight(sizedWidth, u, th, tth), twinHeight) + u * BOX_GAP;
        // after measuring: the picture's height depends on the width it was measured at
        sizedPreview = showsPreview() ? previewPx(u, th) : 0;
    }

    // own content or the group height, whichever is bigger
    private double outerHeight(double widthPx, double u, double th, double tth) {
        List<Item> rows = visibleRows();
        double h = measure(widthPx, rows.size(), u, th, tth);
        if (p.heightGroup.size() > 1 && p.isOn()) {
            double[] g = groupHeights(u, th, tth);
            // groupHeights used the natural width, redo the width-dependent numbers
            measure(widthPx, rows.size(), u, th, tth);
            h = Math.max(h, Math.max(g[0], g[1]));
        }
        return h;
    }

    // 'How it works' card at the bottom of a panel taller than it needs to be
    private List<String> noteLines(double textWidth) {
        List<String> out = new ArrayList<>();
        for (String note : p.notes) out.addAll(wrap("- " + note, textWidth, 3));
        return out;
    }

    private double notesPx(double u, double th, int lines) {
        return u * 8 + th + u * 5 + lines * (th + u * 2) + u * 4;
    }

    // stretch over Meteor's empty name column, all boxes same width
    @Override
    protected void renderBox(GuiRenderer r, double mouseX, double mouseY, double delta) {
        double ox = x, ow = width, oy = y;
        double u = theme.scale(1);
        if (parent != null) x = Math.min(x, parent.x);
        // whole pixels only: a half pixel edge makes borders and text look squashed at some window sizes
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
            dimWhileOff(r, u);
        } finally {
            x = ox;
            y = oy;
            width = ow;
        }
    }

    // false when the mode's own switch (on its menu button) is off. still works, just looks off
    private boolean switchedOn() {
        return !p.external || p.master == null || p.master.get();
    }

    // dims picture + settings while off, title row stays readable
    private void dimWhileOff(GuiRenderer r, double u) {
        if (switchedOn()) return;
        double th = theme.textHeight(), tth = theme.textHeight(true);
        double top = y + u * PAD + headerHeight(u, th, tth) + helpBlock(u, th) + u * GAP / 2;
        double bottom = y + boxH() - u * PAD;
        if (bottom > top) r.quad(x + u, top, width - u * 2, bottom - top, rgb(0, 0, 0, 100));
    }

    // the four title-row things the mouse can be over, so the rest of the box knows what to show and click
    private record HeaderHover(boolean reset, boolean key, boolean keyReset, boolean toggle) {}

    private void renderBody(GuiRenderer r, double mouseX, double mouseY) {
        double u = theme.scale(1);
        double th = theme.textHeight(), tth = theme.textHeight(true);
        double left = x + u * 10, right = x + width - u * 10;   // text stays between these
        SettingColor primary = p.primary.get(), secondary = p.secondary.get();
        boolean on = p.isOn();
        List<Item> rows = visibleRows();
        if (on != sizedOn || rows.size() != sizedRows || (showsPreview() && Math.abs(previewPx(u, th) - sizedPreview) > 0.01)) invalidate();
        if (editing != null && !rows.contains(editing)) editing = null;
        if (dragging != null && !rows.contains(dragging)) dragging = null;
        long nowNanos = System.nanoTime();
        double clock = nowNanos / 1.0e9;
        double dt = lastNanos == 0 ? 0 : Math.min(0.1, (nowNanos - lastNanos) / 1.0e9);
        lastNanos = nowNanos;
        // preview keeps playing dimmed while off. only runs while this box is drawn, so scrolled away = frozen
        animClock += dt;
        // new keybind name changes the button room, relayout
        if (!keyName().equals(sizedKeyName)) invalidate();
        pollKeybind();

        boolean panelHover = mouseX >= x && mouseX <= x + width && mouseY >= y && mouseY <= y + boxH();
        drawFrame(r, u, primary, on, panelHover);
        HeaderHover h = drawTitleRow(r, mouseX, mouseY, left, right, u, th, tth, primary, on, panelHover);

        // rows
        double header = headerHeight(u, th, tth) + helpBlock(u, th);
        double panelLeft = left;
        // header already includes the help text
        double[] spare = spareHeight(r, rows, left, right, y + u * PAD + header + u * GAP, primary, u, th, tth);
        double rowH = spare[0], rowsTop = spare[1], previewExtra = spare[2];
        if (showsPreview()) {
            double[] moved = drawPreview(r, rows, left, right, rowsTop, rowH, previewExtra, dt, primary, secondary, u, th);
            left = moved[0];
            rowsTop = moved[1];
        }
        if (p.tiles > 0) {
            renderTiles(r, rows, rowsTop, left, right, mouseX, mouseY, h.reset(), h.key(), h.toggle(), primary, secondary, u, th, nowNanos, clock);
            return;
        }
        // narrow: shrink number box + names so the slider has room
        double inner = right - left;
        double valueW = Math.max(u * 70, Math.min(u * 104, inner * 0.28));
        double labelW = Math.min(labelWidth, Math.max(u * 70, inner - valueW - u * 12 - u * 50));
        trackX = left + labelW;
        trackW = right - valueW - trackX - u * 12;

        boolean down = ClickGuard.leftDown();
        boolean inside = mouseX >= x && mouseX <= x + width && mouseY >= y && mouseY <= y + boxH();
        Item hover = null;
        for (int i = 0; i < rows.size(); i++) {
            double ry = rowsTop + i * rowH;
            if (rows.get(i).kind != Item.Kind.DIVIDER && mouseX >= left && mouseX <= right && mouseY >= ry && mouseY < ry + rowH) hover = rows.get(i);
        }
        boolean valueHit = hover != null && hasSlider(hover) && mouseX >= right - valueW - u * 2;
        boolean numberHit = hover != null && hover.kind == Item.Kind.NUMBER && mouseX >= trackX;
        if (down && !wasDown) clickRows(hover, valueHit, numberHit, inside, h, mouseX, u);
        if (!down) dragging = null;
        wasDown = down;
        if (dragging != null) drag(dragging, mouseX);
        if (editing != null && typer.poll(nowNanos)) commitEdit();

        for (int i = 0; i < rows.size(); i++) {
            drawRow(r, rows.get(i), hover, rowsTop + i * rowH, rowH, left, right, valueW, valueHit, mouseX, clock, primary, secondary, u, th);
        }

        // beside title: hovered row's help, else the whole panel's
        String help = headerHelp(h.toggle(), h.reset(), h.key(), h.keyReset());
        String info;
        if (ownsListening()) {
            info = KEY_HELP;
        } else if (editing != null) {
            info = editing.unit.isEmpty() ? "Type a number, then press Enter" : "Type a number in " + editing.unit + ", then press Enter";
        } else if (valueHit && enabled(hover) && dragging == null) {
            info = "Click the number to type your own";
        } else if (help != null) {
            info = help;
        } else if (hover != null) {
            info = hintFor(hover, mouseX);
        } else {
            info = p.description;
        }
        boolean emphasised = hover != null || editing != null || ownsListening() || help != null;
        drawDescription(r, info, emphasised, panelLeft, right, u, th, primary);
    }

    // dark panel, glowing edge
    private void drawFrame(GuiRenderer r, double u, SettingColor primary, boolean on, boolean panelHover) {
        r.quad(x, y, width, boxH(), rgb(0, 0, 0, on ? 95 : 60));
        for (int i = 0; i < 2; i++) {
            double e = i * u;
            int a = on ? (i == 0 ? 90 : 0) : (i == 0 ? (panelHover ? 110 : 55) : 0);
            r.quad(x - e, y - e, width + 2 * e, u, rgb(primary, a));
            r.quad(x - e, y + boxH() + e - u, width + 2 * e, u, rgb(primary, a));
            r.quad(x - e, y - e, u, boxH() + 2 * e, rgb(primary, a));
            r.quad(x + width + e - u, y - e, u, boxH() + 2 * e, rgb(primary, a));
        }
    }

    // title row: name, then from the right reset, keybind, switch
    // description drawn last, what shows depends on the mouse
    private HeaderHover drawTitleRow(GuiRenderer r, double mouseX, double mouseY, double left, double right, double u, double th, double tth,
                                     SettingColor primary, boolean on, boolean panelHover) {
        String reset = "Reset";
        double base = headerBase(u, th, tth);
        double bh = PanelSizing.buttonHeight(th, u), by = y + u * PAD + (base - bh) / 2;
        double hcy = y + u * PAD + base / 2;
        double resetW = resetLabelWidth() + u * 16;
        double resetX = right - resetW;
        boolean overReset = mouseX >= resetX && mouseX <= resetX + resetW && mouseY >= by && mouseY <= by + bh;
        // buttons stay visible while off so the key and reset can still be found
        button(r, reset, resetX, by, resetW, bh, overReset, primary, u);
        // the keybind button gives way first when the box is narrow, the title keeps a little room
        double swNeed = hasSwitch() ? u * 12 + u * 34 : 0;
        double keyRoom = right - left - resetW - u * 6 - swNeed - u * 8 - Math.min(titleWidth(), u * 70);
        double keyMin = keyIconWidth(u) + u * 36;
        double keyW = 0;
        if (p.keybind != null) {
            keyW = Math.min(keyWidth(u), keyRoom);
            // no room for the key button, skip it
            if (keyW < keyMin) keyW = keyRoom >= keyMin ? keyMin : 0;
        }
        double keyX = resetX - u * 6 - keyW;
        // reset icon at the right end of the keybind button resets the key, the rest binds it
        double keyIconW = keyIconWidth(u);
        boolean inKey = keyW > 0 && mouseX >= keyX && mouseX <= keyX + keyW && mouseY >= by && mouseY <= by + bh;
        overKeyReset = inKey && mouseX >= keyX + keyW - keyIconW;
        boolean overKey = inKey && !overKeyReset;
        if (keyW > 0)
            keyButton(r, fit(keyText(), keyW - keyIconW - u * 10, false), keyX, by, keyW, bh, keyIconW, overKey || listening == p.keybind, overKeyReset, primary, u);
        boolean hasSwitch = hasSwitch();
        double beforeSwitch = keyW > 0 ? keyX : resetX;
        double swW = u * 34, swH = u * 16, swX = hasSwitch ? beforeSwitch - u * 12 - swW : beforeSwitch;
        boolean overSwitch = hasSwitch && mouseX >= swX && mouseX <= swX + swW && mouseY >= hcy - swH / 2 && mouseY <= hcy + swH / 2;
        if (hasSwitch) drawSwitch(r, swX, hcy, swW, swH, p.master.get(), primary, overSwitch, u);
        String title = fit(p.heading, swX - left - u * 8, true);
        double titleY = y + u * PAD + (base - tth) / 2;
        r.text(title, left, titleY, on && switchedOn() ? whiten(primary, 0.55, 255) : whiten(primary, 0.35, panelHover ? 235 : 190), true);
        return new HeaderHover(overReset, overKey, overKeyReset, overSwitch);
    }

    // spare height goes to the notes card, else row spacing or picture. returns {row height, rows top, picture extra}
    private double[] spareHeight(GuiRenderer r, List<Item> rows, double left, double right, double top, SettingColor primary,
                                 double u, double th, double tth) {
        double rowH = rowPx(u, th);
        double rowsTop = top;
        double previewExtra = 0;
        if (p.heightGroup.size() > 1 && p.tiles == 0) {
            double extra = Math.max(0, boxH() - heightFor(rows.size(), u, th, tth));
            int n = rows.size();
            boolean carded = false;
            if (extra > 0 && !p.notes.isEmpty()) {
                List<String> lines = noteLines(right - left - u * 16);
                double nh = notesPx(u, th, lines.size()), nt = y + boxH() - u * PAD - nh;
                if (nh + u * GAP <= extra) {
                    carded = true;
                    extra -= nh + u * GAP;
                    r.quad(left, nt, right - left, nh, rgb(0, 0, 0, 50));
                    outline(r, left, nt, right - left, nh, u, rgb(primary, 60));
                    r.text("How it works", left + u * 8, nt + u * 8, whiten(primary, 0.5, 235), false);
                    double ty = nt + u * 8 + th + u * 5;
                    for (String line : lines) {
                        r.text(line, left + u * 8, ty, whiten(primary, 0.3, 215), false);
                        ty += th + u * 2;
                    }
                }
            }
            if (extra > 0 && showsPreview()) {
                previewExtra = extra;
                extra = 0;
            }
            if (!carded && extra > 0) {
                double rowN = rowPx(u, th);
                if (!showsPreview() && n > 0) {
                    rowH = Math.min(rowN + extra / n, rowN * 1.35);
                    extra -= n * (rowH - rowN);
                }
                rowsTop += extra / 2;
            }
        }
        return new double[] {rowH, rowsTop, previewExtra};
    }

    // animated picture, hidden while the feature is off. returns {rows left, rows top} after making room for it
    private double[] drawPreview(GuiRenderer r, List<Item> rows, double left, double right, double rowsTop, double rowH, double previewExtra,
                                 double dt, SettingColor primary, SettingColor secondary, double u, double th) {
        boolean side = sideLayout();
        // picture max half width, beside rows takes what they don't need
        boolean grouped = p.heightGroup.size() > 1;
        double rowsShift = 0;
        double half = (right - left) / 2;
        double pw = side ? Math.max(sideWidth(u, th), Math.min(half, right - left - u * SIDE_GAP - Math.max(labelWidth, twinLabelWidth) - u * 190))
            : Math.min(right - left, Math.max(half, u * 300));   // above rows: half width or more
        // mode panel picture fills the width if no rows beside it
        if (grouped && !side) pw = right - left;
        double pl = side ? left : left + (right - left - pw) / 2;   // centred above rows, left beside them
        // stretch down beside rows, stop before captions run out of room
        double ph = previewPx(u, th);
        if (grouped) {
            double content = side ? Math.max(ph, rows.size() * rowH) : ph;
            ph = content + previewExtra;
            // rows sit in the middle of the picture height
            if (side) rowsShift = Math.max(0, (ph - rows.size() * rowH) / 2);
        } else if (side) ph = Math.max(ph, Math.min(rows.size() * rowH, Math.min(pw * 0.6, pw - u * 150)));
        r.quad(pl, rowsTop, pw, ph, rgb(0, 0, 0, 80));
        outline(r, pl, rowsTop, pw, ph, u, rgb(primary, 70));
        p.preview.draw(new PanelCanvas(r, theme, animClock, dt, primary, secondary, 1).clip(pl, rowsTop, pw, ph), pl, rowsTop, pw, ph);
        // beside: rows start right of the picture, level with it. else under it
        if (side) return new double[] {left + pw + u * SIDE_GAP, rowsTop + rowsShift};
        return new double[] {left, rowsTop + ph + u * GAP};
    }

    // a fresh left click inside the box
    private void clickRows(Item hover, boolean valueHit, boolean numberHit, boolean inside, HeaderHover h, double mouseX, double u) {
        // click off the typing box ends typing
        if (editing != null && !((valueHit || numberHit) && hover == editing)) commitEdit();
        // click anywhere but the keybind button being set cancels the key wait
        Setting<Keybind> keyTarget = h.key() ? p.keybind
            : hover != null && hover.kind == Item.Kind.KEYBIND && mouseX >= rowKeyX() && mouseX < rowIconX(u) ? hover.keybind : null;
        if (ownsListening() && (!inside || keyTarget != listening)) listening = null;
        if (!inside) return;
        ClickGuard.handled();
        if (h.reset()) {
            pressReset();
        } else if (h.keyReset()) {
            resetKey(p.keybind);
        } else if (h.key()) {
            toggleListen(p.keybind);
        } else if (h.toggle()) {
            p.master.set(!p.master.get());
        } else if (hover != null) {
            clickRow(hover, valueHit, numberHit, mouseX, u);
        }
    }

    // what a click does to the row under the mouse
    private void clickRow(Item hover, boolean valueHit, boolean numberHit, double mouseX, double u) {
        boolean enabled = enabled(hover);
        switch (hover.kind) {
            case KEYBIND -> {
                if (mouseX >= rowIconX(u)) resetKey(hover.keybind);
                else if (mouseX >= rowKeyX()) toggleListen(hover.keybind);
            }
            case TOGGLE -> hover.toggle.set(!hover.toggle.get());
            case CHOICE -> hover.nextChoice();
            case TOGGLE_SLIDER -> {
                if (mouseX < trackX) hover.toggle.set(!hover.toggle.get());
                else if (enabled) { if (valueHit) startEdit(hover); else dragging = hover; }
            }
            case SLIDER -> { if (valueHit) startEdit(hover); else dragging = hover; }
            case NUMBER -> { if (numberHit && editing != hover) startEdit(hover); }
            case BUTTON -> { if (mouseX >= trackX) hover.button.action.run(); }
            case COLOR -> { if (mouseX >= trackX) MeteorClient.mc.gui.setScreen(new ColorSettingScreen(theme, hover.color)); }
            case ENTITY_LIST -> {
                if (mouseX < trackX) MeteorClient.mc.gui.setScreen(new EntityTypeListSettingScreen(theme, (EntityTypeListSetting) hover.list));
                else if (enabled) { if (valueHit) startEdit(hover); else dragging = hover; }
            }
            default -> { }
        }
    }

    // one settings row: label on the left, its control from trackX on
    private void drawRow(GuiRenderer r, Item it, Item hover, double ry, double rowH, double left, double right, double valueW, boolean valueHit,
                         double mouseX, double clock, SettingColor primary, SettingColor secondary, double u, double th) {
        double cy = ry + rowH / 2;
        SettingColor col = PanelCanvas.resolve(it.accent, primary, secondary);

        if (it.kind == Item.Kind.DIVIDER) {
            r.text(it.label, left, cy - th / 2, rgb(col, 130), false);
            double lw = theme.textWidth(it.label) + u * 8;
            r.quad(left + lw, cy - u / 2, right - left - lw, u, rgb(col, 40));
            return;
        }

        boolean enabled = enabled(it);
        double k = enabled ? 1 : 0.35;
        boolean active = dragging == it || (dragging == null && hover == it);
        if (active) r.quad(left - u * 4, ry, right - left + u * 8, rowH, rgb(col, 16));

        // label, tick box in front if the row has its own switch
        double lx = left + (it.indent ? u * 14 : 0);
        if (it.kind == Item.Kind.TOGGLE_SLIDER) {
            drawCheck(r, lx, cy, u * 10, it.toggle.get(), col, u);
            lx += u * 16;
        }
        if (it.kind == Item.Kind.ENTITY_LIST) {
            // label is a button opening the entity list, shows how many are picked
            double eh = PanelSizing.buttonHeight(th, u), ew = trackX - lx - u * 8;
            boolean overButton = hover == it && mouseX < trackX;
            button(r, fit(it.label + " (" + it.list.get().size() + ")", ew - u * 16, false), lx, cy - eh / 2, ew, eh, overButton, col, u);
        } else {
            r.text(fit(it.label, trackX - lx - u * 8, false), lx, cy - th / 2, whiten(col, 0.5, (int) ((active ? 255 : 220) * k)), false);
        }

        switch (it.kind) {
            case CHOICE -> {
                // current choice as a button where the slider would be
                double choiceH = PanelSizing.buttonHeight(th, u), choiceW = right - u * 4 - trackX;
                boolean overChoice = hover == it;
                button(r, fit(it.choiceText(), choiceW - u * 16, false), trackX, cy - choiceH / 2, choiceW, choiceH, overChoice, col, u);
            }
            case BUTTON -> {
                double btnH = PanelSizing.buttonHeight(th, u), btnW = right - u * 4 - trackX;
                button(r, fit(it.button.buttonText, btnW - u * 16, false), trackX, cy - btnH / 2, btnW, btnH, hover == it && mouseX >= trackX, col, u);
            }
            case KEYBIND -> {
                // one keybind button, reset icon at its right end
                double btnH = PanelSizing.buttonHeight(th, u), rowIconW = keyIconWidth(u), btnW = right - u * 4 - trackX;
                String shown = listening == it.keybind ? "Press a key.." : String.valueOf(it.keybind.get());
                boolean inRow = hover == it && mouseX >= trackX;
                boolean overIcon = inRow && mouseX >= rowIconX(u);
                keyButton(r, fit(shown, btnW - rowIconW - u * 16, false), trackX, cy - btnH / 2, btnW, btnH, rowIconW,
                    listening == it.keybind || (inRow && !overIcon), overIcon, col, u);
            }
            case COLOR -> drawColorRow(r, it, hover, cy, right, mouseX, col, u, th);
            case NUMBER -> drawNumberRow(r, it, hover, cy, right, mouseX, clock, col, u, th);
            case TOGGLE -> {
                double w = u * 30, h = u * 14;
                drawSwitch(r, right - u * 4 - w, cy, w, h, it.toggle.get(), col, active, u);
            }
            default -> drawSliderRow(r, it, hover, cy, right, valueW, valueHit, clock, active, enabled, col, u, th);
        }
    }

    // colour swatch + numbers, click to change
    private void drawColorRow(GuiRenderer r, Item it, Item hover, double cy, double right, double mouseX, SettingColor col, double u, double th) {
        double boxH = PanelSizing.buttonHeight(th, u), boxW = right - u * 4 - trackX, boxY = cy - boxH / 2;
        boolean over = hover == it && mouseX >= trackX;
        SettingColor now = it.color.get();
        r.quad(trackX, boxY, boxW, boxH, rgb(col, over ? 45 : 22));
        outline(r, trackX, boxY, boxW, boxH, u, rgb(col, over ? 230 : 130));
        r.quad(trackX + u * 3, boxY + u * 3, boxH - u * 6, boxH - u * 6, rgb(now.r, now.g, now.b, 255));
        String nums = now.r + ", " + now.g + ", " + now.b + "   (click to change)";
        r.text(fit(nums, boxW - boxH - u * 10, false), trackX + boxH + u * 4, cy - th / 2, whiten(col, over ? 0.7 : 0.5, 235), false);
    }

    // wide box where the slider goes, number + unit on the right
    private void drawNumberRow(GuiRenderer r, Item it, Item hover, double cy, double right, double mouseX, double clock, SettingColor col, double u, double th) {
        double boxH = PanelSizing.buttonHeight(th, u), boxW = right - u * 4 - trackX, boxY = cy - boxH / 2;
        double unitW = it.unit.isEmpty() ? 0 : theme.textWidth(it.unit);
        if (editing == it) {
            r.quad(trackX, boxY, boxW, boxH, rgb(col, 55));
            outline(r, trackX, boxY, boxW, boxH, u, rgb(col, 255));
            String shown = typer.text() + ((clock % 1.0) < 0.5 ? "_" : " ");
            r.text(fit(shown, boxW - unitW - u * 16, false), trackX + u * 6, cy - th / 2, whiten(col, 0.8, 255), false);
        } else {
            boolean over = hover == it && mouseX >= trackX;
            r.quad(trackX, boxY, boxW, boxH, rgb(col, over ? 45 : 22));
            outline(r, trackX, boxY, boxW, boxH, u, rgb(col, over ? 230 : 130));
            String num = number(it.current());
            r.text(fit(num, boxW - unitW - u * 16, false), trackX + u * 6, cy - th / 2, whiten(col, 0.55, 255), false);
        }
        if (unitW > 0) r.text(it.unit, trackX + boxW - u * 6 - unitW, cy - th / 2, rgb(col, 150), false);
    }

    private void drawSliderRow(GuiRenderer r, Item it, Item hover, double cy, double right, double valueW, boolean valueHit, double clock,
                               boolean active, boolean enabled, SettingColor col, double u, double th) {
        double k = enabled ? 1 : 0.35;
        double disp = it.current();
        double f = it.hi > it.lo ? Math.max(0, Math.min(1, (disp - it.lo) / (it.hi - it.lo))) : 0;
        double fillW = trackW * f, kx = trackX + fillW;
        r.quad(trackX, cy - u * 2, trackW, u * 4, rgb(col, (int) (42 * k)));
        double[] extra = {6 * u, 4 * u, 2 * u};
        for (int g = 0; g < 3; g++) r.quad(trackX, cy - 2 * u - extra[g], fillW, 4 * u + 2 * extra[g], rgb(col, (int) (GLOW_ALPHA[g] / 2.0 * k)));
        r.quad(trackX, cy - u * 2, fillW, u * 4, rgb(col, (int) (255 * k)));
        r.quad(trackX, cy - u * 0.5, fillW, u, whiten(col, 0.6, (int) (210 * k)));

        double rad = u * 5, sz = active && enabled ? rad + u * 1.5 : rad;
        for (int g = 0; g < 3; g++) {
            double e = (9 - g * 3) * u * (active && enabled ? 1 : 0.6);
            r.quad(kx - sz - e, cy - sz - e, (sz + e) * 2, (sz + e) * 2, rgb(col, (int) (GLOW_ALPHA[g] * k)));
        }
        r.quad(kx - sz - u, cy - sz - u, (sz + u) * 2, (sz + u) * 2, whiten(col, 0.8, (int) (255 * k)));
        r.quad(kx - sz, cy - sz, sz * 2, sz * 2, rgb(col, (int) (255 * k)));

        // click the number to type
        double boxX = right - valueW, boxY = cy - th / 2 - u * 4, boxH = th + u * 8;
        double unitW = it.unit.isEmpty() ? 0 : theme.textWidth(it.unit);
        if (editing == it) {
            r.quad(boxX, boxY, valueW, boxH, rgb(col, 55));
            outline(r, boxX, boxY, valueW, boxH, u, rgb(col, 255));
            String shown = typer.text() + ((clock % 1.0) < 0.5 ? "_" : " ");
            r.text(fit(shown, valueW - unitW - u * 14, false), boxX + u * 5, cy - th / 2, whiten(col, 0.8, 255), false);
        } else if (enabled && valueHit && hover == it && dragging == null) {
            r.quad(boxX, boxY, valueW, boxH, rgb(col, 28));
            outline(r, boxX, boxY, valueW, boxH, u, rgb(col, 140));
        }
        if (editing == it) {
            if (unitW > 0) r.text(it.unit, right - u * 4 - unitW, cy - th / 2, rgb(col, 150), false);
        } else {
            String num = number(disp);
            double ux = right - u * 4 - unitW;
            if (unitW > 0) r.text(it.unit, ux, cy - th / 2, rgb(col, (int) (150 * k)), false);
            r.text(num, ux - (unitW > 0 ? u * 4 : 0) - theme.textWidth(num), cy - th / 2, whiten(col, 0.55, (int) (255 * k)), false);
        }
    }

    // switch tile: click flips. slider: drag bottom edge, click number to type
    // choice: click cycles
    private void renderTiles(GuiRenderer r, List<Item> rows, double top, double left, double right, double mouseX, double mouseY,
                             boolean overReset, boolean overKey, boolean overSwitch, SettingColor primary, SettingColor secondary,
                             double u, double th, long nowNanos, double clock) {
        List<Item> tiles = new ArrayList<>();
        for (Item it : rows) if (it.kind != Item.Kind.DIVIDER) tiles.add(it);
        int cols = this.cols;
        double gap = tileGap(u), tH = tileHeight(u, th), tw = (right - left - (cols - 1) * gap) / cols;

        boolean down = ClickGuard.leftDown();
        boolean inside = mouseX >= x && mouseX <= x + width && mouseY >= y && mouseY <= y + boxH();
        int hoverI = -1;
        for (int i = 0; i < tiles.size(); i++) {
            int row = i / cols;
            double tx = left + (i % cols) * (tw + gap), ty = top + row * (tH + gap);
            if (mouseX >= tx && mouseX <= tx + tw && mouseY >= ty && mouseY <= ty + tH) hoverI = i;
        }
        Item hover = hoverI >= 0 ? tiles.get(hoverI) : null;
        int hoverRow = hoverI / cols;
        double hx = hoverI >= 0 ? left + (hoverI % cols) * (tw + gap) : 0, hy = hoverI >= 0 ? top + hoverRow * (tH + gap) : 0;
        boolean cmp = compact();
        double textOff = tw / 2;
        boolean barZone = hover != null && hasSlider(hover) && mouseY >= hy + tH - (cmp ? u * 11 : u * 19);
        // number is centred under the name so its click box is too
        boolean valueHit = hover != null && hasSlider(hover) && !barZone && mouseY >= hy + tH - (cmp ? u * 13 : u * 27.5) - th
            && Math.abs(mouseX - (hx + textOff)) <= valueBoxWidth(hover, tw, u) / 2;
        // slider-only tile drags anywhere but the number
        // switch tiles only drag on the bottom bar
        boolean sliderZone = barZone || (hover != null && hover.kind == Item.Kind.SLIDER && !valueHit);

        if (down && !wasDown) {
            if (editing != null && !(valueHit && hover == editing)) commitEdit();
            // same as above, click elsewhere cancels the key wait
            if (ownsListening() && (!inside || !overKey)) listening = null;
            if (inside) {
                ClickGuard.handled();
                if (overReset) {
                    pressReset();
                } else if (overKeyReset) {
                    resetKey(p.keybind);
                } else if (overKey) {
                    toggleListen(p.keybind);
                } else if (overSwitch) {
                    p.master.set(!p.master.get());
                } else if (hover != null) {
                    boolean enabled = enabled(hover);
                    if (hover.kind == Item.Kind.CHOICE) hover.nextChoice();
                    else if (hover.kind == Item.Kind.TOGGLE) hover.toggle.set(!hover.toggle.get());
                    else if (hover.kind == Item.Kind.COLOR) MeteorClient.mc.gui.setScreen(new ColorSettingScreen(theme, hover.color));
                    else if (valueHit && enabled) startEdit(hover);
                    else if (sliderZone && enabled) dragging = hover;
                    else if (hover.kind == Item.Kind.TOGGLE_SLIDER) hover.toggle.set(!hover.toggle.get());
                }
            }
        }
        if (!down) dragging = null;
        wasDown = down;
        if (dragging != null) {
            int di = tiles.indexOf(dragging);
            if (di >= 0) {
                trackX = left + (di % cols) * (tw + gap) + u * 10;
                trackW = tw - u * 20;
                drag(dragging, mouseX);
            }
        }
        if (editing != null && typer.poll(nowNanos)) commitEdit();

        PanelCanvas cv = new PanelCanvas(r, theme, clock, 0, primary, secondary, 1);
        for (int i = 0; i < tiles.size(); i++) {
            Item it = tiles.get(i);
            int row = i / cols;
            double tx = left + (i % cols) * (tw + gap), ty = top + row * (tH + gap), cx = tx + textOff;
            SettingColor col = PanelCanvas.resolve(it.accent, primary, secondary);
            boolean isOn = switch (it.kind) {
                case TOGGLE, TOGGLE_SLIDER -> it.toggle.get();
                case SLIDER -> it.current() > it.lo + 1e-9;
                case CHOICE -> !choiceIsOff(it);
                default -> true;
            };
            boolean enabled = enabled(it);
            boolean active = dragging == it || (dragging == null && hover == it);

            // body: dark, glow when on. everything centred
            r.quad(tx, ty, tw, tH, rgb(col, isOn ? 30 : active ? 18 : 10));
            outline(r, tx, ty, tw, tH, u, rgb(col, isOn ? (active ? 255 : 200) : (active ? 170 : 90)));

            // picture + name centred, value always at the bottom
            List<String> nm = tileName(it.label, tw - u * 16);
            double ipT = it.iconDraw != null ? iconPx(u) : 0;
            double base = ty + u * 7 + (nameLines - nm.size()) * (th + u * 2) / 2 + (iconPx(u) - ipT) / 2;
            double nameY = base + ipT;
            if (cmp) {
                // compact: smaller picture, name/value/bar close under it
                nameY = ty + u * 22 + (nameLines - nm.size()) * (th + u * 2) / 2;
                if (it.iconDraw != null)
                    it.iconDraw.draw(cv, cx, ty + u * 12, u * 18, col, isOn ? (enabled ? 1 : 0.35) : 0.4, isOn && enabled && active ? clock : 0.8);
            } else if (it.iconDraw != null)
                it.iconDraw.draw(cv, cx, base + ipT / 2, ipT - u * 2, col, isOn ? (enabled ? 1 : 0.35) : 0.4, isOn && enabled && active ? clock : 0.8);
            for (int l = 0; l < nm.size(); l++)
                centered(r, nm.get(l), cx, nameY + l * (th + u * 2), whiten(col, 0.5, isOn ? 255 : 170));
            double trX = tx + u * 10, trW = tw - u * 20, barY = ty + tH - (cmp ? u * 6 : u * 10.5);
            double r2 = cmp ? barY - u * 5 - th : ty + tH - u * 24.5 - th;   // value line stays at the bottom above the bar
            boolean sliderOff = it.kind == Item.Kind.TOGGLE_SLIDER && !it.toggle.get();
            if (it.kind == Item.Kind.CHOICE) {
                centered(r, isOn ? fit(it.choiceText(), tw - u * 16, false) : "OFF", cx, r2, isOn ? whiten(col, 0.6, 255) : rgb(col, 120));
            } else if (it.kind == Item.Kind.COLOR) {
                // colour tile shows the colour instead of ON/OFF, click opens the picker
                SettingColor sc = it.color.get();
                double swW = u * 30, swH = th + u * 2;
                r.quad(cx - swW / 2, r2 - u, swW, swH, new Color(sc.r, sc.g, sc.b, 255));
                outline(r, cx - swW / 2, r2 - u, swW, swH, u, whiten(col, 0.5, active ? 255 : 190));
            } else if (!hasSlider(it) || sliderOff) {
                centered(r, isOn ? "ON" : "OFF", cx, r2, isOn ? whiten(col, 0.4, 255) : rgb(col, 120));
            }

            if (hasSlider(it)) {
                double k = enabled ? 1 : 0.35;
                double unitW = it.unit.isEmpty() ? 0 : theme.textWidth(it.unit);
                double unitGroup = unitW > 0 ? u * 4 + unitW : 0;
                double boxW = valueBoxWidth(it, tw, u), boxX = cx - boxW / 2, boxH = th + u * 4, boxY = r2 - u * 2;
                if (editing == it) {
                    r.quad(boxX, boxY, boxW, boxH, rgb(col, 55));
                    outline(r, boxX, boxY, boxW, boxH, u, rgb(col, 255));
                    String shown = fit(typer.text() + ((clock % 1.0) < 0.5 ? "_" : " "), boxW - unitW - u * 16, false);
                    double groupW = theme.textWidth(shown) + unitGroup, gx = cx - groupW / 2;
                    r.text(shown, gx, r2, whiten(col, 0.8, 255), false);
                    if (unitW > 0) r.text(it.unit, gx + groupW - unitW, r2, rgb(col, 150), false);
                } else if (!sliderOff) {
                    if (enabled && valueHit && hover == it && dragging == null) {
                        r.quad(boxX, boxY, boxW, boxH, rgb(col, 28));
                        outline(r, boxX, boxY, boxW, boxH, u, rgb(col, 140));
                    }
                    String num = number(it.current());
                    double numW = theme.textWidth(num), groupW = numW + unitGroup, gx = cx - groupW / 2;
                    r.text(num, gx, r2, whiten(col, 0.55, (int) (255 * k)), false);
                    if (unitW > 0) r.text(it.unit, gx + groupW - unitW, r2, rgb(col, (int) (150 * k)), false);
                }
                // track along the bottom
                double f = it.hi > it.lo ? Math.max(0, Math.min(1, (it.current() - it.lo) / (it.hi - it.lo))) : 0;
                double fillW = trW * f, kx = trX + fillW;
                r.quad(trX, barY - u * 1.5, trW, u * 3, rgb(col, (int) (42 * k)));
                double[] extra = {4 * u, 2.5 * u, 1.2 * u};
                for (int g = 0; g < 3; g++) r.quad(trX, barY - 1.5 * u - extra[g], fillW, 3 * u + 2 * extra[g], rgb(col, (int) (GLOW_ALPHA[g] / 2.0 * k)));
                r.quad(trX, barY - u * 1.5, fillW, u * 3, rgb(col, (int) (255 * k)));
                double sz = active && enabled && (sliderZone || dragging == it) ? u * 5 : u * 4;
                for (int g = 0; g < 3; g++) {
                    double e = (6 - g * 2) * u;
                    r.quad(kx - sz - e, barY - sz - e, (sz + e) * 2, (sz + e) * 2, rgb(col, (int) (GLOW_ALPHA[g] * k)));
                }
                r.quad(kx - sz - u, barY - sz - u, (sz + u) * 2, (sz + u) * 2, whiten(col, 0.8, (int) (255 * k)));
                r.quad(kx - sz, barY - sz, sz * 2, sz * 2, rgb(col, (int) (255 * k)));
            } else if (it.kind == Item.Kind.CHOICE) {
                // choice tile: one segment per choice along the bottom, current one lit
                Enum<?>[] all = it.choice.get().getDeclaringClass().getEnumConstants();
                int n = all.length, cur = it.choice.get().ordinal();
                if (n > 1 && n <= 8) {
                    double sg = u * 3, segW = (trW - (n - 1) * sg) / n;
                    for (int j = 0; j < n; j++) {
                        double sx = trX + j * (segW + sg);
                        r.quad(sx, barY - u * 1.5, segW, u * 3, rgb(col, j == cur ? (isOn ? 255 : 90) : 40));
                        if (j == cur && isOn) for (int g = 0; g < 3; g++) {
                            double e = (4 - g) * u;
                            r.quad(sx, barY - 1.5 * u - e, segW, 3 * u + 2 * e, rgb(col, GLOW_ALPHA[g] / 2));
                        }
                    }
                } else {
                    r.quad(trX, barY - u * 1.5, trW, u * 3, rgb(col, 255));
                }
            } else {
                // switch tile: power bar along the bottom, fills when on
                r.quad(trX, barY - u * 1.5, trW, u * 3, rgb(col, isOn ? 255 : 40));
                if (isOn) for (int g = 0; g < 3; g++) {
                    double e = (4 - g) * u;
                    r.quad(trX, barY - 1.5 * u - e, trW, 3 * u + 2 * e, rgb(col, GLOW_ALPHA[g] / 2));
                }
            }
        }

        String info;
        if (ownsListening()) {
            info = KEY_HELP;
        } else if (editing != null) {
            info = editing.unit.isEmpty() ? "Type a number, then press Enter" : "Type a number in " + editing.unit + ", then press Enter";
        } else if (valueHit && enabled(hover) && dragging == null) {
            info = "Click the number to type your own";
        } else if (headerHelp(overSwitch, overReset, overKey, overKeyReset) != null) {
            info = headerHelp(overSwitch, overReset, overKey, overKeyReset);
        } else if (hover != null) {
            // how to use it first (click/drag/type), then what it does
            info = tilePrefix(hover, sliderZone && enabled(hover)) + (hover.hint != null ? hover.hint
                : hover.kind == Item.Kind.CHOICE ? hover.choice.description
                : hover.kind == Item.Kind.COLOR ? hover.color.description
                : hover.kind == Item.Kind.SLIDER || (hover.kind == Item.Kind.TOGGLE_SLIDER && sliderZone) ? hover.value.description
                : hover.toggle.description);
        } else {
            info = p.description;
        }
        boolean emphasised = hover != null || editing != null || ownsListening() || headerHelp(overSwitch, overReset, overKey, overKeyReset) != null;
        drawDescription(r, info, emphasised, left, right, u, th, primary);
    }

    // help text under the title

    private static final String KEY_HELP = "Press a key to bind it (middle or right mouse button work too). Backspace clears it. Click anywhere else to cancel";

    // help under the title (panel or hovered row), room reserved for longest
    private void drawDescription(GuiRenderer r, String info, boolean emphasised, double left, double right, double u, double th, SettingColor primary) {
        if (info == null || info.isEmpty()) return;
        double top = y + u * PAD + headerBase(u, th, theme.textHeight(true)) + u * 3;
        Color col = whiten(primary, emphasised ? 0.6 : 0.4, 230);
        List<String> lines = wrap(info, right - left, helpLines);
        for (int i = 0; i < lines.size(); i++) r.text(lines.get(i), left, top + i * (th + u * 2), col, false);
    }

    // how-to-use prefix for a tile's help
    private static String tilePrefix(Item it, boolean onSlider) {
        return switch (it.kind) {
            case TOGGLE -> "Click to switch on or off. ";
            case TOGGLE_SLIDER -> onSlider ? "Drag to change it. " : "Click to switch on or off. ";
            case SLIDER -> "Drag to change it. ";
            case CHOICE -> "Click to go to the next option. ";
            case COLOR -> "Click to pick a colour. ";
            default -> "";
        };
    }

    // keybind setting

    private boolean ownsListening() {
        if (listening == null) return false;
        if (p.keybind == listening) return true;
        for (Item it : p.items) if (it.keybind == listening) return true;
        return false;
    }

    // reset key to default, stop waiting if it was the one waiting
    private void resetKey(Setting<Keybind> keybind) {
        if (listening == keybind) listening = null;
        keybind.reset();
    }

    private void toggleListen(Setting<Keybind> keybind) {
        if (listening == keybind) {
            listening = null;
            return;
        }
        listening = keybind;
        // held keys don't count, only a fresh press
        for (int k : KEY_CODES) KEYS_WAS.put(k, InputConstants.isKeyDown(k));
        midWas = MeteorClient.mc.mouseHandler.isMiddlePressed();
        rightWas = MeteorClient.mc.mouseHandler.isRightPressed();
    }

    // takes the next key (or middle/right mouse) while waiting. Backspace/Delete clears
    private void pollKeybind() {
        if (!ownsListening()) return;
        for (int k : KEY_CODES) {
            boolean down = InputConstants.isKeyDown(k);
            boolean was = KEYS_WAS.getOrDefault(k, false);
            KEYS_WAS.put(k, down);
            if (down && !was) {
                boolean clear = k == InputConstants.KEY_BACKSPACE || k == InputConstants.KEY_DELETE;
                listening.set(clear ? Keybind.none() : Keybind.fromKey(k));
                listening = null;
                return;
            }
        }
        boolean mid = MeteorClient.mc.mouseHandler.isMiddlePressed(), right = MeteorClient.mc.mouseHandler.isRightPressed();
        boolean pressedMid = mid && !midWas, pressedRight = right && !rightWas;
        midWas = mid;
        rightWas = right;
        if (pressedMid || pressedRight) {
            listening.set(Keybind.fromButton(pressedMid ? InputConstants.MOUSE_BUTTON_MIDDLE : InputConstants.MOUSE_BUTTON_RIGHT));
            listening = null;
        }
    }

    private static boolean hasSlider(Item it) {
        return it.kind == Item.Kind.SLIDER || it.kind == Item.Kind.TOGGLE_SLIDER || it.kind == Item.Kind.ENTITY_LIST;
    }

    // greyed out and undraggable when its own switch is off
    private static boolean enabled(Item it) {
        if (it.kind == Item.Kind.ENTITY_LIST) return !it.list.get().isEmpty();   // nothing to measure until an entity is picked
        return it.kind != Item.Kind.TOGGLE_SLIDER || it.toggle.get();
    }

    private String hintFor(Item it, double mouseX) {
        if (it.hint != null) return it.hint;
        if (it.kind == Item.Kind.TOGGLE) return it.toggle.description;
        if (it.kind == Item.Kind.CHOICE) return it.choice.description;
        if (it.kind == Item.Kind.BUTTON) return it.button.description;
        if (it.kind == Item.Kind.COLOR) return it.color.description;
        if (it.kind == Item.Kind.KEYBIND) return mouseX >= rowIconX(theme.scale(1)) ? "Puts this key back to its default" : it.keybind.description;
        if (it.kind == Item.Kind.TOGGLE_SLIDER && mouseX < trackX) return it.toggle.description;
        if (it.kind == Item.Kind.ENTITY_LIST && mouseX < trackX) return it.list.description;
        return it.value.description;
    }

    private void startEdit(Item it) {
        editing = it;
        typer.begin(number(it.current()));
    }

    // apply typed number, junk is dropped
    private void commitEdit() {
        Item it = editing;
        editing = null;
        double typed;
        try {
            typed = Double.parseDouble(typer.text());
        } catch (NumberFormatException e) {
            return;
        }
        // slider can be typed past its end, number box has a real range
        it.apply(round(it.kind == Item.Kind.NUMBER ? Math.max(it.lo, Math.min(it.hi, typed)) : Math.max(it.lo, typed)));
    }

    private void drag(Item it, double mouseX) {
        boolean fine = InputConstants.isKeyDown(InputConstants.KEY_LSHIFT) || InputConstants.isKeyDown(InputConstants.KEY_RSHIFT);
        double norm = Math.max(0, Math.min(1, (mouseX - trackX) / trackW));
        double v = it.lo + norm * (it.hi - it.lo);
        double step = fine ? Math.max(0.01, it.step / 10) : it.step;
        v = Math.round(v / step) * step;
        it.apply(round(Math.max(it.lo, Math.min(it.hi, v))));
    }

    private static double round(double v) {
        return Math.round(v * 10000) / 10000.0;
    }

    // 10 not 10.000
    private static String number(double v) {
        String s = String.format(Locale.ROOT, "%.3f", v);
        s = s.replaceAll("0+$", "");
        return s.endsWith(".") ? s.substring(0, s.length() - 1) : s;
    }

    // drawing helpers

    // shorten with '..' until it fits
    private String fit(String text, double maxWidth, boolean title) {
        if (theme.textWidth(text, text.length(), title) <= maxWidth) return text;
        String cut = text;
        while (cut.length() > 1 && theme.textWidth(cut + "..", cut.length() + 2, title) > maxWidth) cut = cut.substring(0, cut.length() - 1);
        // not even a letter + dots fit, draw nothing
        String out = cut + "..";
        return theme.textWidth(out, out.length(), title) <= maxWidth ? out : "";
    }

    // wrap at spaces into max lines, last gets '..' if still too long
    private List<String> wrap(String text, double maxWidth, int maxLines) {
        List<String> lines = new ArrayList<>();
        String rest = text == null ? "" : text.trim();
        while (!rest.isEmpty() && lines.size() < maxLines) {
            if (lines.size() == maxLines - 1 || theme.textWidth(rest, rest.length(), false) <= maxWidth) {
                lines.add(fit(rest, maxWidth, false));
                break;
            }
            int cut = rest.length();
            while (cut > 1 && theme.textWidth(rest.substring(0, cut), cut, false) > maxWidth) cut--;
            int space = rest.lastIndexOf(' ', cut);
            if (space > 0) cut = space;
            lines.add(rest.substring(0, cut).trim());
            rest = rest.substring(cut).trim();
        }
        return lines;
    }

    // a choice currently 'Off' acts like a switch that is off
    private static boolean choiceIsOff(Item it) {
        return it.choice.get().name().equals("Off");
    }

    // text centred on cx, top at y
    private void centered(GuiRenderer r, String text, double cx, double y, Color c) {
        r.text(text, cx - theme.textWidth(text) / 2, y, c, false);
    }

    // box around a tile's number, wide enough for the biggest it can show
    private double valueBoxWidth(Item it, double tw, double u) {
        double unitW = it.unit.isEmpty() ? 0 : theme.textWidth(it.unit);
        return Math.min(tw - u * 12, theme.textWidth("0000.00") + (unitW > 0 ? unitW + u * 4 : 0) + u * 16);
    }

    private void button(GuiRenderer r, String label, double bx, double by, double bw, double bh, boolean hover, SettingColor col, double u) {
        r.quad(bx, by, bw, bh, rgb(col, hover ? 70 : 28));
        outline(r, bx, by, bw, bh, u, rgb(col, hover ? 255 : 150));
        // centred both ways
        centered(r, label, bx + bw / 2, by + (bh - theme.textHeight()) / 2, hover ? whiten(col, 0.5, 255) : rgb(col, 230));
    }

    // keybind button: key name in the middle, reset icon box at the right end
    private void keyButton(GuiRenderer r, String label, double bx, double by, double bw, double bh, double iconW,
                           boolean hoverText, boolean hoverIcon, SettingColor col, double u) {
        boolean hov = hoverText || hoverIcon;
        r.quad(bx, by, bw, bh, rgb(col, hov ? 70 : 28));
        outline(r, bx, by, bw, bh, u, rgb(col, hov ? 255 : 150));
        double textW = bw - iconW;
        centered(r, label, bx + textW / 2, by + (bh - theme.textHeight()) / 2, hoverText ? whiten(col, 0.5, 255) : rgb(col, 230));
        // icon box split off by a thin line, lit on hover
        r.quad(bx + textW, by + u * 3, u, bh - u * 6, rgb(col, 110));
        if (hoverIcon) r.quad(bx + textW + u, by + u, iconW - u * 2, bh - u * 2, rgb(col, 55));
        double clock = System.nanoTime() / 1.0e9;
        PanelCanvas cv = new PanelCanvas(r, theme, clock, 0, col, col, 1);
        RESET_ICON.draw(cv, bx + textW + iconW / 2, by + bh / 2, Math.min(iconW, bh) - u * 2, col, hoverIcon ? 1 : 0.65, hoverIcon ? clock : 0.8);
    }

    // on/off switch: glowing slot, square left = off, right = on
    private void drawSwitch(GuiRenderer r, double sx, double cy, double w, double h, boolean on, SettingColor col, boolean hover, double u) {
        double top = cy - h / 2;
        r.quad(sx, top, w, h, rgb(col, on ? 80 : 24));
        outline(r, sx, top, w, h, u, rgb(col, on ? 230 : hover ? 160 : 100));
        double kn = h - u * 6, kx = on ? sx + w - kn - u * 3 : sx + u * 3;
        if (on) for (int g = 0; g < 3; g++) {
            double e = (6 - g * 2) * u;
            r.quad(kx - e, cy - kn / 2 - e, kn + 2 * e, kn + 2 * e, rgb(col, GLOW_ALPHA[g]));
        }
        r.quad(kx, cy - kn / 2, kn, kn, on ? whiten(col, 0.7, 255) : rgb(col, hover ? 190 : 130));
    }

    private void drawCheck(GuiRenderer r, double bx, double cy, double size, boolean on, SettingColor col, double u) {
        double top = cy - size / 2;
        outline(r, bx, top, size, size, u, rgb(col, on ? 230 : 110));
        if (on) {
            r.quad(bx - u, top - u, size + 2 * u, size + 2 * u, rgb(col, 30));
            r.quad(bx + u * 2.5, top + u * 2.5, size - u * 5, size - u * 5, whiten(col, 0.7, 255));
        }
    }

    private void outline(GuiRenderer r, double ox, double oy, double w, double h, double t, Color c) {
        // whole pixel borders, a fractional gui scale otherwise gives uneven or missing lines
        t = Math.max(1, Math.round(t));
        r.quad(ox, oy, w, t, c);
        r.quad(ox, oy + h - t, w, t, c);
        r.quad(ox, oy, t, h, c);
        r.quad(ox + w - t, oy, t, h, c);
    }

    private static int mix(int from, double t) {
        return (int) Math.round(from + (255 - from) * t);
    }

    // new Color each time, renderer may keep text colours till frame end
    private static Color rgb(int r, int g, int b, int a) {
        return new Color(r, g, b, a);
    }

    private static Color rgb(SettingColor c, int a) {
        return new Color(c.r, c.g, c.b, Math.max(0, Math.min(255, a)));
    }

    private static Color whiten(SettingColor c, double amount, int a) {
        return new Color(mix(c.r, amount), mix(c.g, amount), mix(c.b, amount), Math.max(0, Math.min(255, a)));
    }
}
