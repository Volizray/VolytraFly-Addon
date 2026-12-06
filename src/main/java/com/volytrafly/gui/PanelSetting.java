package com.volytrafly.gui;

import com.volytrafly.autonav.ButtonSetting;
import meteordevelopment.meteorclient.settings.IVisible;
import meteordevelopment.meteorclient.settings.Setting;
import meteordevelopment.meteorclient.utils.misc.Keybind;
import meteordevelopment.meteorclient.utils.render.color.SettingColor;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.entity.EntityType;

import java.util.List;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

/** one switch + setting rows. stores nothing, real settings are just hidden */
public class PanelSetting extends Setting<Boolean> {
    public final String heading;
    // null for a plain box with no switch of its own
    public final Setting<Boolean> master;
    public final List<Item> items;
    public final Supplier<SettingColor> primary, secondary;
    public Preview preview;
    public double previewHeight;
    // tile columns, 0 = normal rows
    public int tiles;
    // tiles only: picture left of name/value, tiles about half as tall
    public boolean compact;
    // switch lives elsewhere (mode buttons), panel always shows its settings
    public boolean external;
    // keybind for this feature, button left of Reset, null for none
    public Setting<Keybind> keybind;
    // panels that take turns in one spot (mode panels), all drawn as tall as the tallest
    public List<PanelSetting> heightGroup = List.of();

    // panel whose picture this one must match in size, or null
    public PanelSetting previewTwin;

    // same picture box as the other panel, however many rows each has
    public void previewSizeOf(PanelSetting other) {
        this.previewTwin = other;
    }

    // short notes for the 'How it works' card when the panel is taller than its content
    public List<String> notes = List.of();

    public PanelSetting notes(String... lines) {
        this.notes = List.of(lines);
        return this;
    }

    // common height, see PanelWidget. call once after all are created
    public static void sameHeight(PanelSetting... panels) {
        List<PanelSetting> group = List.of(panels);
        for (PanelSetting panel : panels) panel.heightGroup = group;
    }

    // animated picture above the rows, draws inside the box (gui units)
    public interface Preview {
        void draw(PanelCanvas canvas, double x, double y, double w, double h);

        // px height this needs, 0 = use the height it was added with
        default double height(double u, double th) {
            return 0;
        }

        // same, for a picture w px wide. pictures that move their captions under the drawing when narrow override this
        default double height(double u, double th, double w) {
            return height(u, th);
        }

        // below this width (px) captions go under the drawing, 0 = never
        default double minWidth(double u, double th) {
            return 0;
        }
    }

    // tile icon at cx,cy, size s. k = dim (1 = full), t = anim clock
    public interface Icon {
        void draw(PanelCanvas canvas, double cx, double cy, double s, SettingColor color, double k, double t);
    }

    // hides own switch, something else flips the master setting
    public PanelSetting external() {
        this.external = true;
        return this;
    }

    // keybind button in the title row, left of Reset
    public PanelSetting keybind(Setting<Keybind> keybind) {
        this.keybind = keybind;
        return this;
    }

    // compact tiles: picture left, name/value right
    public PanelSetting compact() {
        this.compact = true;
        return this;
    }

    // grid of tiles instead of a tall list
    public PanelSetting tiles(int columns) {
        this.tiles = columns;
        return this;
    }

    public PanelSetting preview(Preview preview, double height) {
        this.preview = preview;
        this.previewHeight = height;
        return this;
    }

    public PanelSetting(String name, String description, String heading, Setting<Boolean> master, List<Item> items,
                        Supplier<SettingColor> primary, Supplier<SettingColor> secondary, IVisible visible) {
        super(name, description, false, null, null, visible);
        this.heading = heading;
        this.master = master;
        this.items = items;
        this.primary = primary;
        this.secondary = secondary;
    }

    // plain box, no switch no picture
    public PanelSetting(String name, String description, String heading, List<Item> items,
                        Supplier<SettingColor> primary, Supplier<SettingColor> secondary, IVisible visible) {
        this(name, description, heading, null, items, primary, secondary, visible);
    }

    // a box with no switch is always on
    public boolean isOn() {
        return master == null || external || master.get();
    }

    public static class Item {
        public enum Kind { SLIDER, TOGGLE, TOGGLE_SLIDER, ENTITY_LIST, CHOICE, DIVIDER, NUMBER, BUTTON, COLOR, KEYBIND }

        public final Kind kind;
        public final String label;
        public Setting<Boolean> toggle;
        public Setting<? extends Number> value;
        public Setting<Set<EntityType<?>>> list;
        public Setting<? extends Enum<?>> choice;
        public ButtonSetting button;
        public Setting<SettingColor> color;
        public Setting<Keybind> keybind;
        public double lo, hi, step = 1;
        public String unit = "";
        public String hint;
        public BooleanSupplier shown = () -> true;
        public boolean indent;
        public PanelCanvas.Accent accent;
        public Icon iconDraw;

