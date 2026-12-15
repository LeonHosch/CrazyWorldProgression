package ekuzo.crazyworldprogression.client.map;

import ekuzo.crazyworldprogression.CrazyWorldProgression;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenMouseEvents;
import net.fabricmc.fabric.api.client.screen.v1.Screens;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundEvents;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;

/**
 * The fullscreen JourneyMap's toolbar: JourneyMap's own buttons along the top (map types, entity and radar toggles,
 * grid, keys, the menu with waypoints, options, themes, ...) are taken off the screen, and CWP's {@link MapLayers}
 * toggles take their place in the top middle. Only the zoom bar on the left and the close button stay.
 *
 * <p>JourneyMap keeps those buttons in private fields of its {@code Fullscreen} screen; they are found by reflection
 * and removed from the screen's widgets before every frame (JourneyMap may make them again on a resize or theme
 * change). If its internals change, its buttons simply stay and the toggles are drawn anyway. How the toggles look
 * can be replaced by a content mod ({@link #setStyle}).
 */
public final class JourneyMapToolbar {
    /** Draws the toolbar: a plate behind all buttons, then each button (its icon is drawn after it). */
    public interface Style {
        void plate(GuiGraphicsExtractor graphics, int x, int y, int width, int height);

        void button(GuiGraphicsExtractor graphics, int x, int y, int size, boolean shown, boolean hovered);

        /** Color the icon is tinted with (ARGB); dimmed while the layer is hidden. */
        default int iconColor(boolean shown, boolean hovered) { return shown ? 0xFFFFFFFF : hovered ? 0xFFB0B0B0 : 0xFF707070; }
    }

    /** CWP's plain look: dark slate buttons, a golden edge on shown layers. */
    public static final Style DEFAULT_STYLE = new Style() {
        @Override public void plate(GuiGraphicsExtractor graphics, int x, int y, int width, int height) {
            graphics.fill(x, y, x + width, y + height, 0xC0101418);
            graphics.outline(x, y, width, height, 0xFF3A4048);
        }

        @Override public void button(GuiGraphicsExtractor graphics, int x, int y, int size, boolean shown, boolean hovered) {
            graphics.fill(x, y, x + size, y + size, hovered ? 0xFF3A4450 : 0xFF232A31);
            graphics.outline(x, y, size, size, shown ? 0xFFE0B84A : 0xFF4A525C);
        }
    };

    private static final String FULLSCREEN = "journeymap.client.ui.fullscreen.Fullscreen";
    /** JourneyMap's toolbars and buttons that go (fields of its Fullscreen screen). */
    private static final String[] HIDDEN = {
            "mapTypeToolbar", "optionsToolbar", "menuToolbar", "addonToolbar",
            "buttonDay", "buttonNight", "buttonTopo", "buttonBiome", "buttonLayers", "buttonCaves", "buttonAlert",
            "buttonOptions", "buttonTheme", "buttonWaypointManager", "buttonMobs", "buttonAnimals", "buttonPets",
            "buttonVillagers", "buttonPlayers", "buttonGrid", "buttonKeys", "buttonAutomap", "buttonSavemap",
            "buttonDeletemap", "buttonDisable", "buttonColorPalette", "buttonBrowser", "buttonAbout"};
    private static final int SIZE = 22, GAP = 4, PAD = 5, TOP = 6;
    /**
     * The screen events each Fullscreen screen was hooked on. Fabric makes new events for a screen each time it is
     * initialized (also when the window is resized or the map reopened), so the hooks are added again whenever they changed.
     */
    private static final Map<Screen, Object> HOOKED = new WeakHashMap<>();
    private static final List<Field> FIELDS = new ArrayList<>();
    private static Style style = DEFAULT_STYLE;
    private static boolean fieldsFound, warned;

    private JourneyMapToolbar() { }

    public static void setStyle(Style newStyle) { style = newStyle == null ? DEFAULT_STYLE : newStyle; }

