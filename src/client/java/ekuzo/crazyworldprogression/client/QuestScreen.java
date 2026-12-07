package ekuzo.crazyworldprogression.client;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.blaze3d.platform.InputConstants;
import ekuzo.crazyworldprogression.CrazyWorldProgression;
import ekuzo.crazyworldprogression.client.style.PanelStyle;
import ekuzo.crazyworldprogression.quest.QuestNetworking;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.List;

/**
 * The quest journal (/quests or K): active quests with their current step and progress, a Track button for the
 * quest shown in the tracker, and the quests already done. Drawn in the server's panel style (PanelStyle).
 */
final class QuestScreen extends Screen {
    private static final int PANEL_WIDTH = 340;
    private static final int PANEL_HEIGHT = 240;
    private static KeyMapping openKey;
    private final Screen parent;
    private JsonObject state;
    private final List<Line> lines = new ArrayList<>();
    private int scroll;
    private int left, top, panelHeight, contentHeight;

    private record Line(FormattedCharSequence text, int x, int y, int color) { }

    private QuestScreen(Screen parent, JsonObject state) {
        super(Component.literal("Quests"));
        this.parent = parent;
        this.state = state;
    }

    static void initialize() {
        openKey = KeyMappingHelper.registerKeyMapping(new KeyMapping("key.crazy-world-progression.quests",
                InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_K,
                KeyMapping.Category.register(CrazyWorldProgression.id("quests"))));
        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            while (openKey.consumeClick())
                if (client.player != null && client.gui.screen() == null) send("open", "");
        });
        ClientPlayNetworking.registerGlobalReceiver(QuestNetworking.ListPayload.TYPE, (payload, context) -> {
            JsonObject received = JsonParser.parseString(payload.json()).getAsJsonObject();
            Minecraft client = context.client();
            if (client.gui.screen() instanceof QuestScreen screen) {
                screen.state = received;
                screen.rebuildWidgets();
            } else if (payload.open()) client.gui.setScreen(new QuestScreen(client.gui.screen(), received));
        });
    }

    private static void send(String action, String quest) {
        CwpClientPayloads.send(new QuestNetworking.ActionPayload(action, quest));
    }

    @Override
    protected void init() {
        lines.clear();
        int panelWidth = Math.min(PANEL_WIDTH, width - 16);
        panelHeight = Math.min(PANEL_HEIGHT, height - 16);
        left = (width - panelWidth) / 2;
        top = (height - panelHeight) / 2;
        PanelStyle style = PanelStyle.get();
        int x = left + 10, textWidth = panelWidth - 20;
        int listTop = top + 24, listBottom = top + panelHeight - 34;
        int y = listTop - scroll;
        String tracked = state.has("tracked") ? state.get("tracked").getAsString() : "";
        JsonArray active = state.getAsJsonArray("active");
        JsonArray done = state.getAsJsonArray("done");
        y = heading("Active (" + active.size() + ")", x, y);
        if (active.isEmpty()) y = wrap("No active quests. NPCs with something on their mind will tell you.", x, y, textWidth, style.muted());
        for (JsonElement element : active) {
            JsonObject quest = element.getAsJsonObject();
            String id = quest.get("id").getAsString();
            boolean isTracked = id.equals(tracked);
            int titleY = y;
            y = wrap(quest.get("title").getAsString(), x, y, textWidth - 70, isTracked ? style.accent() : style.heading());
            int count = quest.get("count").getAsInt();
            String step = "Step " + quest.get("number").getAsInt() + "/" + quest.get("steps").getAsInt() + ": "
                    + quest.get("step").getAsString() + (count > 1 ? " (" + quest.get("progress").getAsInt() + "/" + count + ")" : "");
            y = wrap(step, x + 6, y, textWidth - 6, style.text());
            String description = quest.get("description").getAsString();
            if (!description.isBlank()) y = wrap(description, x + 6, y, textWidth - 6, style.muted());
            if (titleY >= listTop - 2 && titleY + 16 <= listBottom) {
                Button button = Button.builder(Component.literal(isTracked ? "Tracked" : "Track"),
                        ignored -> send(isTracked ? "untrack" : "track", id)).bounds(x + textWidth - 64, titleY - 2, 64, 14).build();
                addRenderableWidget(button);
            }
            y += 6;
        }
        y += 4;
        y = heading("Done (" + done.size() + ")", x, y);
        for (JsonElement element : done) {
            JsonObject quest = element.getAsJsonObject();
            boolean failed = quest.get("status").getAsString().equals("failed");
            int completions = quest.get("completions").getAsInt();
            String suffix = failed ? " · failed" : completions > 1 ? " · done " + completions + "×" : " · done";
            y = wrap(quest.get("title").getAsString() + suffix, x, y, textWidth, failed ? style.bad() : style.muted());
        }
        contentHeight = y + scroll - listTop;
        addRenderableWidget(Button.builder(Component.literal("Done"), ignored -> onClose())
                .bounds(left + panelWidth - 90, top + panelHeight - 28, 80, 20).build());
    }

    private int heading(String text, int x, int y) {
        lines.add(new Line(Component.literal(text).getVisualOrderText(), x, y, PanelStyle.get().title()));
        return y + 13;
    }

    private int wrap(String text, int x, int y, int maxWidth, int color) {
        for (FormattedCharSequence line : font.split(Component.literal(text), Math.max(40, maxWidth))) {
            lines.add(new Line(line, x, y, color));
            y += 10;
        }
        return y + 1;
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double horizontal, double vertical) {
        int visible = panelHeight - 58;
        int max = Math.max(0, contentHeight - visible);
        int previous = scroll;
        scroll = Math.max(0, Math.min(max, scroll - (int) (vertical * 12)));
        if (scroll != previous) rebuildWidgets();
        return true;
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        int panelWidth = Math.min(PANEL_WIDTH, width - 16);
        PanelStyle style = PanelStyle.get();
        style.backdrop(graphics, width, height);
        style.window(graphics, left, top, panelWidth, panelHeight);
        graphics.text(font, Component.literal("Quests"), left + 10, top + 9, style.title(), false);
        int listTop = top + 24, listBottom = top + panelHeight - 34;
        for (Line line : lines)
            if (line.y() >= listTop - 2 && line.y() + 9 <= listBottom) graphics.text(font, line.text(), line.x(), line.y(), line.color(), false);
        PanelStyle.styling(true);
        try {
            super.extractRenderState(graphics, mouseX, mouseY, delta);
        } finally {
            PanelStyle.styling(false);
        }
    }

    @Override
    public void onClose() { minecraft.gui.setScreen(parent); }

    @Override
    public boolean isPauseScreen() { return false; }
}
