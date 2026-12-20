package ekuzo.crazyworldprogression.client;

import ekuzo.crazyworldprogression.client.style.PanelStyle;
import ekuzo.crazyworldprogression.client.style.UiText;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * The coordinate guide, a tab of the menu. On the left a place to go to: a name and X, Y, Z (or "Here" for where the
 * player stands), to guide to now or to save. On the right the places this player saved in this world, each to guide
 * to, share in chat (other players see its name as a link, see {@link CoordinateLinks}) or delete; clicking one loads it
 * on the left, where it can be renamed or moved and saved again. Everything stays on this computer
 * ({@link SavedWaypoints}).
 */
public final class WaypointScreen extends MenuScreen {
    private static final String KEY = "screen.crazy-world-progression.waypoint.";
    private static final int FORM_WIDTH = 200, ROW = 26;
    private EditBox nameBox, xBox, yBox, zBox;
    private String draftName = "", draftX, draftY, draftZ;
    /** The saved place loaded on the left (its index), or -1 for a new one. */
    private int selected = -1;
    private int listScroll;
    private Component status = Component.empty();
    private boolean statusBad;

    public WaypointScreen(Screen parent) {
        super(Component.translatable(KEY + "title"), parent);
        WaypointClient.Waypoint current = WaypointClient.active();
        draftX = current == null ? "" : number(current.x());
        draftY = current == null ? "" : number(current.y());
        draftZ = current == null ? "" : number(current.z());
    }

    @Override
    protected String tabId() { return "waypoints"; }

    private static String number(double value) {
        return value == Math.rint(value) ? Long.toString((long) value) : String.format(Locale.ROOT, "%.1f", value);
    }

    private void keepDrafts() {
        if (nameBox != null) draftName = nameBox.getValue();
        if (xBox != null) draftX = xBox.getValue();
        if (yBox != null) draftY = yBox.getValue();
        if (zBox != null) draftZ = zBox.getValue();
    }

    @Override
    protected void init() {
        nameBox = xBox = yBox = zBox = null;
        if (beginWindow()) return;
        PanelStyle style = PanelStyle.get();
        int left = menuLeft(), top = menuTop(), x = left + 12, y = top + 10;
        int formWidth = Math.min(FORM_WIDTH, menuWidth() / 2 - 20);

        // The active goal.
        WaypointClient.Waypoint active = WaypointClient.active();
        text(Component.translatable(KEY + "active"), x, y, formWidth, style.heading());
        y += 12;
        text(active == null ? Component.translatable(KEY + "none") : Component.literal(WaypointClient.coordinates(active)),
                x, y, formWidth - 64, active == null ? style.muted() : style.accent());
        Button stop = addRenderableWidget(Button.builder(Component.translatable(KEY + "stop.short"), ignored -> {
            WaypointClient.clear();
            keepDrafts();
            rebuildWidgets();
        }).bounds(x + formWidth - 60, y - 5, 60, 16).build());
        stop.active = active != null;
        y += 20;

        // The form.
        text(Component.translatable(selected < 0 ? KEY + "new" : KEY + "edit"), x, y, formWidth, style.heading());
        y += 12;
        nameBox = new EditBox(font, x, y, formWidth, 18, Component.translatable(KEY + "name"));
        nameBox.setMaxLength(SavedWaypoints.NAME_LENGTH);
        nameBox.setHint(Component.translatable(KEY + "name"));
        nameBox.setValue(draftName);
        addRenderableWidget(nameBox);
        y += 22;
        int boxWidth = (formWidth - 8) / 3;
        xBox = box(x, y, boxWidth, "X", draftX);
        yBox = box(x + boxWidth + 4, y, boxWidth, "Y", draftY);
        zBox = box(x + (boxWidth + 4) * 2, y, formWidth - (boxWidth + 4) * 2, "Z", draftZ);
        y += 22;
        addRenderableWidget(Button.builder(Component.translatable(KEY + "here"), ignored -> here())
                .bounds(x, y, formWidth, 18).tooltip(Tooltip.create(Component.translatable(KEY + "here.tooltip"))).build());
        y += 22;
        int half = (formWidth - 4) / 2;
        addRenderableWidget(PanelStyle.primary(Button.builder(Component.translatable(KEY + "start"), ignored -> start())
                .bounds(x, y, half, 20).build()));
        addRenderableWidget(Button.builder(Component.translatable(selected < 0 ? KEY + "save" : KEY + "update"), ignored -> save())
                .bounds(x + half + 4, y, formWidth - half - 4, 20).build());
        y += 24;
        if (selected >= 0)
            addRenderableWidget(Button.builder(Component.translatable(KEY + "clear"), ignored -> {
                selected = -1;
                draftName = "";
                status = Component.empty();
                rebuildWidgets();
            }).bounds(x, y, formWidth, 18).build());
        int statusY = top + menuHeight() - 30;
        draw(graphics -> UiText.paragraph(graphics, font, status, x, statusY, formWidth, 2, statusBad ? style.bad() : style.good()));

        buildList(left + formWidth + 30, top + 10, menuWidth() - formWidth - 42);
    }