    static void register() {
        ScreenEvents.AFTER_INIT.register((client, screen, width, height) -> {
            if (!screen.getClass().getName().equals(FULLSCREEN)) return;
            Object events = ScreenEvents.afterExtract(screen);
            if (HOOKED.get(screen) == events) return;
            HOOKED.put(screen, events);
            ScreenEvents.beforeExtract(screen).register((shown, graphics, mouseX, mouseY, delta) -> removeJourneyMapButtons(shown));
            ScreenEvents.afterExtract(screen).register((shown, graphics, mouseX, mouseY, delta) -> draw(shown, graphics, mouseX, mouseY));
            ScreenMouseEvents.allowMouseClick(screen).register((shown, event) -> {
                if (event.button() != 0) return true;
                MapLayers.Layer layer = layerAt(shown, event.x(), event.y());
                if (layer == null) return true;
                MapLayers.toggle(layer.id());
                Minecraft.getInstance().getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.UI_BUTTON_CLICK, 1.0F));
                return false;
            });
        });
    }

    private static void removeJourneyMapButtons(Screen screen) {
        try {
            if (!fieldsFound) {
                fieldsFound = true;
                for (String name : HIDDEN) {
                    try {
                        Field field = screen.getClass().getDeclaredField(name);
                        field.setAccessible(true);
                        FIELDS.add(field);
                    } catch (NoSuchFieldException ignored) {
                        // Another JourneyMap version: that one stays.
                    }
                }
            }
            Set<Object> hidden = Collections.newSetFromMap(new IdentityHashMap<>());
            for (Field field : FIELDS) {
                Object widget = field.get(screen);
                if (widget != null) hidden.add(widget);
            }
            if (!hidden.isEmpty()) Screens.getWidgets(screen).removeIf(hidden::contains);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError exception) {
            if (!warned) {
                warned = true;
                CrazyWorldProgression.LOGGER.warn("Could not take JourneyMap's toolbar buttons away: {}", exception.toString());
            }
        }
    }

    private static int left(Screen screen, int count) { return (screen.width - width(count)) / 2; }

    private static int width(int count) { return count * SIZE + Math.max(0, count - 1) * GAP + PAD * 2; }

    private static MapLayers.Layer layerAt(Screen screen, double mouseX, double mouseY) {
        List<MapLayers.Layer> layers = MapLayers.all();
        int x = left(screen, layers.size()) + PAD, y = TOP + PAD;
        if (mouseY < y || mouseY >= y + SIZE) return null;
        for (MapLayers.Layer layer : layers) {
            if (mouseX >= x && mouseX < x + SIZE) return layer;
            x += SIZE + GAP;
        }
        return null;
    }

    private static void draw(Screen screen, GuiGraphicsExtractor graphics, int mouseX, int mouseY) {
        List<MapLayers.Layer> layers = MapLayers.all();
        if (layers.isEmpty()) return;
        int x = left(screen, layers.size());
        MapLayers.Layer hovered = layerAt(screen, mouseX, mouseY);
        try {
            style.plate(graphics, x, TOP, width(layers.size()), SIZE + PAD * 2);
            x += PAD;
            for (MapLayers.Layer layer : layers) {
                boolean shown = MapLayers.shown(layer.id()), over = layer == hovered;
                style.button(graphics, x, TOP + PAD, SIZE, shown, over);
                int inset = (SIZE - 16) / 2;
                graphics.blit(RenderPipelines.GUI_TEXTURED, layer.icon(), x + inset, TOP + PAD + inset, 0, 0, 16, 16,
                        layer.iconSize(), layer.iconSize(), layer.iconSize(), layer.iconSize(), style.iconColor(shown, over));
                x += SIZE + GAP;
            }
        } catch (RuntimeException exception) {
            CrazyWorldProgression.LOGGER.warn("Map toolbar style failed, using CWP's: {}", exception.toString());
            style = DEFAULT_STYLE;
        }
        if (hovered != null) {
            // Drawn here, right under the button: JourneyMap's screen does not show deferred tooltips of other mods.
            boolean shown = MapLayers.shown(hovered.id());
            var font = Minecraft.getInstance().font;
            Component name = hovered.name();
            Component state = Component.translatable(shown ? "map.crazy-world-progression.layer.shown"
                    : "map.crazy-world-progression.layer.hidden");
            int width = Math.max(font.width(name), font.width(state)) + 8, height = 23;
            int tipX = Math.max(2, Math.min(screen.width - width - 2, mouseX - width / 2)), tipY = TOP + PAD * 2 + SIZE + 4;
            graphics.fill(tipX - 1, tipY - 1, tipX + width + 1, tipY + height + 1, 0xFF120C06);
            graphics.fill(tipX, tipY, tipX + width, tipY + height, 0xF0281A0E);
            graphics.outline(tipX, tipY, width, height, 0xFF7A5E14);
            graphics.text(font, name, tipX + 4, tipY + 3, 0xFFF4E2B4);
            graphics.text(font, state, tipX + 4, tipY + 13, shown ? 0xFF8FD48A : 0xFFA89880);
        }
    }
}
