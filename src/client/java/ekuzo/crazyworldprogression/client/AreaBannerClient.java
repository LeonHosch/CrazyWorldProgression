package ekuzo.crazyworldprogression.client;

import ekuzo.crazyworldprogression.CrazyWorldProgression;
import ekuzo.crazyworldprogression.worldboundary.bonus.BonusAreaNetworking;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.hud.VanillaHudElements;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundEvents;

/**
 * "You enter Minas Tirith": when a player walks into a bonus area (a kingdom area in Echelon), its name is shown large
 * in the upper third of the screen, with a small "You enter" above and what it is and the level below, framed by thin
 * gold lines, fading in and out, with a bell.
 */
public final class AreaBannerClient {
    private static final long FADE_IN_MS = 700L, HOLD_MS = 3_600L, FADE_OUT_MS = 1_300L;
    private static final float NAME_SCALE = 3.5F;
    /** Colors a content mod may change: the name, the small lines and the gold ornament. */
    public static int nameColor = 0xF3C95C, lineColor = 0xE8DCC0, ornamentColor = 0xC9A227;
    private static Banner current;

    private record Banner(Component name, Component kind, long shownAt) { }

    private AreaBannerClient() { }

    static void initialize() {
        ClientPlayNetworking.registerGlobalReceiver(BonusAreaNetworking.EnterPayload.TYPE, (payload, context) -> {
            current = new Banner(Component.literal(payload.title()),
                    Component.translatable("hud.crazy-world-progression.area_enter.kind", payload.kind(), payload.level()),
                    System.currentTimeMillis());
            Minecraft.getInstance().getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.BELL_BLOCK, 0.85F, 0.6F));
        });
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> current = null);
        HudElementRegistry.attachElementAfter(VanillaHudElements.TITLE_AND_SUBTITLE,
                CrazyWorldProgression.id("area_banner"), AreaBannerClient::render);
    }

    private static float alpha(long age) {
        if (age < FADE_IN_MS) return age / (float) FADE_IN_MS;
        if (age < FADE_IN_MS + HOLD_MS) return 1.0F;
        long fade = age - FADE_IN_MS - HOLD_MS;
        return fade < FADE_OUT_MS ? 1.0F - fade / (float) FADE_OUT_MS : -1.0F;
    }

    private static void render(GuiGraphicsExtractor graphics, DeltaTracker delta) {
        Banner banner = current;
        if (banner == null) return;
        float alpha = alpha(System.currentTimeMillis() - banner.shownAt());
        if (alpha < 0.0F) {
            current = null;
            return;
        }
        int bits = Math.max(5, Math.round(alpha * 255.0F)) << 24;
        var font = Minecraft.getInstance().font;
        int width = graphics.guiWidth(), center = width / 2;
        int top = Math.max(24, graphics.guiHeight() / 5);
        // "You enter", between two short gold lines.
        Component enter = Component.translatable("hud.crazy-world-progression.area_enter");
        int enterWidth = font.width(enter);
        graphics.text(font, enter, center - enterWidth / 2, top, bits | lineColor, true);
        int lineY = top + font.lineHeight / 2 - 1;
        graphics.fill(center - enterWidth / 2 - 46, lineY, center - enterWidth / 2 - 6, lineY + 1, bits | ornamentColor);
        graphics.fill(center + enterWidth / 2 + 6, lineY, center + enterWidth / 2 + 46, lineY + 1, bits | ornamentColor);
        // The name, large; a little smaller when it would not fit.
        float scale = Math.min(NAME_SCALE, (width - 40) / (float) Math.max(1, font.width(banner.name())));
        int nameTop = top + font.lineHeight + 6;
        graphics.pose().pushMatrix();
        graphics.pose().translate(center, nameTop);
        graphics.pose().scale(scale, scale);
        graphics.text(font, banner.name(), -font.width(banner.name()) / 2, 0, bits | nameColor, true);
        graphics.pose().popMatrix();
        // A long gold rule with a diamond in the middle, then what it is.
        int ruleY = nameTop + Math.round(font.lineHeight * scale) + 4;
        int half = Math.max(60, Math.round(font.width(banner.name()) * scale / 2) + 20);
        graphics.fill(center - half, ruleY, center - 4, ruleY + 1, bits | ornamentColor);
        graphics.fill(center + 4, ruleY, center + half, ruleY + 1, bits | ornamentColor);
        graphics.fill(center - 2, ruleY - 1, center + 2, ruleY + 2, bits | ornamentColor);
        graphics.fill(center - 1, ruleY - 2, center + 1, ruleY + 3, bits | ornamentColor);
        graphics.text(font, banner.kind(), center - font.width(banner.kind()) / 2, ruleY + 6, bits | lineColor, true);
    }
}
