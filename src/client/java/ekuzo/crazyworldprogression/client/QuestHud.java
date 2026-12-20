package ekuzo.crazyworldprogression.client;

import ekuzo.crazyworldprogression.CrazyWorldProgression;
import ekuzo.crazyworldprogression.quest.QuestNetworking;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.hud.VanillaHudElements;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;

import java.util.List;

/** The tracked quest on the right edge of the screen: its title, the current step and its progress. */
final class QuestHud {
    private static final int WIDTH = 150;
    private static volatile QuestNetworking.TrackerPayload tracked = QuestNetworking.TrackerPayload.NONE;

    private QuestHud() { }

    static void initialize() {
        ClientPlayNetworking.registerGlobalReceiver(QuestNetworking.TrackerPayload.TYPE, (payload, context) -> tracked = payload);
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> tracked = QuestNetworking.TrackerPayload.NONE);
        HudElementRegistry.attachElementAfter(VanillaHudElements.MOB_EFFECTS, CrazyWorldProgression.id("quest_tracker"), QuestHud::render);
    }

    private static void render(GuiGraphicsExtractor graphics, DeltaTracker delta) {
        QuestNetworking.TrackerPayload current = tracked;
        Minecraft client = Minecraft.getInstance();
        if (current.title().isEmpty() || client.gui.screen() != null) return;
        Font font = client.font;
        String step = current.step() + (current.count() > 1 ? " (" + current.progress() + "/" + current.count() + ")" : "");
        List<FormattedCharSequence> title = font.split(Component.literal(current.title()), WIDTH);
        List<FormattedCharSequence> lines = font.split(Component.literal(step), WIDTH - 6);
        int height = title.size() * 10 + lines.size() * 10 + 8;
        int x = graphics.guiWidth() - WIDTH - 10;
        // Bottom right, clear of the minimap (top right) and of the hotbar, health and XP bar.
        int y = graphics.guiHeight() - height - 80;
        graphics.fill(x - 4, y - 4, x + WIDTH + 4, y + height - 2, 0x66000000);
        graphics.fill(x - 4, y - 4, x - 3, y + height - 2, 0xFFFFD866);
        for (FormattedCharSequence line : title) {
            graphics.text(font, line, x, y, 0xFFFFD866, true);
            y += 10;
        }
        y += 2;
        for (FormattedCharSequence line : lines) {
            graphics.text(font, line, x + 6, y, 0xFFE8E8E8, true);
            y += 10;
        }
    }
}