    private EditBox box(int x, int y, int width, String axis, String value) {
        EditBox box = new EditBox(font, x, y, width, 18, Component.literal(axis));
        box.setMaxLength(24);
        box.setHint(Component.literal(axis));
        box.setValue(value);
        addRenderableWidget(box);
        return box;
    }

    private void buildList(int x, int y, int listWidth) {
        PanelStyle style = PanelStyle.get();
        List<SavedWaypoints.Point> points = SavedWaypoints.list();
        int bottom = menuTop() + menuHeight() - 8;
        int top = y;
        draw(graphics -> style.divider(graphics, x - 12, top - 4, bottom));
        text(Component.translatable(KEY + "saved", points.size()), x, y, listWidth, style.heading());
        y += 14;
        int rows = Math.max(1, (bottom - y) / ROW);
        listScroll = UiText.clampScroll(listScroll, points.size(), rows);
        int barY = y, barRows = rows;
        draw(graphics -> style.scrollbar(graphics, x + listWidth + 3, barY, barRows * ROW, points.size(), barRows, listScroll));
        if (points.isEmpty()) {
            int hintY = y;
            draw(graphics -> UiText.paragraph(graphics, font, Component.translatable(KEY + "saved.none"), x, hintY + 4, listWidth, 4,
                    style.muted()));
        }
        Identifier here = minecraft.level == null ? null : minecraft.level.dimension().identifier();
        for (int index = listScroll; index < points.size() && index < listScroll + rows; index++) {
            SavedWaypoints.Point point = points.get(index);
            int rowY = y + (index - listScroll) * ROW, chosen = index;
            boolean isSelected = index == selected;
            int buttons = 3 * 22;
            clickArea(x, rowY, listWidth - buttons - 4, ROW - 2, () -> select(chosen));
            String where = point.blockX() + ", " + point.blockY() + ", " + point.blockZ()
                    + (point.dimension().equals(here) ? "" : " · " + point.dimension().getPath());
            draw(graphics -> {
                boolean over = hovered(x, rowY, listWidth - buttons - 4, ROW - 2);
                if (isSelected) {
                    style.selectedRow(graphics, x, rowY, listWidth, ROW - 2);
                } else graphics.fill(x, rowY, x + listWidth, rowY + ROW - 2, over ? style.selection() & 0x80FFFFFF : style.hover());
                UiText.line(graphics, font, Component.literal(point.name()), x + 6, rowY + 3, listWidth - buttons - 12,
                        isSelected ? style.title() : style.text(), mouseNowX, mouseNowY);
                UiText.line(graphics, font, Component.literal(where), x + 6, rowY + 13, listWidth - buttons - 12, style.muted());
            });
            int buttonX = x + listWidth - buttons;
            addRenderableWidget(Button.builder(Component.literal("▶"), ignored -> guide(point))
                    .bounds(buttonX, rowY + 3, 20, 18).tooltip(Tooltip.create(Component.translatable(KEY + "go"))).build());
            addRenderableWidget(Button.builder(Component.literal("✉"), ignored -> share(point))
                    .bounds(buttonX + 22, rowY + 3, 20, 18).tooltip(Tooltip.create(Component.translatable(KEY + "share"))).build());
            addRenderableWidget(Button.builder(Component.literal("✕"), ignored -> {
                keepDrafts();
                confirm(Component.translatable(KEY + "delete.question", point.name()), Component.translatable(KEY + "delete"),
                        () -> delete(chosen));
            }).bounds(buttonX + 44, rowY + 3, 20, 18).tooltip(Tooltip.create(Component.translatable(KEY + "delete"))).build());
        }
        if (points.size() > rows) {
            Component range = Component.translatable(KEY + "range", listScroll + 1, Math.min(points.size(), listScroll + rows), points.size());
            int rangeWidth = font.width(range);
            draw(graphics -> graphics.text(font, range, x + listWidth - rangeWidth, top, style.muted(), false));
        }
    }

