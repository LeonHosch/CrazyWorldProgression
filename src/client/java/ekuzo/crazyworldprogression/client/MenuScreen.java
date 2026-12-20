package ekuzo.crazyworldprogression.client;

import ekuzo.crazyworldprogression.client.style.PanelStyle;
import ekuzo.crazyworldprogression.client.style.UiText;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundEvents;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.IntConsumer;

/**
 * A window of the menu (overview, journal, skills, party, friends and clan, waypoints, advancements, settings): the menu
 * bar at the top ({@link MenuTabs}), Q and E to go through the tabs, and the world behind it, dimmed a little while
 * {@link CwpClientSettings#translucentMenus} is on and blurred as in vanilla while it is off. Every window of the menu
 * has the same size ({@link #WINDOW_WIDTH} by {@link #WINDOW_HEIGHT}, smaller only on a small screen), so switching tabs
 * never makes the window jump; what does not fit scrolls or is cut. Every window returns to the same screen when
 * closed: the one the menu was opened from (the pause menu, or none).
 *
 * <p>Windows may draw through the helpers here: {@link #draw} queues a drawing for this frame's window (built in
 * {@code init}, drawn in {@link #extractWindow}), {@link #clickArea} makes a drawn area clickable, {@link #subTabs}
 * draws a row of tabs inside the window, and {@link #confirm} asks before a destructive action.
 */
public abstract class MenuScreen extends Screen {
    /** Room between the menu bar and a window, for the window's title. */
    public static final int TITLE_ROOM = 24;
    /** Room below a window for the key hints. */
    public static final int FOOTER_ROOM = 18;
    /** The size of every menu window. */
    public static final int WINDOW_WIDTH = 500, WINDOW_HEIGHT = 290;
    protected Screen parent;

    /** Drawings queued in init and drawn every frame, inside the window. */
    private final List<Consumer<GuiGraphicsExtractor>> drawings = new ArrayList<>();
    private final List<Area> areas = new ArrayList<>();
    /** The mouse position of the frame being drawn. */
    protected int mouseNowX, mouseNowY;
    private Component confirmText, confirmLabel;
    private Runnable confirmAction;

    private record Area(int x, int y, int width, int height, Runnable action) {
        boolean contains(double px, double py) { return px >= x && px < x + width && py >= y && py < y + height; }
    }

    protected MenuScreen(Component title, Screen parent) {
        super(title);
        this.parent = root(parent);
    }

    private static Screen root(Screen parent) { return parent instanceof MenuScreen menu ? menu.parent : parent; }

    /** For screens built before they know where they were opened from (the journal). */
    void adoptParent(Screen screen) { parent = root(screen); }

    /** This window's tab in {@link MenuTabs}. */
    protected abstract String tabId();

    /** The highest a window may start: below the menu bar and the window's title. */
    public static int windowTop() { return MenuTabs.barBottom() + TITLE_ROOM; }

    /** A window of {@code preferred} height centered in the room below the menu bar: its top. */
    protected int centeredTop(int preferred) {
        int room = height - windowTop() - FOOTER_ROOM;
        return windowTop() + Math.max(0, (room - preferred) / 2);
    }

    /** The height a window of {@code preferred} height can have. */
    protected int fittedHeight(int preferred) { return Math.max(60, Math.min(preferred, height - windowTop() - FOOTER_ROOM)); }

    /** The standard window: its width, height, left and top edge on this screen. */
    protected int menuWidth() { return Math.max(200, Math.min(WINDOW_WIDTH, width - 16)); }

    protected int menuHeight() { return fittedHeight(WINDOW_HEIGHT); }

    protected int menuLeft() { return (width - menuWidth()) / 2; }

    protected int menuTop() { return centeredTop(menuHeight()); }

    // ------------------------------------------------------------------------------------------------ helpers

