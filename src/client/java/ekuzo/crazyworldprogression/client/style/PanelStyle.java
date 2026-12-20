package ekuzo.crazyworldprogression.client.style;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractWidget;

import java.util.Collections;
import java.util.Objects;
import java.util.Set;
import java.util.WeakHashMap;

/**
 * The look of CWP's full-screen windows that have no themed design of their own: party, friends and clan, chest
 * filter and quicksort, and the extra buttons on chest and inventory windows. CWP ships {@link CwpPanelStyle} (its
 * original dark look); a content mod sets its own in its client initializer with {@code PanelStyle.set(new MyStyle())}
 * and overrides only what it wants. Only drawing goes through here, never behaviour.
 *
 * <p>Coordinates are screen coordinates. Colors are ARGB.
 */
public interface PanelStyle {
    /** Behind the window, over the whole screen. */
    void backdrop(GuiGraphicsExtractor graphics, int width, int height);

    /** The window itself. */
    void window(GuiGraphicsExtractor graphics, int x, int y, int width, int height);

    /** A vertical line between two columns of a window. */
    void divider(GuiGraphicsExtractor graphics, int x, int top, int bottom);

    /** A thin progress bar (track and filled share). */
    default void bar(GuiGraphicsExtractor graphics, int x, int y, int width, double share, int color) {
        graphics.fill(x, y, x + width, y + 3, track());
        graphics.fill(x, y, x + (int) (width * Math.max(0, Math.min(1, share))), y + 3, color);
    }

    /**
     * Draws a button (frame, background and label) and returns true, or returns false to keep the vanilla button.
     */
    default boolean button(GuiGraphicsExtractor graphics, AbstractWidget button, boolean hovered) { return false; }

    int title();

    int text();

    int muted();

    /** Section headings ("Invites", "Members"). */
    int heading();

    /** Highlights: tiers, progress, selected things. */
    int accent();

    default int good() { return 0xFF86EFAC; }

    default int bad() { return 0xFFFF6B6B; }

    default int track() { return 0xFF2E3440; }

    // ------------------------------------------------------------ the menu (MenuScreen windows: journal, party, ...)

    /** Whether the window is dark (light text on it); a light page (parchment) answers false. */
    default boolean darkSurface() { return true; }

    /** Behind a selected row. */
    default int selection() { return (accent() & 0xFFFFFF) | 0x30000000; }

    /** Behind a row under the mouse. */
    default int hover() { return darkSurface() ? 0x18FFFFFF : 0x20000000; }

    /** Thin rules under headings and between parts of a page. */
    default int rule() { return (muted() & 0xFFFFFF) | 0x80000000; }

    /** Text on an accent-coloured fill (a selected tab, a primary button). */
    default int onAccent() { return darkSurface() ? 0xFF14110C : 0xFFFFFFFF; }

    /** An item or reward slot. */
    default void slot(GuiGraphicsExtractor graphics, int x, int y, int size) {
        graphics.fill(x, y, x + size, y + size, darkSurface() ? 0x30FFFFFF : 0x30000000);
        graphics.outline(x, y, size, size, darkSurface() ? 0x50FFFFFF : 0x60000000);
    }

    /** A small marker before list entries and section names (a diamond by default). */
    /** A section heading as in the E2 design: a small diamond, then the heading in capitals. */
    default void sectionHeading(GuiGraphicsExtractor graphics, net.minecraft.client.gui.Font font,
                                net.minecraft.network.chat.Component text, int x, int y, int width, int mouseX, int mouseY) {
        marker(graphics, x, y + 2, accent());
        UiText.line(graphics, font, net.minecraft.network.chat.Component.literal(
                text.getString().toUpperCase(java.util.Locale.ROOT)), x + 8, y, width - 8, heading(), mouseX, mouseY);
    }

    default void marker(GuiGraphicsExtractor graphics, int x, int y, int color) {
        graphics.fill(x + 2, y, x + 3, y + 5, color);
        graphics.fill(x + 1, y + 1, x + 4, y + 4, color);
        graphics.fill(x, y + 2, x + 5, y + 3, color);
    }

    /** A flat button drawn by a window itself (journal pages); the label is cut to fit. */
    default void flatButton(GuiGraphicsExtractor graphics, net.minecraft.client.gui.Font font, int x, int y, int width, int height,
                            net.minecraft.network.chat.Component label, boolean active, boolean hovered) {
        int fill = !active ? (track() & 0xFFFFFF) | 0xC0000000 : hovered ? title() : accent();
        graphics.fill(x, y, x + width, y + height, fill);
        graphics.outline(x, y, width, height, (muted() & 0xFFFFFF) | 0xA0000000);
        UiText.centered(graphics, font, label, x + width / 2, y + (height - 8) / 2, width - 6, active ? onAccent() : muted());
    }

