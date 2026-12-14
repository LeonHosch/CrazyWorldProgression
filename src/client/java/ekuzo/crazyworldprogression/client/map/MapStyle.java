package ekuzo.crazyworldprogression.client.map;

import ekuzo.crazyworldprogression.CrazyWorldProgression;
import net.minecraft.resources.Identifier;

/**
 * Colors and icons CWP's map layers use (roads, the active route, quests). A content mod sets its own look in its
 * client initializer, for example a parchment-and-ink style. Colors are ARGB.
 */
public final class MapStyle {
    /** Road blocks, and the darker edge drawn around roads. */
    public static int roadColor = 0xFFC8A46A, roadEdgeColor = 0xFF5E4024;
    /** The planned route (the walked part is not drawn), and its outline. */
    public static int routeColor = 0xFFFFD23F, routeEdgeColor = 0xFF8A1C10;
    /** Quest goals and areas; the tracked quest uses {@link #trackedQuestColor}. */
    public static int questColor = 0xFFE8C547, trackedQuestColor = 0xFFFF8A2E;
    /** Quest goal icon: a square texture of {@code questIconSize} pixels; tinted with the quest color when {@code tintQuestIcon}. */
    public static Identifier questIcon = CrazyWorldProgression.id("textures/map/quest.png");
    public static int questIconSize = 16;
    public static boolean tintQuestIcon = true;
    /** Text under markers: its color comes from the marker, this is the background behind it. */
    public static int labelBackground = 0x000000;
    public static float labelBackgroundOpacity = 0.4F;

    private MapStyle() { }
}