    /**
     * Starts building the window: forgets last build's drawings and areas. Returns true when a question
     * ({@link #confirm}) is open, whose buttons it has added: the window then builds nothing else.
     */
    protected boolean beginWindow() {
        drawings.clear();
        areas.clear();
        if (confirmText == null) return false;
        int[] box = confirmBox();
        int half = (box[2] - 30) / 2;
        addRenderableWidget(Button.builder(Component.translatable("menu.crazy-world-progression.confirm.cancel"), ignored -> {
            confirmText = null;
            rebuildWidgets();
        }).bounds(box[0] + 10, box[1] + box[3] - 28, half, 20).build());
        addRenderableWidget(PanelStyle.primary(Button.builder(confirmLabel, ignored -> {
            Runnable action = confirmAction;
            confirmText = null;
            rebuildWidgets();
            action.run();
        }).bounds(box[0] + 20 + half, box[1] + box[3] - 28, half, 20).build()));
        return true;
    }

    /** Asks {@code text} before running {@code action}; {@code label} names the button that runs it. */
    protected void confirm(Component text, Component label, Runnable action) {
        confirmText = text;
        confirmLabel = label;
        confirmAction = action;
        rebuildWidgets();
    }

    private int[] confirmBox() {
        int boxWidth = Math.min(280, menuWidth() - 40), boxHeight = 84;
        return new int[] {menuLeft() + (menuWidth() - boxWidth) / 2, menuTop() + (menuHeight() - boxHeight) / 2, boxWidth, boxHeight};
    }

    protected void draw(Consumer<GuiGraphicsExtractor> drawing) { drawings.add(drawing); }

    /** One line of text cut to {@code width}, with the whole text as a tooltip when cut. */
    protected void text(Component text, int x, int y, int width, int color) {
        if (color == PanelStyle.get().heading())
            draw(graphics -> PanelStyle.get().sectionHeading(graphics, font, text, x, y, width, mouseNowX, mouseNowY));
        else draw(graphics -> UiText.line(graphics, font, text, x, y, width, color, mouseNowX, mouseNowY));
    }

    protected void clickArea(int x, int y, int width, int height, Runnable action) { areas.add(new Area(x, y, width, height, action)); }

    protected boolean hovered(int x, int y, int width, int height) {
        return mouseNowX >= x && mouseNowX < x + width && mouseNowY >= y && mouseNowY < y + height;
    }

    /** A row of tabs inside the window, the selected one underlined; returns the y below the row. */
    protected int subTabs(List<Component> labels, int selected, IntConsumer pick, int x, int y, int width) {
        PanelStyle style = PanelStyle.get();
        int tabWidth = Math.min(130, (width - 4 * (labels.size() - 1)) / Math.max(1, labels.size()));
        for (int index = 0; index < labels.size(); index++) {
            int at = x + index * (tabWidth + 4), chosen = index;
            Component label = labels.get(index);
            boolean isSelected = index == selected;
            if (!isSelected) clickArea(at, y - 3, tabWidth, 15, () -> pick.accept(chosen));
            draw(graphics -> style.subTab(graphics, font, at, y - 3, tabWidth, 15, label, isSelected,
                    hovered(at, y - 3, tabWidth, 15)));
        }
        return y + 18;
    }

    /**
     * Draws the standard window: frame, title, the queued drawings, {@code content} (for windows that draw more
     * themselves), the widgets, an open question, and the menu bar on top.
     */
    protected void extractWindow(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta,
                                 Consumer<GuiGraphicsExtractor> content) {
        PanelStyle style = PanelStyle.get();
        mouseNowX = mouseX;
        mouseNowY = mouseY;
        int left = menuLeft(), top = menuTop(), width = menuWidth(), height = menuHeight();
        shell(graphics, left, top, width, height);
        if (confirmText == null) {
            drawings.forEach(drawing -> drawing.accept(graphics));
            if (content != null) content.accept(graphics);
        } else {
            int[] box = confirmBox();
            graphics.fill(left, top, left + width, top + height, 0x80000000);
            style.window(graphics, box[0], box[1], box[2], box[3]);
            UiText.paragraph(graphics, font, confirmText, box[0] + 10, box[1] + 10, box[2] - 20, 4, style.text());
        }
        PanelStyle.styling(true);
        try {
            super.extractRenderState(graphics, mouseX, mouseY, delta);
        } finally {
            PanelStyle.styling(false);
        }
        extractMenuBar(graphics, mouseX, mouseY);
    }

    protected boolean confirming() { return confirmText != null; }

    // ------------------------------------------------------------------------------------------------ frame

