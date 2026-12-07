package ekuzo.crazyworldprogression.client;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/**
 * "Delete mob?": the admin panel's window for every dangerous button. Says what it acts on and offers Cancel (left)
 * and the action itself (right). Enter does not confirm; only a click on the action does.
 */
final class ConfirmActionScreen extends Screen {
    private static final int WIDTH = 280;
    private static final int HEIGHT = 96;
    private final Screen parent;
    private final String detail;
    private final String actionLabel;
    private final Runnable confirm;

    ConfirmActionScreen(Screen parent, String title, String detail, String actionLabel, Runnable confirm) {
        super(Component.literal(title));
        this.parent = parent;
        this.detail = detail;
        this.actionLabel = actionLabel;
        this.confirm = confirm;
    }

    @Override
    protected void init() {
        int x = (width - WIDTH) / 2;
        int y = (height - HEIGHT) / 2 + HEIGHT - 28;
        int buttonWidth = 90;
        int right = x + WIDTH - 8;
        addRenderableWidget(AdminStyle.button(actionLabel, AdminStyle.Kind.DANGER, ignored -> {
            minecraft.gui.setScreen(parent);
            confirm.run();
        }, right - buttonWidth, y, buttonWidth, 20));
        addRenderableWidget(AdminStyle.button("Cancel", AdminStyle.Kind.SECONDARY, ignored -> onClose(),
                right - buttonWidth * 2 - 4, y, buttonWidth, 20));
    }

    @Override
    public void extractBackground(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        // The admin panel stays visible behind the window.
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        parent.extractRenderState(graphics, -1, -1, delta);
        graphics.fill(0, 0, width, height, 0x99000000);
        int x = (width - WIDTH) / 2;
        int y = (height - HEIGHT) / 2;
        AdminStyle.card(graphics, x - 1, y - 1, x + WIDTH + 1, y + HEIGHT + 1, AdminStyle.PANEL, AdminStyle.DANGER_BORDER);
        graphics.fill(x, y + HEIGHT - 36, x + WIDTH, y + HEIGHT, AdminStyle.FOOTER);
        graphics.fill(x, y + HEIGHT - 36, x + WIDTH, y + HEIGHT - 35, AdminStyle.BORDER);
        graphics.text(font, Component.literal("⚠"), x + 10, y + 10, 0xFFFF8A8A, false);
        graphics.text(font, getTitle(), x + 24, y + 10, 0xFFF2F2F5, false);
        int lineY = y + 26;
        for (String line : detail.split("\n")) {
            String shown = font.width(line) <= WIDTH - 34 ? line
                    : font.plainSubstrByWidth(line, WIDTH - 34 - font.width("…")) + "…";
            graphics.text(font, Component.literal(shown), x + 24, lineY, AdminStyle.DETAIL, false);
            lineY += 12;
        }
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