    // ------------------------------------------------------------------------------------------------ actions

    private void say(Component text, boolean bad) {
        status = text;
        statusBad = bad;
    }

    private void here() {
        keepDrafts();
        if (minecraft.player == null) return;
        draftX = Integer.toString(minecraft.player.getBlockX());
        draftY = Integer.toString(minecraft.player.getBlockY());
        draftZ = Integer.toString(minecraft.player.getBlockZ());
        rebuildWidgets();
    }

    /** The form's coordinates, or null (with the reason shown) when one is not a number. */
    private double[] coordinates() {
        try {
            double x = Double.parseDouble(draftX.trim().replace(',', '.'));
            double y = Double.parseDouble(draftY.trim().replace(',', '.'));
            double z = Double.parseDouble(draftZ.trim().replace(',', '.'));
            if (!Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z)) throw new NumberFormatException();
            return new double[] {x, y, z};
        } catch (NumberFormatException exception) {
            say(Component.translatable(KEY + "invalid"), true);
            return null;
        }
    }

    /** Whole block numbers mean the middle of that block. */
    private static double center(double value) { return value == Math.rint(value) ? value + 0.5 : value; }

    private void start() {
        keepDrafts();
        double[] at = coordinates();
        if (at == null || minecraft.level == null) {
            rebuildWidgets();
            return;
        }
        List<SavedWaypoints.Point> points = SavedWaypoints.list();
        Identifier dimension = selected >= 0 && selected < points.size()
                ? points.get(selected).dimension() : minecraft.level.dimension().identifier();
        WaypointClient.set(dimension, center(at[0]), at[1], center(at[2]));
        onClose();
    }

    private void guide(SavedWaypoints.Point point) {
        WaypointClient.set(point.dimension(), point.x(), point.y(), point.z());
        onClose();
    }

    private void save() {
        keepDrafts();
        double[] at = coordinates();
        String name = SavedWaypoints.cleanName(draftName);
        if (at != null && name.isEmpty()) say(Component.translatable(KEY + "name.missing"), true);
        if (at == null || name.isEmpty() || minecraft.level == null) {
            rebuildWidgets();
            return;
        }
        List<SavedWaypoints.Point> points = new ArrayList<>(SavedWaypoints.list());
        boolean update = selected >= 0 && selected < points.size();
        Identifier dimension = update ? points.get(selected).dimension() : minecraft.level.dimension().identifier();
        SavedWaypoints.Point point = new SavedWaypoints.Point(name, dimension, center(at[0]), at[1], center(at[2]));
        if (update) points.set(selected, point);
        else {
            points.add(point);
            selected = points.size() - 1;
            listScroll = Integer.MAX_VALUE; // shows the new place at the end of the list
        }
        SavedWaypoints.store(points);
        draftName = name;
        say(Component.translatable(update ? KEY + "updated" : KEY + "saved.done", name), false);
        rebuildWidgets();
    }

    private void select(int index) {
        keepDrafts();
        List<SavedWaypoints.Point> points = SavedWaypoints.list();
        if (index >= points.size()) return;
        SavedWaypoints.Point point = points.get(index);
        selected = index;
        draftName = point.name();
        draftX = Integer.toString(point.blockX());
        draftY = Integer.toString(point.blockY());
        draftZ = Integer.toString(point.blockZ());
        status = Component.empty();
        rebuildWidgets();
    }

    private void share(SavedWaypoints.Point point) {
        keepDrafts();
        if (minecraft.player == null) return;
        minecraft.player.connection.sendChat(SavedWaypoints.chatText(point));
        say(Component.translatable(KEY + "shared", point.name()), false);
        rebuildWidgets();
    }

    private void delete(int index) {
        List<SavedWaypoints.Point> points = new ArrayList<>(SavedWaypoints.list());
        if (index >= points.size()) return;
        SavedWaypoints.Point removed = points.remove(index);
        SavedWaypoints.store(points);
        if (selected == index) {
            selected = -1;
            draftName = "";
        } else if (selected > index) selected--;
        say(Component.translatable(KEY + "deleted", removed.name()), false);
        rebuildWidgets();
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double horizontal, double vertical) {
        if (mouseX > menuLeft() + menuWidth() / 2 && !confirming()) {
            keepDrafts();
            listScroll = Math.max(0, listScroll + (vertical < 0 ? 1 : -1));
            rebuildWidgets();
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, horizontal, vertical);
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        extractWindow(graphics, mouseX, mouseY, delta, null);
    }
}
