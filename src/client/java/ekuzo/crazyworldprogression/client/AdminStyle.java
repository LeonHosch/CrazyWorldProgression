package ekuzo.crazyworldprogression.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.network.chat.Component;

/**
 * The flat look of the admin panel and its dialogs (unsaved changes, confirm): flat buttons with a thin outline,
 * black input fields and bordered cards. Only drawing lives here; the screens keep their own layout and behaviour.
 */
final class AdminStyle {
    static final int PANEL = 0xFF12151B, SIDEBAR = 0xFF0C0E13, ACCENT = 0xFF7C5CDA, BORDER = 0xFF2A2F3A,
            FOOTER = 0xFF0F1217;
    static final int CARD = 0xFF181C24, CARD_BORDER = 0xFF2A2F3A;
    static final int DANGER_CARD = 0xFF1D1416, DANGER_BORDER = 0xFF6B2A2A, DANGER_HEADING = 0xFFFF9A9A;
    static final int HEADING = 0xFFC9B8FF, LABEL = 0xFFB4BAC4, DETAIL = 0xFF9CA3AF,
            HINT = 0xFF8E96A3, CAPTION = 0xFF9CA3AF, CHANGED = 0xFFE08A3C;
    static final int FIELD_BORDER = 0xFF8A8F99, FIELD_FOCUS = 0xFFB79CFF;

    /** What a button is for; decides its colours. */
    enum Kind {
        /** Back, Discard, Cancel, row buttons, refresh and close. */
        SECONDARY,
        /** Save and "+ New". */
        PRIMARY,
        /** Buttons that delete or reset something. */
        DANGER,
        /** A workspace switch (Moderate, Build, Logs) that is not the current one. */
        WORKSPACE,
        /** The current workspace: looks selected, though it can't be clicked. */
        WORKSPACE_SELECTED,
        /** The sidebar's search button, drawn like a search field. */
        SEARCH,
        /** A select field ("value ▾"), drawn like a text field. */
        SELECT,
        /** One choice of an open select field. */
        OPTION,
        /** A read-only field. */
        READ_ONLY,
        /** An editor tab that isn't open: grey text. */
        TAB,
        /** The open editor tab: white text, purple underline. */
        TAB_SELECTED
    }

    private AdminStyle() { }

    static Button button(String label, Kind kind, Button.OnPress onPress, int x, int y, int width, int height) {
        return new FlatButton(x, y, width, height, Component.literal(label), onPress, kind);
    }

    /** A filled rectangle with a 1px border. */
    static void card(GuiGraphicsExtractor graphics, int x0, int y0, int x1, int y1, int fill, int border) {
        graphics.fill(x0, y0, x1, y1, border);
        graphics.fill(x0 + 1, y0 + 1, x1 - 1, y1 - 1, fill);
    }

    /** A 1px frame only. */
    static void frame(GuiGraphicsExtractor graphics, int x0, int y0, int x1, int y1, int color) {
        graphics.fill(x0, y0, x1, y0 + 1, color);
        graphics.fill(x0, y1 - 1, x1, y1, color);
        graphics.fill(x0, y0, x0 + 1, y1, color);
        graphics.fill(x1 - 1, y0, x1, y1, color);
    }

    private static String fit(Font font, String text, int room) {
        if (room <= 0) return "";
        if (font.width(text) <= room) return text;
        return font.plainSubstrByWidth(text, Math.max(1, room - font.width("…"))) + "…";
    }

    /** A button that draws itself flat instead of using the vanilla sprite. */
    static final class FlatButton extends Button {
        private final Kind kind;
        /** A select field whose value differs from the saved one: orange border. */
        boolean changed;

        FlatButton(int x, int y, int width, int height, Component message, OnPress onPress, Kind kind) {
            super(x, y, width, height, message, onPress, DEFAULT_NARRATION);
            this.kind = kind;
        }