    @Override
    public void extractBackground(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        if (CwpClientSettings.translucentMenus) {
            // The world stays visible: only a light shade, no blur.
            graphics.fill(0, 0, width, height, 0x28000000);
            return;
        }
        super.extractBackground(graphics, mouseX, mouseY, delta);
    }

    /**
     * Draws the window as in the E2 design: one frame around a title band (the title between rules and diamonds),
     * the content area ({@code left, top, width, height}) and a footer band with a rule and the key hints.
     */
    protected void shell(GuiGraphicsExtractor graphics, int left, int top, int windowWidth, int windowHeight) {
        PanelStyle style = PanelStyle.get();
        int shellTop = top - TITLE_ROOM + 2;
        style.window(graphics, left, shellTop, windowWidth, windowHeight + TITLE_ROOM - 2 + FOOTER_ROOM);
        windowTitle(graphics, title, left, top, windowWidth);
        graphics.fill(left + 10, top + windowHeight + 1, left + windowWidth - 10, top + windowHeight + 2,
                (style.accent() & 0xFFFFFF) | 0x40000000);
    }

    /** Draws the window's title in the band above the content. */
    protected void windowTitle(GuiGraphicsExtractor graphics, Component text, int left, int top, int windowWidth) {
        PanelStyle.get().ornamentTitle(graphics, font, text, left + windowWidth / 2, top - TITLE_ROOM + 9, windowWidth);
    }

    /** Draws the menu bar; windows call this last, so it is above everything else. */
    protected void extractMenuBar(GuiGraphicsExtractor graphics, int mouseX, int mouseY) {
        MenuTabs.render(graphics, font, width, tabId(), mouseX, mouseY);
        extractKeyHints(graphics);
    }

    /** Below the window, centered: this tab's own key, Q/E to switch, Esc to close (as key caps). */
    private void extractKeyHints(GuiGraphicsExtractor graphics) {
        PanelStyle style = PanelStyle.get();
        List<Object[]> hints = new ArrayList<>();
        for (MenuTabs.Tab tab : MenuTabs.tabs())
            if (tab.id().equals(tabId()) && !tab.keyName().isEmpty() && !tabId().equals("overview"))
                hints.add(new Object[] {new String[] {UiText.fit(font, tab.keyName(), 40)}, tab.label()});
        hints.add(new Object[] {new String[] {"Q", "E"}, Component.translatable("menu.crazy-world-progression.hint.switch")});
        hints.add(new Object[] {new String[] {"Esc"}, Component.translatable("menu.crazy-world-progression.hint.close")});
        int total = 0;
        for (Object[] hint : hints) {
            for (String key : (String[]) hint[0]) total += Math.max(11, font.width(key) + 6) + 3;
            total += font.width((Component) hint[1]) + 14;
        }
        int x = (width - total + 14) / 2, y = menuTop() + menuHeight() + 4;
        if (y + 12 > height) return;
        for (Object[] hint : hints) {
            for (String key : (String[]) hint[0]) x += style.keyCap(graphics, font, key, x, y) + 3;
            graphics.text(font, (Component) hint[1], x + 1, y + 2, style.muted(), false);
            x += font.width((Component) hint[1]) + 14;
        }
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        if (event.button() == 0 && MenuTabs.click(tabId(), width, event.x(), event.y(), parent)) return true;
        if (event.button() == 0 && confirmText == null) {
            for (Area area : List.copyOf(areas))
                if (area.contains(event.x(), event.y())) {
                    minecraft.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.UI_BUTTON_CLICK, 1.0F));
                    area.action().run();
                    return true;
                }
        }
        return super.mouseClicked(event, doubleClick);
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        if (event.key() == GLFW.GLFW_KEY_ESCAPE && confirmText != null) {
            confirmText = null;
            rebuildWidgets();
            return true;
        }
        if (!(getFocused() instanceof EditBox box && box.isFocused())
                && (event.key() == GLFW.GLFW_KEY_Q || event.key() == GLFW.GLFW_KEY_E)) {
            MenuTabs.cycle(tabId(), event.key() == GLFW.GLFW_KEY_E ? 1 : -1, parent);
            return true;
        }
        return super.keyPressed(event);
    }

    @Override
    public void onClose() { minecraft.gui.setScreen(parent); }

    @Override
    public boolean isPauseScreen() { return false; }
}
