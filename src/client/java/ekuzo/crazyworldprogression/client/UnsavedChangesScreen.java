package ekuzo.crazyworldprogression.client;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/** "You have unsaved changes": Save and leave, Leave without saving, or Cancel. Drawn over the admin panel. */
final class UnsavedChangesScreen extends Screen {
    private static final int WIDTH = 260;
    private static final int HEIGHT = 92;
    private final Screen parent;
    private final Runnable save;
    private final Runnable discard;

    /** save may be null when the page has no Save button; then only the other two choices are offered. */
    UnsavedChangesScreen(Screen parent, Runnable save, Runnable discard) {
        super(Component.literal("Unsaved changes"));
        this.parent = parent;
        this.save = save;
        this.discard = discard;
    }

    @Override
    protected void init() {
        int x = (width - WIDTH) / 2;
        int y = (height - HEIGHT) / 2 + HEIGHT - 28;
        int buttons = save == null ? 2 : 3;
        int buttonWidth = (WIDTH - 16 - (buttons - 1) * 4) / buttons;
        int bx = x + 8;
        if (save != null) {
            addRenderableWidget(AdminStyle.button("Save", AdminStyle.Kind.PRIMARY, ignored -> {
                minecraft.gui.setScreen(parent);
                save.run();
            }, bx, y, buttonWidth, 20));
            bx += buttonWidth + 4;
        }
        addRenderableWidget(AdminStyle.button("Discard", AdminStyle.Kind.SECONDARY, ignored -> {
            minecraft.gui.setScreen(parent);
            discard.run();
        }, bx, y, buttonWidth, 20));
        bx += buttonWidth + 4;
        addRenderableWidget(AdminStyle.button("Cancel", AdminStyle.Kind.SECONDARY, ignored -> onClose(),
                bx, y, buttonWidth, 20));
    }

    @Override
    public void extractBackground(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        // The admin panel stays visible behind the dialog.
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        parent.extractRenderState(graphics, -1, -1, delta);
        graphics.fill(0, 0, width, height, 0x88000000);
        int x = (width - WIDTH) / 2;
        int y = (height - HEIGHT) / 2;
        AdminStyle.card(graphics, x - 1, y - 1, x + WIDTH + 1, y + HEIGHT + 1, AdminStyle.PANEL, AdminStyle.BORDER);
        graphics.fill(x, y, x + WIDTH, y + 2, AdminStyle.ACCENT);
        graphics.fill(x, y + HEIGHT - 36, x + WIDTH, y + HEIGHT, AdminStyle.FOOTER);
        graphics.fill(x, y + HEIGHT - 36, x + WIDTH, y + HEIGHT - 35, AdminStyle.BORDER);
        graphics.text(font, Component.literal("You have unsaved changes"), x + 10, y + 10, 0xFFF2F2F5, false);
        graphics.text(font, Component.literal(save == null ? "Leave this page anyway?"
                : "Save them before leaving this page?"), x + 10, y + 26, 0xFF9CA3AF, false);
        super.extractRenderState(graphics, mouseX, mouseY, delta);
    }

    @Override
    public void onClose() {
        minecraft.gui.setScreen(parent);
    }

    @Override
    public boolean isPauseScreen() {
        return parent.isPauseScreen();
    }
}
