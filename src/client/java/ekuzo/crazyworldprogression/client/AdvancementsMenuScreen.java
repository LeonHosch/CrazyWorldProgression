package ekuzo.crazyworldprogression.client;

import ekuzo.crazyworldprogression.client.style.PanelStyle;
import ekuzo.crazyworldprogression.client.style.UiText;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.minecraft.advancements.AdvancementHolder;
import net.minecraft.advancements.AdvancementNode;
import net.minecraft.advancements.AdvancementProgress;
import net.minecraft.advancements.AdvancementType;
import net.minecraft.advancements.DisplayInfo;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.advancements.AdvancementWidgetType;
import net.minecraft.client.gui.screens.advancements.AdvancementsScreen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.multiplayer.ClientAdvancements;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The advancements, a tab of the menu, in place of the vanilla advancements window (which opens this instead, from
 * the pause menu or its key). Every advancement tab the server sends (vanilla's, and those of CWP, Echelon and other
 * mods) is listed on the left; the selected one is drawn on the right where vanilla would place its advancements. The
 * mouse wheel zooms around the cursor, dragging with the left button moves the tree, hovering shows what an
 * advancement asks for and how far along it is.
 */
public final class AdvancementsMenuScreen extends MenuScreen implements ClientAdvancements.Listener {
    private static final String KEY = "screen.crazy-world-progression.advancements.";
    private static final int LIST_WIDTH = 118, LIST_ROW = 20, NODE = 26, STEP_X = 28, STEP_Y = 27, MARGIN = 18;
    private static final double MIN_ZOOM = 0.5D, MAX_ZOOM = 2.0D, ZOOM_STEP = 1.15D;

    private final Map<AdvancementNode, AdvancementProgress> progress = new HashMap<>();
    private final Map<AdvancementNode, List<AdvancementNode>> trees = new LinkedHashMap<>();
    private final Map<AdvancementNode, double[]> views = new HashMap<>();
    private AdvancementNode selected;
    private ClientAdvancements advancements;
    private int canvasX, canvasY, canvasWidth, canvasHeight, listScroll;
    private boolean dragging;

    public AdvancementsMenuScreen(Screen parent) {
        super(Component.translatable(KEY + "title"), parent);
    }

    /** The vanilla advancements window opens this one instead. */
    static void initialize() {
        ScreenEvents.AFTER_INIT.register((client, screen, width, height) -> {
            if (screen.getClass() == AdvancementsScreen.class)
                client.execute(() -> {
                    if (client.gui.screen() == screen) client.gui.setScreen(new AdvancementsMenuScreen(null));
                });
        });
    }

    @Override
    protected String tabId() { return "advancements"; }

    @Override
    protected void init() {
        beginWindow();
        canvasX = menuLeft() + LIST_WIDTH + 16;
        canvasY = menuTop() + 24;
        canvasWidth = Math.max(60, menuWidth() - LIST_WIDTH - 24);
        canvasHeight = Math.max(40, menuHeight() - 24 - 22);
        if (advancements == null && minecraft.player != null) {
            advancements = minecraft.player.connection.getAdvancements();
            // Setting the listener replays every tab, advancement and progress the client knows.
            advancements.setListener(this);
        }
    }

    @Override
    public void removed() {
        if (advancements != null) advancements.setListener(null);
        advancements = null;
    }

    // ------------------------------------------------------------------------------------------------ listener

    @Override
    public void onAddAdvancementRoot(AdvancementNode root) {
        if (root.holder().value().display().isEmpty()) return;
        trees.put(root, new ArrayList<>(List.of(root)));
        if (selected == null) selected = root;
    }

    @Override
    public void onRemoveAdvancementRoot(AdvancementNode root) {
        trees.remove(root);
        if (root.equals(selected)) selected = trees.isEmpty() ? null : trees.keySet().iterator().next();
    }

    @Override
    public void onAddAdvancementTask(AdvancementNode task) {
        if (task.holder().value().display().isEmpty()) return;
        List<AdvancementNode> tree = trees.get(task.root());
        if (tree != null && !tree.contains(task)) tree.add(task);
    }

    @Override
    public void onRemoveAdvancementTask(AdvancementNode task) {
        List<AdvancementNode> tree = trees.get(task.root());
        if (tree != null) tree.remove(task);
    }

    @Override
    public void onUpdateAdvancementProgress(AdvancementNode node, AdvancementProgress value) { progress.put(node, value); }