        @Override
        protected void extractContents(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
            Font font = Minecraft.getInstance().font;
            int x = getX(), y = getY(), w = getWidth(), h = getHeight();
            boolean hover = isHoveredOrFocused() && isActive();
            String text = getMessage().getString();
            int textY = y + (h - 8) / 2;
            switch (kind) {
                case SEARCH -> {
                    card(graphics, x, y, x + w, y + h, 0xFF000000, hover ? FIELD_FOCUS : FIELD_BORDER);
                    String key = "Ctrl+F";
                    String hint = text.contains("Ctrl+F") ? text.substring(0, text.indexOf("Ctrl+F")).trim() : text;
                    int keyX = x + w - 5 - font.width(key);
                    graphics.text(font, Component.literal(fit(font, hint, keyX - x - 10)), x + 5, textY, 0xFF8A8F99, false);
                    graphics.text(font, Component.literal(key), keyX, textY, 0xFFB79CFF, false);
                    return;
                }
                case SELECT -> {
                    card(graphics, x, y, x + w, y + h, 0xFF000000, hover ? FIELD_FOCUS : changed ? CHANGED : FIELD_BORDER);
                    String value = text.endsWith(" ▾") ? text.substring(0, text.length() - 2) : text;
                    int arrowX = x + w - 5 - font.width("▾");
                    graphics.text(font, Component.literal(fit(font, value, arrowX - x - 9)), x + 4, textY, 0xFFE8E8E8, false);
                    graphics.text(font, Component.literal("▾"), arrowX, textY, 0xFF9CA3AF, false);
                    return;
                }
                case OPTION -> {
                    card(graphics, x, y, x + w, y + h, hover ? 0xFF2A2442 : 0xFF0F1116, FIELD_BORDER);
                    graphics.text(font, Component.literal(fit(font, text, w - 8)), x + 4, textY,
                            hover ? 0xFFFFFFFF : 0xFFD6D9DF, false);
                    return;
                }
                case READ_ONLY -> {
                    card(graphics, x, y, x + w, y + h, 0xFF0F1116, 0xFF3A3F4A);
                    graphics.text(font, Component.literal(fit(font, text, w - 8)), x + 4, textY, 0xFF9CA3AF, false);
                    return;
                }
                case TAB, TAB_SELECTED -> {
                    boolean open = kind == Kind.TAB_SELECTED;
                    int color = open ? 0xFFFFFFFF : hover ? 0xFFD6D9DF : 0xFF9CA3AF;
                    graphics.text(font, Component.literal(fit(font, text, w - 4)),
                            x + (w - font.width(fit(font, text, w - 4))) / 2, y + (h - 8) / 2, color, false);
                    if (open) graphics.fill(x + 2, y + h - 2, x + w - 2, y + h, 0xFFB79CFF);
                    return;
                }
                default -> { }
            }
            int fill, textColor = 0xFFFFFFFF;
            boolean selected = kind == Kind.WORKSPACE_SELECTED;
            if (selected) fill = 0xFF5B3FB3;
            else if (!isActive()) {
                fill = kind == Kind.PRIMARY ? 0xFF33503A : 0xFF2A2E36;
                textColor = kind == Kind.PRIMARY ? 0xFF9FB3A4 : 0xFF7D8590;
            } else fill = switch (kind) {
                case PRIMARY -> hover ? 0xFF38904A : 0xFF2F7A3F;
                case DANGER -> hover ? 0xFFA03838 : 0xFF8A2F2F;
                case WORKSPACE -> hover ? 0xFF4A505C : 0xFF3A3F4A;
                default -> hover ? 0xFF5A606C : 0xFF4A4F5A;
            };
            graphics.fill(x, y, x + w, y + h, 0xFF000000);
            graphics.fill(x + 1, y + 1, x + w - 1, y + h - 1, fill);
            if (isActive() || selected) {
                graphics.fill(x + 1, y + 1, x + w - 1, y + 2, 0x59FFFFFF);
                graphics.fill(x + 1, y + 2, x + 2, y + h - 1, 0x59FFFFFF);
                graphics.fill(x + 1, y + h - 2, x + w - 1, y + h - 1, 0x40000000);
            }
            String shown = fit(font, text, w - 6);
            graphics.text(font, Component.literal(shown), x + (w - font.width(shown) + 1) / 2, textY, textColor, false);
        }
    }

    /**
     * A text field drawn as a black box with a thin border (purple while focused). The vanilla sprite is skipped by
     * reporting "not bordered" to the drawing code, while the text keeps the bordered inset.
     */
    static final class FlatEditBox extends EditBox {
        private boolean editable = true;
        /** The value differs from the saved one: orange border. */
        boolean changed;

        FlatEditBox(Font font, int x, int y, int width, int height, Component message) {
            super(font, x, y, width, height, message);
            setTextShadow(false);
            setTextColorUneditable(0xFF9CA3AF);
        }

        @Override
        public boolean isBordered() {
            return false;
        }

        @Override
        public int getInnerWidth() {
            return getWidth() - 8;
        }

        @Override
        public void setEditable(boolean editable) {
            this.editable = editable;
            super.setEditable(editable);
        }

        @Override
        public void extractWidgetRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
            if (!isVisible()) return;
            int x = getX(), y = getY();
            if (!editable) card(graphics, x, y, x + getWidth(), y + getHeight(), 0xFF0F1116, 0xFF3A3F4A);
            else card(graphics, x, y, x + getWidth(), y + getHeight(), 0xFF000000,
                    isFocused() ? FIELD_FOCUS : changed ? CHANGED : FIELD_BORDER);
            super.extractWidgetRenderState(graphics, mouseX, mouseY, delta);
        }
    }
}
