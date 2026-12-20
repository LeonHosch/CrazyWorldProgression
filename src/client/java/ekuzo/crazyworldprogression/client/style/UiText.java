package ekuzo.crazyworldprogression.client.style;

import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;

import java.util.List;

/**
 * Text that never leaves its box: every window draws names, titles and descriptions through here. A line too long for
 * its width is cut with "…" (and, given the mouse, shows the whole text as a tooltip); a paragraph wraps to its width
 * and stops after its last allowed line, which ends with "…" when text was left out.
 */
public final class UiText {
    private static final String ELLIPSIS = "…";

    private UiText() { }

    /** {@code text} cut to {@code width} pixels, ending with "…" when it was cut. */
    public static String fit(Font font, String text, int width) {
        if (width <= 0) return "";
        if (font.width(text) <= width) return text;
        return font.plainSubstrByWidth(text, Math.max(0, width - font.width(ELLIPSIS))) + ELLIPSIS;
    }

    /** Draws one line cut to {@code width}; returns whether it had to be cut. */
    public static boolean line(GuiGraphicsExtractor graphics, Font font, Component text, int x, int y, int width, int color) {
        String full = text.getString();
        String shown = fit(font, full, width);
        graphics.text(font, shown.equals(full) ? text : Component.literal(shown).withStyle(text.getStyle()), x, y, color, false);
        return !shown.equals(full);
    }

    /** Like {@link #line}, and shows the whole text as a tooltip while the mouse is on a cut line. */
    public static void line(GuiGraphicsExtractor graphics, Font font, Component text, int x, int y, int width, int color,
                            int mouseX, int mouseY) {
        if (line(graphics, font, text, x, y, width, color) && mouseX >= x && mouseX < x + width && mouseY >= y - 1
                && mouseY < y + 9)
            graphics.setTooltipForNextFrame(text, mouseX, mouseY);
    }

    /** One line centered on {@code centerX}, cut to {@code width}. */
    public static void centered(GuiGraphicsExtractor graphics, Font font, Component text, int centerX, int y, int width, int color) {
        String shown = fit(font, text.getString(), width);
        graphics.text(font, Component.literal(shown).withStyle(text.getStyle()), centerX - font.width(shown) / 2, y, color, false);
    }

    /** The lines {@code text} wraps to at {@code width}, at most {@code maxLines} (the last cut with "…" if needed). */
    public static List<FormattedCharSequence> wrap(Font font, Component text, int width, int maxLines) {
        List<FormattedCharSequence> lines = font.split(text, Math.max(1, width));
        if (maxLines <= 0 || lines.size() <= maxLines) return lines;
        List<FormattedCharSequence> kept = new java.util.ArrayList<>(lines.subList(0, maxLines));
        StringBuilder last = new StringBuilder();
        lines.get(maxLines - 1).accept((index, style, codePoint) -> {
            last.appendCodePoint(codePoint);
            return true;
        });
        kept.set(maxLines - 1, Component.literal(fit(font, last + " " + ELLIPSIS, width)).getVisualOrderText());
        return kept;
    }

    /** Draws a wrapped paragraph; returns its height in pixels. */
    public static int paragraph(GuiGraphicsExtractor graphics, Font font, Component text, int x, int y, int width, int maxLines,
                                int color) {
        List<FormattedCharSequence> lines = wrap(font, text, width, maxLines);
        for (int index = 0; index < lines.size(); index++) graphics.text(font, lines.get(index), x, y + index * 10, color, false);
        return lines.size() * 10;
    }

    /** A scroll offset kept between 0 and the most that still shows the last item (0 when everything fits). */
    public static int clampScroll(int scroll, int content, int visible) {
        return Math.max(0, Math.min(scroll, Math.max(0, content - visible)));
    }
}