    @Override
    public void onSelectedTabChanged(AdvancementHolder holder) {
        if (holder == null) return;
        for (AdvancementNode root : trees.keySet()) if (root.holder().equals(holder)) selected = root;
    }

    @Override
    public void onAdvancementsCleared() {
        trees.clear();
        progress.clear();
        selected = null;
    }

    // ------------------------------------------------------------------------------------------------ layout

    private static DisplayInfo display(AdvancementNode node) { return node.holder().value().display().orElseThrow(); }

    private static int localX(AdvancementNode node) { return (int) Math.floor(display(node).getX() * STEP_X); }

    private static int localY(AdvancementNode node) { return (int) Math.floor(display(node).getY() * STEP_Y); }

    private boolean done(AdvancementNode node) {
        AdvancementProgress value = progress.get(node);
        return value != null && value.isDone();
    }

    /** The selected tab's view: x offset, y offset, zoom; centered the first time. */
    private double[] view() {
        return views.computeIfAbsent(selected, root -> {
            int[] bounds = bounds();
            return clamp(new double[] {(canvasWidth - bounds[0] - bounds[2]) / 2.0, (canvasHeight - bounds[1] - bounds[3]) / 2.0, 1.0});
        });
    }

    /** min x, min y, max x, max y of the selected tab's advancements. */
    private int[] bounds() {
        int[] bounds = {Integer.MAX_VALUE, Integer.MAX_VALUE, Integer.MIN_VALUE, Integer.MIN_VALUE};
        for (AdvancementNode node : trees.getOrDefault(selected, List.of())) {
            bounds[0] = Math.min(bounds[0], localX(node));
            bounds[1] = Math.min(bounds[1], localY(node));
            bounds[2] = Math.max(bounds[2], localX(node) + NODE);
            bounds[3] = Math.max(bounds[3], localY(node) + NODE);
        }
        if (bounds[0] == Integer.MAX_VALUE) return new int[] {0, 0, 0, 0};
        return bounds;
    }

    private double[] clamp(double[] view) {
        int[] bounds = bounds();
        view[0] = clampAxis(view[0], bounds[0] * view[2], bounds[2] * view[2], canvasWidth);
        view[1] = clampAxis(view[1], bounds[1] * view[2], bounds[3] * view[2], canvasHeight);
        return view;
    }

    private static double clampAxis(double value, double minimum, double maximum, int viewport) {
        if (maximum - minimum + MARGIN * 2 <= viewport) return (viewport - minimum - maximum) / 2.0;
        return Math.max(viewport - maximum - MARGIN, Math.min(MARGIN - minimum, value));
    }

    private boolean insideCanvas(double x, double y) {
        return x >= canvasX && x < canvasX + canvasWidth && y >= canvasY && y < canvasY + canvasHeight;
    }

    private boolean insideList(double x, double y) {
        return x >= menuLeft() + 8 && x < menuLeft() + 8 + LIST_WIDTH && y >= menuTop() + 8 && y < menuTop() + menuHeight() - 8;
    }

    private AdvancementNode hoveredNode(double mouseX, double mouseY) {
        if (selected == null || !insideCanvas(mouseX, mouseY)) return null;
        double[] view = view();
        double size = NODE * view[2];
        for (AdvancementNode node : trees.getOrDefault(selected, List.of())) {
            double x = canvasX + view[0] + localX(node) * view[2], y = canvasY + view[1] + localY(node) * view[2];
            if (mouseX >= x && mouseX < x + size && mouseY >= y && mouseY < y + size) return node;
        }
        return null;
    }

