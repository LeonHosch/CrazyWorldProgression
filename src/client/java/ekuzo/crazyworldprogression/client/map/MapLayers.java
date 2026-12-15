package ekuzo.crazyworldprogression.client.map;

import ekuzo.crazyworldprogression.CrazyWorldProgression;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.function.Supplier;

/**
 * Map layers a player can switch on and off (no map mod classes here). Each layer is one toggle button in the
 * fullscreen map's toolbar and hides or shows its overlays on the fullscreen map and the minimap. The choice is kept per
 * client in {@code config/crazy-world-progression-map-layers.properties}.
 *
 * <p>CWP registers {@link #BOSS_ARENAS} (landmarks), {@link #PORTALS} and {@link #SAFE_ZONES} (bonus areas). A content
 * mod registers its own in its client initializer, with {@link #register} and, for layers CWP does not draw itself,
 * {@link #setFeatures} (areas and markers CWP's JourneyMap integration draws). Later layers (player shops per
 * profession, for example) are just more registrations.
 */
public final class MapLayers {
    public static final String BOSS_ARENAS = "boss_arenas";
    public static final String PORTALS = "portals";
    public static final String SAFE_ZONES = "safe_zones";
    public static final String PLAYERS = "players";
    private static final Path FILE = FabricLoader.getInstance().getConfigDir().resolve("crazy-world-progression-map-layers.properties");
    private static final Map<String, Layer> LAYERS = new LinkedHashMap<>();
    private static final Map<String, Supplier<List<Feature>>> FEATURES = new LinkedHashMap<>();
    private static Properties saved;
    private static int version;

    /**
     * One toggle: {@code icon} a square texture of {@code iconSize} pixels (drawn at 16x16), {@code order} its place in
     * the toolbar (lower first), {@code defaultOn} whether it starts shown.
     */
    public record Layer(String id, Component name, Identifier icon, int iconSize, int order, boolean defaultOn) { }

    /**
     * Something a content mod's layer shows: a circle ({@code round}, radius {@code sizeX}) or {@code sizeX} by
     * {@code sizeZ} rectangle around (x, z), drawn in {@code color} (RGB); with {@code sizeX} 0 only a marker. An
     * {@code icon} (may be null) is drawn in the middle with the {@code label} under it.
     */
    public record Feature(String id, String dimension, boolean round, double x, double z, double sizeX, double sizeZ,
                          int color, String label, Identifier icon, int iconSize) { }

    private MapLayers() { }

    static {
        register(new Layer(BOSS_ARENAS, Component.translatable("map.crazy-world-progression.layer.boss_arenas"),
                CrazyWorldProgression.id("textures/map/layer_boss_arenas.png"), 16, 100, true));
        register(new Layer(PORTALS, Component.translatable("map.crazy-world-progression.layer.portals"),
                CrazyWorldProgression.id("textures/map/layer_portals.png"), 16, 200, true));
        register(new Layer(SAFE_ZONES, Component.translatable("map.crazy-world-progression.layer.safe_zones"),
                CrazyWorldProgression.id("textures/map/layer_safe_zones.png"), 16, 400, true));
        register(new Layer(PLAYERS, Component.translatable("map.crazy-world-progression.layer.players"),
                CrazyWorldProgression.id("textures/map/layer_players.png"), 16, 500, true));
    }

    /** Adds a layer, or replaces the one with the same id (to change its name or icon). */
    public static synchronized void register(Layer layer) {
        LAYERS.put(layer.id(), layer);
        version++;
    }

    /** What a content mod's layer shows; asked again on every map refresh (twice a second). */
    public static synchronized void setFeatures(String layer, Supplier<List<Feature>> features) {
        FEATURES.put(layer, features);
        version++;
    }

    /** The layers in toolbar order. */
    public static synchronized List<Layer> all() {
        List<Layer> list = new ArrayList<>(LAYERS.values());
        list.sort(Comparator.comparingInt(Layer::order));
        return list;
    }

    /** The layers with features of their own and those features, for shown layers only. */
    public static Map<String, List<Feature>> shownFeatures() {
        Map<String, Supplier<List<Feature>>> sources;
        synchronized (MapLayers.class) { sources = new LinkedHashMap<>(FEATURES); }
        Map<String, List<Feature>> out = new LinkedHashMap<>();
        sources.forEach((id, source) -> {
            if (!shown(id)) return;
            try { out.put(id, List.copyOf(source.get())); }
            catch (RuntimeException exception) { out.put(id, List.of()); }
        });
        return out;
    }

    /** Whether the layer is shown (unknown layers are). */
    public static synchronized boolean shown(String id) {
        Layer layer = LAYERS.get(id);
        String value = saved().getProperty(id);
        if (value == null) return layer == null || layer.defaultOn();
        return Boolean.parseBoolean(value);
    }

    public static synchronized void setShown(String id, boolean shown) {
        saved().setProperty(id, String.valueOf(shown));
        version++;
        save();
    }

    public static void toggle(String id) { setShown(id, !shown(id)); }

    /** Changes whenever a layer is added or switched, so a map can redraw. */
    public static synchronized int version() { return version; }

    private static Properties saved() {
        if (saved != null) return saved;
        saved = new Properties();
        if (Files.isRegularFile(FILE)) {
            try (InputStream stream = Files.newInputStream(FILE)) {
                saved.load(stream);
            } catch (IOException | IllegalArgumentException exception) {
                saved = new Properties();
            }
        }
        return saved;
    }

    private static void save() {
        try {
            Files.createDirectories(FILE.getParent());
            try (OutputStream stream = Files.newOutputStream(FILE)) {
                saved.store(stream, "Map layers shown on this client (fullscreen map toolbar)");
            }
        } catch (IOException exception) {
            CrazyWorldProgression.LOGGER.warn("Could not save the map layers: {}", exception.toString());
        }
    }
}
