package ekuzo.crazyworldprogression.client;

import ekuzo.crazyworldprogression.client.style.PanelStyle;
import ekuzo.crazyworldprogression.client.style.UiText;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.CycleButton;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/**
 * Immediate, locally saved client options, a tab of the menu: the categories on the left (the chosen one filled, as
 * every tab of the menu), the chosen category's options on the right, each with its description and an on/off switch.
 * Below: reset everything, and the usual Minecraft options.
 */
public final class CwpSettingsScreen extends MenuScreen {
    private static final String KEY = "screen.crazy-world-progression.client_settings.";
    private static final int CATEGORY_WIDTH = 118, CATEGORY_ROW = 20, TOGGLE_WIDTH = 56;
    private static String category = "menus";
    private int scroll;

    private record Option(String id, BooleanSupplier getter, Consumer<Boolean> setter) { }

    private record Category(String id, List<Option> options) { }

    public CwpSettingsScreen(Screen parent) {
        super(CwpClientSettings.menuTitle(), parent);
    }

    @Override
    protected String tabId() { return "settings"; }

    private static List<Category> categories() {
        List<Category> categories = new ArrayList<>();
        categories.add(new Category("menus", List.of(
                new Option("translucent_menus", () -> CwpClientSettings.translucentMenus, value -> CwpClientSettings.translucentMenus = value),
                new Option("move_journeymap_key", () -> CwpClientSettings.moveJourneyMapKey,
                        value -> CwpClientSettings.moveJourneyMapKey = value))));
        categories.add(new Category("portals", List.of(
                new Option("coordinate_portal_menu", () -> CwpClientSettings.coordinatePortalMenu,
                        value -> CwpClientSettings.coordinatePortalMenu = value),
                new Option("exit_portal_menu", () -> CwpClientSettings.exitPortalMenu, value -> CwpClientSettings.exitPortalMenu = value),
                new Option("portal_particles", () -> CwpClientSettings.portalParticles, value -> CwpClientSettings.portalParticles = value),
                new Option("semi_private_players", () -> CwpClientSettings.showPlayersInSemiPrivateInstances,
                        value -> CwpClientSettings.showPlayersInSemiPrivateInstances = value))));
        categories.add(new Category("inventory", List.of(
                new Option("protect_hotbar", () -> CwpClientSettings.protectHotbar, value -> CwpClientSettings.protectHotbar = value))));
        categories.add(new Category("names", List.of(
                new Option("show_titles", () -> CwpClientSettings.showTitles, value -> CwpClientSettings.showTitles = value),
                new Option("show_player_names", () -> CwpClientSettings.showPlayerNames, value -> CwpClientSettings.showPlayerNames = value))));
        categories.add(new Category("building", List.of(
                new Option("placement_previews", () -> CwpClientSettings.editorPlacementPreviews,
                        value -> CwpClientSettings.editorPlacementPreviews = value))));
        return categories;
    }

