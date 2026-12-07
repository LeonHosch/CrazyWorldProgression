package ekuzo.crazyworldprogression.client;

import ekuzo.crazyworldprogression.collectibles.Collectibles;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/** "New mount unlocked!": a window for a one-of-a-kind catch that stays until the player clicks it away. */
final class CollectibleUnlockedScreen extends Screen {
    private static final int WIDTH = 240;
    private static final int HEIGHT = 200;
    private net.minecraft.world.entity.LivingEntity preview;
    private final Collectibles.UnlockedPayload unlocked;

    CollectibleUnlockedScreen(Collectibles.UnlockedPayload unlocked) {
        super(Component.literal("New " + unlocked.kind() + " unlocked!"));
        this.unlocked = unlocked;
    }

    @Override
    protected void init() {
        var type = net.minecraft.core.registries.BuiltInRegistries.ENTITY_TYPE
                .getOptional(net.minecraft.resources.Identifier.tryParse(unlocked.entity())).orElse(null);
        if (preview == null && type != null && minecraft.level != null && type.create(minecraft.level,
                net.minecraft.world.entity.EntitySpawnReason.LOAD) instanceof net.minecraft.world.entity.LivingEntity living) {
            // Rendering needs an entity ID; a negative one never clashes with real entities.
            living.setId(-3000);
            preview = living;
        }
        int x = (width - WIDTH) / 2;
        int y = (height - HEIGHT) / 2;
        addRenderableWidget(Button.builder(Component.literal("Continue"), ignored -> onClose())
                .bounds(x + (WIDTH - 100) / 2, y + HEIGHT - 28, 100, 20).build());
    }

    @Override
    public boolean isPauseScreen() { return false; }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        graphics.fill(0, 0, width, height, 0x99000000);
        int x = (width - WIDTH) / 2;
        int y = (height - HEIGHT) / 2;
        int color = 0xFF000000 | unlocked.rgb();
        graphics.fill(x - 1, y - 1, x + WIDTH + 1, y + HEIGHT + 1, color);
        graphics.fill(x, y, x + WIDTH, y + HEIGHT, 0xFF12151B);
        graphics.centeredText(font, getTitle(), width / 2, y + 12, 0xFFFFD75A);
        graphics.centeredText(font, Component.literal(unlocked.name()), width / 2, y + 34, color);
        graphics.centeredText(font, Component.literal(unlocked.rarity()), width / 2, y + 48, color);
        int boxTop = y + 64, boxBottom = y + HEIGHT - 52;
        graphics.fill(x + 12, boxTop, x + WIDTH - 12, boxBottom, 0xFF0C0E13);
        if (preview != null) {
            float size = Math.max(preview.getBbHeight(), preview.getBbWidth());
            int scale = (int) Math.max(8, Math.min(70, 60 / Math.max(0.4F, size)));
            net.minecraft.client.gui.screens.inventory.InventoryScreen.extractEntityInInventoryFollowsMouse(graphics,
                    x + 12, boxTop, x + WIDTH - 12, boxBottom, scale, 0.15F * preview.getBbHeight(), mouseX, mouseY, preview);
        }
        graphics.centeredText(font, Component.literal("Select it in your Loot Journal."), width / 2, boxBottom + 6, 0xFFAAAAAA);
        super.extractRenderState(graphics, mouseX, mouseY, delta);
    }
}
