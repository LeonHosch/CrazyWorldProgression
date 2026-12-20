package ekuzo.crazyworldprogression.client;

import com.mojang.blaze3d.platform.InputConstants;
import ekuzo.crazyworldprogression.CrazyWorldProgression;
import ekuzo.crazyworldprogression.client.style.PanelStyle;
import ekuzo.crazyworldprogression.config.CwpModule;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * The menu bar at the top of every menu window: one tab per part of the game (only parts that are on), Q and E keys at
 * its ends. The menu opens with its own key (N), from the pause menu, or on a tab with that tab's key (J journal, O
 * party, U friends and clan). A content mod names the menu with {@link #setMenuTitle} ("Echelon menu").
 */
public final class MenuTabs {
    public static final int TAB = 22, GAP = 3, TOP = 4, PAD = 4;
    private static final String KEY = "menu.crazy-world-progression.tab.";
    private static Component menuTitle = Component.translatable("menu.crazy-world-progression.menu");
    private static KeyMapping menuKey;

    /** A tab: its id, icon, key (null: none) and what opens it ({@code parent}: where the menu returns to). */
    public record Tab(String id, ItemStack icon, Supplier<KeyMapping> key, Consumer<Screen> open) {
        public Component label() { return Component.translatable(KEY + id); }
        public Component hint() { return Component.translatable(KEY + id + ".hint"); }
        public String keyName() {
            KeyMapping mapping = key == null ? null : key.get();
            return mapping == null || mapping.isUnbound() ? "" : mapping.getTranslatedKeyMessage().getString();
        }
    }

    private MenuTabs() { }

    public static void setMenuTitle(Component title) { menuTitle = title; }

    public static Component menuTitle() { return menuTitle; }

    static void initialize() {
        menuKey = KeyMappingHelper.registerKeyMapping(new KeyMapping("key.crazy-world-progression.menu",
                InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_N, KeyMapping.Category.register(CrazyWorldProgression.id("menu"))));
        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            while (menuKey.consumeClick())
                if (client.player != null && client.gui.screen() == null) client.gui.setScreen(new CwpMenuScreen(null));
        });
    }

    /** The tabs of the parts that are on, in bar order. */
    public static List<Tab> tabs() {
        List<Tab> tabs = new ArrayList<>();
        Minecraft client = Minecraft.getInstance();
        tabs.add(new Tab("overview", new ItemStack(Items.MAP), () -> menuKey,
                parent -> client.gui.setScreen(new CwpMenuScreen(parent))));
        if (CwpModule.NPCS.enabled())
            tabs.add(new Tab("quests", new ItemStack(Items.WRITABLE_BOOK), FishingJournalScreen::openKey,
                    parent -> FishingJournalScreen.requestOpenQuests("")));
        if (CwpModule.FISHING.enabled() || CwpModule.NPCS.enabled())
            tabs.add(new Tab("journal", new ItemStack(Items.BUNDLE), FishingJournalScreen::collectionKey,
                    parent -> FishingJournalScreen.requestOpen()));
        if (CwpModule.SKILL_TREES.enabled())
            tabs.add(new Tab("skills", new ItemStack(Items.EXPERIENCE_BOTTLE), () -> null,
                    parent -> SkillTreeClient.requestOpen()));
        tabs.add(new Tab("advancements", new ItemStack(Items.GOLDEN_APPLE), () -> client.options.keyAdvancements,
                parent -> client.gui.setScreen(new AdvancementsMenuScreen(parent))));
        if (CwpModule.PORTALS.enabled())
            tabs.add(new Tab("party", new ItemStack(Items.SHIELD), PartyScreen::openKey, parent -> PartyScreen.requestOpen()));
        if (CwpModule.SOCIAL.enabled())
            tabs.add(new Tab("social", new ItemStack(Items.PLAYER_HEAD), SocialScreen::openKey,
                    parent -> SocialScreen.requestOpen()));
        if (CwpModule.PORTALS.enabled())
            tabs.add(new Tab("waypoints", new ItemStack(Items.COMPASS), () -> null,
                    parent -> client.gui.setScreen(new WaypointScreen(parent))));
        tabs.add(new Tab("settings", new ItemStack(Items.COMPARATOR), () -> null,
                parent -> client.gui.setScreen(new CwpSettingsScreen(parent))));
        return tabs;
    }

    /** The bottom of the bar: windows start below it. */
    public static int barBottom() { return TOP + TAB + PAD * 2; }

    private static int capWidth(Font font) { return Math.max(11, font.width("Q") + 6); }

    /** The bar's left edge and width. */
    private static int[] bar(Font font, int screenWidth, int count) {
        int width = PAD * 2 + count * TAB + Math.max(0, count - 1) * GAP + 2 * (capWidth(font) + 6);
        return new int[] {(screenWidth - width) / 2, width};
    }

    private static int tabX(Font font, int barLeft, int index) { return barLeft + PAD + capWidth(font) + 6 + index * (TAB + GAP); }

    static void render(GuiGraphicsExtractor graphics, Font font, int screenWidth, String current, int mouseX, int mouseY) {
        PanelStyle style = PanelStyle.get();
        List<Tab> tabs = tabs();
        int[] bar = bar(font, screenWidth, tabs.size());
        int tabY = TOP + PAD;
        style.menuBar(graphics, bar[0], TOP, bar[1], TAB + PAD * 2);
        style.keyCap(graphics, font, "Q", bar[0] + PAD + 2, tabY + 5);
        style.keyCap(graphics, font, "E", bar[0] + bar[1] - PAD - 2 - capWidth(font), tabY + 5);
        for (int index = 0; index < tabs.size(); index++) {
            Tab tab = tabs.get(index);
            int x = tabX(font, bar[0], index);
            boolean hovered = mouseX >= x && mouseX < x + TAB && mouseY >= tabY && mouseY < tabY + TAB;
            style.menuTab(graphics, x, tabY, TAB, tab.id().equals(current), hovered);
            graphics.item(tab.icon(), x + 3, tabY + 3);
            if (hovered) {
                String key = tab.keyName();
                graphics.setTooltipForNextFrame(key.isEmpty() ? tab.label()
                        : tab.label().copy().append(Component.literal(" [" + key + "]")), mouseX, mouseY);
            }
        }
    }

    /** Opens the tab under the mouse; true when the click was on the bar. */
    static boolean click(String current, int screenWidth, double mouseX, double mouseY, Screen parent) {
        Font font = Minecraft.getInstance().font;
        List<Tab> tabs = tabs();
        int[] bar = bar(font, screenWidth, tabs.size());
        if (mouseY < TOP || mouseY >= barBottom() || mouseX < bar[0] || mouseX >= bar[0] + bar[1]) return false;
        int tabY = TOP + PAD;
        for (int index = 0; index < tabs.size(); index++) {
            int x = tabX(font, bar[0], index);
            if (mouseX >= x && mouseX < x + TAB && mouseY >= tabY && mouseY < tabY + TAB && !tabs.get(index).id().equals(current))
                open(tabs.get(index), parent);
        }
        return true;
    }

    /** Q (-1) and E (+1): the tab before or after the current one, wrapping around. */
    static void cycle(String current, int direction, Screen parent) {
        List<Tab> tabs = tabs();
        int index = 0;
        for (int each = 0; each < tabs.size(); each++) if (tabs.get(each).id().equals(current)) index = each;
        open(tabs.get(Math.floorMod(index + direction, tabs.size())), parent);
    }

    static void open(Tab tab, Screen parent) {
        Minecraft.getInstance().getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.BOOK_PAGE_TURN, 1.0F));
        tab.open().accept(parent);
    }
}
