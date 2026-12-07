package ekuzo.crazyworldprogression.client;

import ekuzo.crazyworldprogression.client.style.PanelStyle;
import ekuzo.crazyworldprogression.dialog.DialogNetworking;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;

import java.util.List;

/**
 * An NPC's dialog: the speaker's name, what they say and one button per option the server allows now. Picking one
 * tells the server; it answers with the next node or closes the window. Escape (or Leave) ends the conversation.
 */
final class DialogScreen extends Screen {
    private static final int PANEL_WIDTH = 320;
    private DialogNetworking.DialogPayload node;
    private List<FormattedCharSequence> lines = List.of();
    private int left, top, panelWidth, panelHeight;
    private boolean waiting;

    private DialogScreen(DialogNetworking.DialogPayload node) {
        super(Component.literal(node.speaker()));
        this.node = node;
    }

    static void initialize() {
        ClientPlayNetworking.registerGlobalReceiver(DialogNetworking.DialogPayload.TYPE, (payload, context) -> {
            Minecraft client = context.client();
            if (payload.close()) {
                if (client.gui.screen() instanceof DialogScreen) client.gui.setScreen(null);
                return;
            }
            if (client.gui.screen() instanceof DialogScreen screen) {
                screen.node = payload;
                screen.waiting = false;
                screen.rebuildWidgets();
            } else client.gui.setScreen(new DialogScreen(payload));
        });
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> {
            if (client.gui.screen() instanceof DialogScreen) client.execute(() -> client.gui.setScreen(null));
        });
    }

    @Override
    protected void init() {
        panelWidth = Math.min(PANEL_WIDTH, width - 16);
        lines = font.split(Component.literal(node.text()), panelWidth - 20);
        List<String> options = node.options();
        int buttons = options.isEmpty() ? 1 : options.size();
        panelHeight = Math.min(height - 16, 30 + lines.size() * 10 + 8 + buttons * 22 + 4);
        left = (width - panelWidth) / 2;
        top = Math.max(8, height - panelHeight - 40);
        int y = top + 30 + lines.size() * 10 + 8;
        for (int i = 0; i < options.size(); i++) {
            int index = i;
            addRenderableWidget(Button.builder(Component.literal((i + 1) + ". " + options.get(i)), ignored -> choose(index))
                    .bounds(left + 10, y, panelWidth - 20, 20).build());
            y += 22;
        }
        if (options.isEmpty())
            addRenderableWidget(Button.builder(Component.literal("Leave"), ignored -> onClose())
                    .bounds(left + 10, y, panelWidth - 20, 20).build());
    }

    private void choose(int index) {
        if (waiting) return;
        waiting = true;
        CwpClientPayloads.send(new DialogNetworking.ChoosePayload(index));
    }

    @Override
    public boolean keyPressed(net.minecraft.client.input.KeyEvent event) {
        int key = event.key();
        if (key >= org.lwjgl.glfw.GLFW.GLFW_KEY_1 && key <= org.lwjgl.glfw.GLFW.GLFW_KEY_9) {
            int index = key - org.lwjgl.glfw.GLFW.GLFW_KEY_1;
            if (index < node.options().size()) {
                choose(index);
                return true;
            }
        }
        return super.keyPressed(event);
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        PanelStyle style = PanelStyle.get();
        style.window(graphics, left, top, panelWidth, panelHeight);
        graphics.text(font, Component.literal(node.speaker()), left + 10, top + 9, style.title(), false);
        int y = top + 30;
        for (FormattedCharSequence line : lines) {
            graphics.text(font, line, left + 10, y, style.text(), false);
            y += 10;
        }
        PanelStyle.styling(true);
        try {
            super.extractRenderState(graphics, mouseX, mouseY, delta);
        } finally {
            PanelStyle.styling(false);
        }
    }

    @Override
    public void onClose() {
        CwpClientPayloads.send(new DialogNetworking.ChoosePayload(-1));
        minecraft.gui.setScreen(null);
    }

    @Override
    public boolean isPauseScreen() { return false; }
}