        private Item(Kind kind, String label) {
            this.kind = kind;
            this.label = label;
        }

        // thin labelled divider
        public static Item divider(String label) {
            return new Item(Kind.DIVIDER, label);
        }

        public static Item toggle(String label, Setting<Boolean> toggle) {
            Item it = new Item(Kind.TOGGLE, label);
            it.toggle = toggle;
            return it;
        }

        // button for an enum, click for the next value
        public static Item choice(String label, Setting<? extends Enum<?>> choice) {
            Item it = new Item(Kind.CHOICE, label);
            it.choice = choice;
            return it;
        }

        // WaitForGround -> Wait For Ground
        public String choiceText() {
            return choice.get().name().replaceAll("(?<=[a-z])(?=[A-Z])", " ");
        }

        // next choice, wraps to the first
        @SuppressWarnings({"unchecked", "rawtypes"})
        public void nextChoice() {
            Enum<?>[] all = choice.get().getDeclaringClass().getEnumConstants();
            ((Setting) choice).set(all[(choice.get().ordinal() + 1) % all.length]);
        }

        // whole number box (negatives ok), click and type, no slider
        public static Item number(String label, Setting<Integer> value, int lo, int hi, String unit) {
            Item it = new Item(Kind.NUMBER, label);
            it.setRange(value, lo, hi, 1, unit);
            return it;
        }

        // runs the button setting's action; action is filled in later so it's read at click time
        public static Item button(String label, ButtonSetting button) {
            Item it = new Item(Kind.BUTTON, label);
            it.button = button;
            return it;
        }

        // keybind button, click then press a key (list panels only)
        public static Item keybind(String label, Setting<Keybind> keybind) {
            Item it = new Item(Kind.KEYBIND, label);
            it.keybind = keybind;
            return it;
        }

        // colour swatch, opens Meteor's picker
        public static Item color(String label, Setting<SettingColor> color) {
            Item it = new Item(Kind.COLOR, label);
            it.color = color;
            return it;
        }

        public static Item slider(String label, Setting<Double> value, double lo, double hi, double step, String unit) {
            Item it = new Item(Kind.SLIDER, label);
            it.setRange(value, lo, hi, step, unit);
            return it;
        }

        // switch + slider on one row, slider greys out while the switch is off
        public static Item toggleSlider(String label, Setting<Boolean> toggle, Setting<? extends Number> value,
                                        double lo, double hi, double step, String unit) {
            Item it = new Item(Kind.TOGGLE_SLIDER, label);
            it.toggle = toggle;
            it.setRange(value, lo, hi, step, unit);
            return it;
        }

        // entity picker with a distance slider (greyed while the list is empty)
        public static Item entities(String label, Setting<Set<EntityType<?>>> list, Setting<Double> value,
                                    double lo, double hi, double step, String unit) {
            Item it = new Item(Kind.ENTITY_LIST, label);
            it.list = list;
            it.setRange(value, lo, hi, step, unit);
            return it;
        }

        // speed slider, blocks per tick like the setting
        public static Item speed(String label, Setting<Double> value, double lo, double hi) {
            return slider(label, value, lo, hi, 0.05, "blocks/tick");
        }

        // whole number slider (chunks, counts), snaps
        public static Item intSlider(String label, Setting<Integer> value, int lo, int hi, String unit) {
            Item it = new Item(Kind.SLIDER, label);
            it.setRange(value, lo, hi, 1, unit);
            return it;
        }

        // slider value as a number, int or double setting
        public double current() {
            return value.get().doubleValue();
        }

        // sets the slider value, rounds for int settings
        @SuppressWarnings("unchecked")
        public void apply(double v) {
            if (value.get() instanceof Integer) ((Setting<Integer>) value).set((int) Math.round(v));
            else ((Setting<Double>) value).set(v);
        }

        private void setRange(Setting<? extends Number> value, double lo, double hi, double step, String unit) {
            this.value = value;
            this.lo = lo;
            this.hi = hi;
            this.step = step;
            this.unit = unit;
        }

        // hover text beside the title, defaults to the setting's own description
        public Item hint(String hint) {
            this.hint = hint;
            return this;
        }

        // only show this row while cond holds
        public Item when(BooleanSupplier shown) {
            this.shown = shown;
            return this;
        }

        // colour for the slider/switch, matches the preview
        public Item accent(PanelCanvas.Accent accent) {
            this.accent = accent;
            return this;
        }

        // tile picture at the top (tile panels only)
        public Item icon(Icon icon) {
            this.iconDraw = icon;
            return this;
        }

        // indent the label, for rows that belong to the one above
        public Item indent() {
            this.indent = true;
            return this;
        }
    }

    @Override
    public Boolean parseImpl(String str) {
        return false;
    }

    @Override
    public boolean isValueValid(Boolean value) {
        return true;
    }

    @Override
    public CompoundTag save(CompoundTag tag) {
        return tag;
    }

    @Override
    public Boolean load(CompoundTag tag) {
        return false;
    }
}