    @Override
    protected void init() {
        if (beginWindow()) return;
        PanelStyle style = PanelStyle.get();
        int left = menuLeft(), top = menuTop(), bottom = top + menuHeight() - 8;
        int x = left + 10, y = top + 10;
        List<Category> categories = categories();
        if (categories.stream().noneMatch(each -> each.id().equals(category))) category = categories.getFirst().id();

        // Left: the categories, then reset and the Minecraft options at the bottom.
        for (Category each : categories) {
            int rowY = y;
            boolean selected = each.id().equals(category);
            Component label = Component.translatable(KEY + "category." + each.id());
            if (!selected) clickArea(x, rowY, CATEGORY_WIDTH, CATEGORY_ROW - 2, () -> {
                category = each.id();
                scroll = 0;
                rebuildWidgets();
            });
            draw(graphics -> style.subTab(graphics, font, x, rowY, CATEGORY_WIDTH, CATEGORY_ROW - 2, label, selected,
                    hovered(x, rowY, CATEGORY_WIDTH, CATEGORY_ROW - 2)));
            y += CATEGORY_ROW;
        }
        addRenderableWidget(Button.builder(Component.translatable(KEY + "minecraft"), ignored -> minecraft.gui.setScreen(
                        new net.minecraft.client.gui.screens.options.OptionsScreen(this, minecraft.options, minecraft.level != null)))
                .bounds(x, bottom - 42, CATEGORY_WIDTH, 18)
                .tooltip(Tooltip.create(Component.translatable(KEY + "minecraft.description"))).build());
        addRenderableWidget(Button.builder(Component.translatable(KEY + "reset"), ignored -> confirm(
                        Component.translatable(KEY + "reset.question"), Component.translatable(KEY + "reset"), () -> {
                            CwpClientSettings.resetToDefaults();
                            CwpClientSettings.save();
                            rebuildWidgets();
                        }))
                .bounds(x, bottom - 20, CATEGORY_WIDTH, 18)
                .tooltip(Tooltip.create(Component.translatable(KEY + "reset.description"))).build());

        // Right: the chosen category's options.
        int ox = x + CATEGORY_WIDTH + 18, oy = top + 10, optionWidth = left + menuWidth() - 10 - ox;
        draw(graphics -> style.divider(graphics, ox - 9, top + 8, bottom));
        Category chosen = categories.stream().filter(each -> each.id().equals(category)).findFirst().orElseThrow();
        text(Component.translatable(KEY + "category." + chosen.id()), ox, oy, optionWidth, style.title());
        oy += 16;
        int textWidth = optionWidth - TOGGLE_WIDTH - 18;
        // Scrolls only as far as the last option needs: when everything fits there is nothing to scroll.
        int[] heights = new int[chosen.options().size()];
        int content = 0;
        for (int index = 0; index < heights.length; index++) {
            Component description = Component.translatable(KEY + "option." + chosen.options().get(index).id() + ".description");
            heights[index] = 18 + Math.min(4, font.split(description, textWidth - 10).size()) * 10 + 4;
            content += heights[index];
        }
        int visible = bottom - oy;
        int lastStart = heights.length, tail = 0;
        while (lastStart > 0 && tail + heights[lastStart - 1] <= visible) tail += heights[--lastStart];
        scroll = Math.max(0, Math.min(scroll, lastStart));
        int scrolled = 0;
        for (int index = 0; index < scroll; index++) scrolled += heights[index];
        int barY = oy, barContent = content, barScroll = scrolled;
        draw(graphics -> style.scrollbar(graphics, left + menuWidth() - 8, barY, visible, barContent, visible, barScroll));
        for (int index = scroll; index < chosen.options().size(); index++) {
            Option option = chosen.options().get(index);
            Component label = Component.translatable(KEY + "option." + option.id());
            Component description = Component.translatable(KEY + "option." + option.id() + ".description");
            int lines = Math.min(4, font.split(description, textWidth - 10).size());
            int rowHeight = 18 + lines * 10;
            if (oy + rowHeight > bottom) break;
            int rowY = oy;
            draw(graphics -> {
                graphics.fill(ox, rowY, ox + optionWidth, rowY + rowHeight, style.hover());
                style.marker(graphics, ox + 5, rowY + 6, style.accent());
                UiText.line(graphics, font, label, ox + 15, rowY + 5, textWidth - 10, style.text(), mouseNowX, mouseNowY);
                UiText.paragraph(graphics, font, description, ox + 15, rowY + 16, textWidth - 10, 4, style.muted());
            });
            CycleButton<Boolean> toggle = CycleButton.onOffBuilder(option.getter().getAsBoolean())
                    .displayOnlyValue()
                    .withTooltip(value -> Tooltip.create(description))
                    .create(ox + optionWidth - TOGGLE_WIDTH - 6, rowY + (rowHeight - 18) / 2, TOGGLE_WIDTH, 18, label,
                            (button, value) -> {
                                option.setter().accept(value);
                                CwpClientSettings.save();
                            });
            addRenderableWidget(toggle);
            oy += rowHeight + 4;
        }
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double horizontal, double vertical) {
        if (!confirming() && mouseX > menuLeft() + CATEGORY_WIDTH + 20) {
            scroll = Math.max(0, scroll + (vertical < 0 ? 1 : -1));
            rebuildWidgets();
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, horizontal, vertical);
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        extractWindow(graphics, mouseX, mouseY, delta, null);
    }
}