    // ------------------------------------------------------------------------------------------------ drawing

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        extractWindow(graphics, mouseX, mouseY, delta, content -> {
            drawList(content);
            drawCanvas(content);
            drawHeader(content);
        });
        AdvancementNode hovered = confirming() ? null : hoveredNode(mouseX, mouseY);
        if (hovered != null) drawCard(graphics, hovered, mouseX, mouseY);
    }

    private void drawList(GuiGraphicsExtractor graphics) {
        PanelStyle style = PanelStyle.get();
        int x = menuLeft() + 8, top = menuTop() + 8, bottom = menuTop() + menuHeight() - 8;
        style.divider(graphics, x + LIST_WIDTH + 4, top, bottom);
        graphics.enableScissor(x - 1, top, x + LIST_WIDTH + 1, bottom);
        int y = top - listScroll;
        for (AdvancementNode root : trees.keySet()) {
            boolean isSelected = root.equals(selected);
            boolean over = hovered(x, y, LIST_WIDTH, LIST_ROW - 2) && mouseNowY >= top && mouseNowY < bottom;
            if (isSelected) {
                style.selectedRow(graphics, x, y, LIST_WIDTH, LIST_ROW - 2);
            } else if (over) graphics.fill(x, y, x + LIST_WIDTH, y + LIST_ROW - 2, style.hover());
            graphics.item(display(root).getIcon().create(), x + 2, y + 1);
            UiText.line(graphics, font, display(root).getTitle(), x + 21, y + 5, LIST_WIDTH - 24,
                    isSelected ? style.title() : style.text(), mouseNowX, mouseNowY);
            y += LIST_ROW;
        }
        graphics.disableScissor();
        if (trees.isEmpty()) UiText.paragraph(graphics, font, Component.translatable(KEY + "empty"), x, top + 2, LIST_WIDTH, 4, style.muted());
    }

    private void drawHeader(GuiGraphicsExtractor graphics) {
        PanelStyle style = PanelStyle.get();
        if (selected == null) return;
        List<AdvancementNode> tree = trees.getOrDefault(selected, List.of());
        long finished = tree.stream().filter(this::done).count();
        Component count = Component.translatable(KEY + "count", finished, tree.size());
        int countWidth = font.width(count);
        UiText.line(graphics, font, display(selected).getTitle(), canvasX, menuTop() + 9, canvasWidth - countWidth - 8, style.title(),
                mouseNowX, mouseNowY);
        graphics.text(font, count, canvasX + canvasWidth - countWidth, menuTop() + 9, style.muted(), false);
        int footerY = canvasY + canvasHeight + 7;
        Component zoom = Component.literal(Math.round(view()[2] * 100) + " %");
        int zoomWidth = font.width(zoom);
        graphics.text(font, zoom, canvasX + canvasWidth - zoomWidth, footerY, style.muted(), false);
        UiText.line(graphics, font, Component.translatable("screen.crazy-world-progression.skill_trees.controls"), canvasX, footerY,
                canvasWidth - zoomWidth - 6, style.muted());
    }

    private void drawCanvas(GuiGraphicsExtractor graphics) {
        PanelStyle style = PanelStyle.get();
        graphics.fill(canvasX, canvasY, canvasX + canvasWidth, canvasY + canvasHeight, 0x66000000);
        graphics.outline(canvasX - 1, canvasY - 1, canvasWidth + 2, canvasHeight + 2, style.rule());
        if (selected == null) return;
        double[] view = view();
        List<AdvancementNode> tree = trees.getOrDefault(selected, List.of());
        graphics.enableScissor(canvasX, canvasY, canvasX + canvasWidth, canvasY + canvasHeight);
        float originX = canvasX + (float) Math.round(view[0]), originY = canvasY + (float) Math.round(view[1]);
        graphics.pose().pushMatrix();
        graphics.pose().translate(originX, originY);
        graphics.pose().scale((float) view[2], (float) view[2]);
        int ox = 0, oy = 0; // the pose already starts at the canvas origin
        // Lines first (a dark outline, then the colour), then the advancements on top.
        for (boolean outline : new boolean[] {true, false})
            for (AdvancementNode node : tree) {
                AdvancementNode parent = node.parent();
                if (parent == null || !tree.contains(parent)) continue;
                int px = localX(parent) + NODE / 2 + ox, py = localY(parent) + NODE / 2 + oy;
                int cx = localX(node) + NODE / 2 + ox, cy = localY(node) + NODE / 2 + oy;
                int midX = cx - NODE / 2 - 4;
                int color = outline ? 0xFF000000 : done(node) ? style.accent() : 0xFF8A8A8A;
                int half = outline ? 2 : 1;
                line(graphics, px, py, midX, py, half, color);
                line(graphics, midX, py, midX, cy, half, color);
                line(graphics, midX, cy, cx, cy, half, color);
            }
        for (AdvancementNode node : tree) {
            DisplayInfo display = display(node);
            int x = localX(node) + ox, y = localY(node) + oy;
            AdvancementWidgetType type = done(node) ? AdvancementWidgetType.OBTAINED : AdvancementWidgetType.UNOBTAINED;
            graphics.blitSprite(RenderPipelines.GUI_TEXTURED, type.frameSprite(display.getType()), x, y, NODE, NODE);
            graphics.item(display.getIcon().create(), x + 5, y + 5);
        }
        graphics.pose().popMatrix();
        graphics.disableScissor();
    }

    private static void line(GuiGraphicsExtractor graphics, int x1, int y1, int x2, int y2, int half, int color) {
        graphics.fill(Math.min(x1, x2) - half, Math.min(y1, y2) - half, Math.max(x1, x2) + half, Math.max(y1, y2) + half, color);
    }

    /** What an advancement is, what it asks for and how far along it is, beside the cursor. */
    private void drawCard(GuiGraphicsExtractor graphics, AdvancementNode node, int mouseX, int mouseY) {
        PanelStyle style = PanelStyle.get();
        DisplayInfo display = display(node);
        AdvancementProgress value = progress.get(node);
        boolean finished = value != null && value.isDone();
        int cardWidth = 200;
        List<FormattedCharSequence> description = UiText.wrap(font, display.getDescription(), cardWidth - 12, 6);
        Component state;
        if (finished) state = Component.translatable(KEY + "done");
        else if (value != null && value.getProgressText() != null) state = Component.translatable(KEY + "progress", value.getProgressText());
        else state = Component.translatable(KEY + "open");
        int cardHeight = 34 + description.size() * 10 + 6;
        int x = Math.min(mouseX + 12, width - cardWidth - 4), y = Math.min(mouseY + 12, height - cardHeight - 4);
        style.window(graphics, x, y, cardWidth, cardHeight);
        graphics.item(display.getIcon().create(), x + 6, y + 6);
        int titleColor = display.getType() == AdvancementType.CHALLENGE ? 0xFFD38AFF : style.title();
        UiText.line(graphics, font, display.getTitle(), x + 26, y + 6, cardWidth - 32, titleColor);
        UiText.line(graphics, font, state, x + 26, y + 17, cardWidth - 32, finished ? style.good() : style.muted());
        if (value != null && !finished && value.getPercent() > 0)
            style.bar(graphics, x + 6, y + 28, cardWidth - 12, value.getPercent(), style.accent());
        for (int index = 0; index < description.size(); index++)
            graphics.text(font, description.get(index), x + 6, y + 34 + index * 10, style.text(), false);
    }

    // ------------------------------------------------------------------------------------------------ input

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        if (super.mouseClicked(event, doubleClick)) return true;
        if (event.button() == 0 && insideList(event.x(), event.y())) {
            int y = menuTop() + 8 - listScroll;
            for (AdvancementNode root : trees.keySet()) {
                if (event.y() >= y && event.y() < y + LIST_ROW - 2) {
                    selected = root;
                    if (advancements != null) advancements.setSelectedTab(root.holder(), true);
                    return true;
                }
                y += LIST_ROW;
            }
            return true;
        }
        if (event.button() == 0 && insideCanvas(event.x(), event.y())) {
            dragging = true;
            return true;
        }
        return false;
    }

    @Override
    public boolean mouseDragged(MouseButtonEvent event, double dragX, double dragY) {
        if (dragging && event.button() == 0 && selected != null) {
            double[] view = view();
            view[0] += dragX;
            view[1] += dragY;
            clamp(view);
            return true;
        }
        return super.mouseDragged(event, dragX, dragY);
    }

    @Override
    public boolean mouseReleased(MouseButtonEvent event) {
        if (event.button() == 0 && dragging) {
            dragging = false;
            return true;
        }
        return super.mouseReleased(event);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double horizontal, double vertical) {
        if (insideCanvas(mouseX, mouseY) && selected != null && vertical != 0) {
            double[] view = view();
            double next = Math.max(MIN_ZOOM, Math.min(MAX_ZOOM, view[2] * (vertical > 0 ? ZOOM_STEP : 1 / ZOOM_STEP)));
            double localX = (mouseX - canvasX - view[0]) / view[2], localY = (mouseY - canvasY - view[1]) / view[2];
            view[2] = next;
            view[0] = mouseX - canvasX - localX * next;
            view[1] = mouseY - canvasY - localY * next;
            clamp(view);
            return true;
        }
        if (insideList(mouseX, mouseY)) {
            int maximum = Math.max(0, trees.size() * LIST_ROW - (menuHeight() - 16));
            listScroll = Math.max(0, Math.min(maximum, listScroll - (int) Math.round(vertical * LIST_ROW)));
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, horizontal, vertical);
    }
}