    /** A secondary button (E2): only outlined; the main action uses {@link #flatButton} (filled). */
    default void outlineButton(GuiGraphicsExtractor graphics, net.minecraft.client.gui.Font font, int x, int y, int width, int height,
                               net.minecraft.network.chat.Component label, boolean active, boolean hovered) {
        if (active && hovered) graphics.fill(x, y, x + width, y + height, selection());
        graphics.outline(x, y, width, height, active ? accent() : rule());
        UiText.centered(graphics, font, label, x + width / 2, y + (height - 8) / 2, width - 6, active ? title() : muted());
    }

    /**
     * A list's scroll bar at {@code x} (2 pixels wide), drawn only when {@code content} is taller than {@code visible};
     * {@code scroll} is in the same unit. Clamp scroll offsets with {@link UiText#clampScroll}.
     */
    default void scrollbar(GuiGraphicsExtractor graphics, int x, int y, int height, int content, int visible, int scroll) {
        if (content <= visible || height <= 4) return;
        int thumb = Math.max(10, height * visible / content);
        int thumbY = y + (height - thumb) * UiText.clampScroll(scroll, content, visible) / Math.max(1, content - visible);
        graphics.fill(x, y, x + 2, y + height, track());
        graphics.fill(x, thumbY, x + 2, thumbY + thumb, accent());
    }

    /** The bar of menu tabs at the top of the screen. */
    default void menuBar(GuiGraphicsExtractor graphics, int x, int y, int width, int height) { window(graphics, x, y, width, height); }

    /** One tab of the menu bar (its icon is drawn on top). */
    default void menuTab(GuiGraphicsExtractor graphics, int x, int y, int size, boolean selected, boolean hovered) {
        if (selected) graphics.fill(x, y, x + size, y + size, (accent() & 0xFFFFFF) | 0xC0000000);
        else if (hovered) graphics.fill(x, y, x + size, y + size, hover());
        graphics.outline(x, y, size, size, selected ? accent() : rule());
    }

    /**
     * A tab inside a window (party modes, journal categories, friends and clan, settings categories, advancements).
     * The same rule as the menu bar everywhere: the active tab is filled, the others are dark with a thin line.
     */
    default void subTab(GuiGraphicsExtractor graphics, net.minecraft.client.gui.Font font, int x, int y, int width, int height,
                        net.minecraft.network.chat.Component label, boolean selected, boolean hovered) {
        if (selected) graphics.fill(x, y, x + width, y + height, (accent() & 0xFFFFFF) | 0xC0000000);
        else if (hovered) graphics.fill(x, y, x + width, y + height, hover());
        graphics.outline(x, y, width, height, selected ? accent() : rule());
        UiText.centered(graphics, font, label, x + width / 2, y + (height - 8) / 2, width - 6,
                selected ? onAccent() : hovered ? title() : muted());
    }

    /** The chosen row of a list: a light fill with a bar in the accent colour on its left. */
    default void selectedRow(GuiGraphicsExtractor graphics, int x, int y, int width, int height) {
        graphics.fill(x, y, x + width, y + height, selection());
        graphics.fill(x, y, x + 2, y + height, accent());
    }

    /** A keyboard key as a small cap ("Q", "Esc"); returns its width. */
    default int keyCap(GuiGraphicsExtractor graphics, net.minecraft.client.gui.Font font, String key, int x, int y) {
        int width = Math.max(11, font.width(key) + 6);
        graphics.outline(x, y, width, 12, accent());
        graphics.fill(x + 1, y + 10, x + width - 1, y + 11, accent());
        graphics.text(font, key, x + (width - font.width(key)) / 2, y + 2, title(), false);
        return width;
    }

    /** A window's title, centered above or at the top of it, cut to {@code width}. */
    default void ornamentTitle(GuiGraphicsExtractor graphics, net.minecraft.client.gui.Font font,
                               net.minecraft.network.chat.Component title, int centerX, int y, int width) {
        UiText.centered(graphics, font, title, centerX, y, width, title());
    }

    final class Holder {
        private static volatile PanelStyle current = new CwpPanelStyle();
        private static int styling;
        private static final Set<AbstractWidget> STYLED = Collections.newSetFromMap(new WeakHashMap<>());
        private static final Set<AbstractWidget> PRIMARY = Collections.newSetFromMap(new WeakHashMap<>());

        private Holder() { }
    }

    static PanelStyle get() { return Holder.current; }

    static void set(PanelStyle style) { Holder.current = Objects.requireNonNull(style); }

    /** Windows call this around drawing their widgets, so their buttons take the style. */
    static void styling(boolean on) { Holder.styling += on ? 1 : -1; }

    /** Marks a button as its window's main action: drawn filled (E2), the others only outlined. */
    static <T extends AbstractWidget> T primary(T widget) {
        Holder.PRIMARY.add(widget);
        return widget;
    }

    static boolean isPrimary(AbstractWidget widget) { return Holder.PRIMARY.contains(widget); }

    /** Marks one button added to someone else's window (chest Sort and Filter buttons) as styled. */
    static <T extends AbstractWidget> T styled(T widget) {
        Holder.STYLED.add(widget);
        return widget;
    }

    /** Whether this button should be drawn by the style. */
    static boolean isStyled(AbstractWidget widget) { return Holder.styling > 0 || Holder.STYLED.contains(widget); }
}
