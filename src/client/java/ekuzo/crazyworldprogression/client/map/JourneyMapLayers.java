package ekuzo.crazyworldprogression.client.map;

import com.mojang.blaze3d.platform.NativeImage;
import ekuzo.crazyworldprogression.CrazyWorldProgression;
import ekuzo.crazyworldprogression.client.roads.ClientRoads;
import ekuzo.crazyworldprogression.client.roads.RouteClient;
import ekuzo.crazyworldprogression.client.roads.RoutePlanner;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongLinkedOpenHashSet;
import journeymap.api.v2.client.IClientAPI;
import journeymap.api.v2.client.display.Displayable;
import journeymap.api.v2.client.display.ImageOverlay;
import journeymap.api.v2.client.display.MarkerOverlay;
import journeymap.api.v2.client.display.PolygonOverlay;
import journeymap.api.v2.client.model.MapImage;
import journeymap.api.v2.client.model.MapPolygon;
import journeymap.api.v2.client.model.ShapeProperties;
import journeymap.api.v2.client.model.TextProperties;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;

import java.util.ArrayList;
import java.util.List;

/**
 * JourneyMap layers for roads, the active route and quests (part of {@link JourneyMapIntegration}):
 * <ul>
 *   <li>roads as image tiles of {@link RoadTiles#SIZE} blocks, redrawn only where roads changed, a few tiles per tick;</li>
 *   <li>the route the guide follows (from where the player is on it to the goal), as its own tiles over the roads;</li>
 *   <li>active quests: their goal as an icon with the quest's title, and the area a step happens in (where to search)
 *       as an outlined area; the tracked quest stands out.</li>
 * </ul>
 */
final class JourneyMapLayers {
    private static final String MOD_ID = CrazyWorldProgression.MOD_ID;
    private static final int TILES_PER_TICK = 6;
    private static final int ROUTE_REDRAW_TICKS = 20;
    private final IClientAPI api;
    private final Long2ObjectOpenHashMap<ImageOverlay> roadTiles = new Long2ObjectOpenHashMap<>();
    private final LongLinkedOpenHashSet pendingTiles = new LongLinkedOpenHashSet();
    private ClientRoads.Snapshot roadsShown;
    private final List<Displayable> routeOverlays = new ArrayList<>();
    private int routeShown = -1;
    private int routeDrawnAt = -ROUTE_REDRAW_TICKS;
    private final List<Displayable> questOverlays = new ArrayList<>();
    private String questsShown = "";
    private int ticks;

    JourneyMapLayers(IClientAPI api) { this.api = api; }

    /** Everything of CWP was removed from the map (JourneyMapIntegration redraws): draw these again too. */
    void forget() {
        roadTiles.clear();
        pendingTiles.clear();
        roadsShown = null;
        routeOverlays.clear();
        routeShown = -1;
        questOverlays.clear();
        questsShown = "";
    }

    void tick(Minecraft client, ResourceKey<Level> dimension) {
        ticks++;
        try {
            roads(dimension);
            route(dimension);
            quests(dimension);
        } catch (Exception exception) {
            CrazyWorldProgression.LOGGER.warn("Could not draw roads, route or quests on the map: {}", exception.toString());
        }
    }

    // ---- roads ----

    private void roads(ResourceKey<Level> dimension) throws Exception {
        ClientRoads.Snapshot roads = ClientRoads.snapshot();
        if (!roads.dimension().equals(dimension.identifier().toString()))
            roads = new ClientRoads.Snapshot(dimension.identifier().toString(), new Long2ObjectOpenHashMap<>(), 1, -1);
        if (roadsShown == null || !roadsShown.dimension().equals(roads.dimension())) {
            roadTiles.values().forEach(api::remove);
            roadTiles.clear();
            pendingTiles.clear();
            pendingTiles.addAll(RoadTiles.allTiles(roads.chunks()));
        } else if (roadsShown.version() != roads.version()) {
            pendingTiles.addAll(RoadTiles.changedTiles(roadsShown.chunks(), roads.chunks()));
        }
        roadsShown = roads;
        for (int drawn = 0; drawn < TILES_PER_TICK && !pendingTiles.isEmpty(); drawn++) {
            long tile = pendingTiles.removeFirstLong();
            ImageOverlay old = roadTiles.remove(tile);
            if (old != null) api.remove(old);
            int[] pixels = RoadTiles.roads(roads, tile);
            if (pixels == null) continue;
            ImageOverlay overlay = tileOverlay(dimension, tile, pixels, "Roads", 40);
            api.show(overlay);
            roadTiles.put(tile, overlay);
        }
    }

    private static ImageOverlay tileOverlay(ResourceKey<Level> dimension, long tile, int[] pixels, String group, int order) {
        NativeImage image = new NativeImage(RoadTiles.SIZE, RoadTiles.SIZE, true);
        for (int z = 0; z < RoadTiles.SIZE; z++)
            for (int x = 0; x < RoadTiles.SIZE; x++) image.setPixel(x, z, pixels[z * RoadTiles.SIZE + x]);
        int x = RoadTiles.tileX(tile) * RoadTiles.SIZE, z = RoadTiles.tileZ(tile) * RoadTiles.SIZE;
        MapImage mapImage = new MapImage(image).setBlur(false);
        ImageOverlay overlay = new ImageOverlay(MOD_ID, new BlockPos(x, 64, z),
                new BlockPos(x + RoadTiles.SIZE, 64, z + RoadTiles.SIZE), mapImage);
        overlay.setDimension(dimension);
        overlay.setOverlayGroupName(group).setDisplayOrder(order);
        return overlay;
    }

    // ---- route ----

    private void route(ResourceKey<Level> dimension) throws Exception {
        int version = RouteClient.version();
        if (version == routeShown || ticks - routeDrawnAt < ROUTE_REDRAW_TICKS) return;
        routeShown = version;
        routeDrawnAt = ticks;
        routeOverlays.forEach(api::remove);
        routeOverlays.clear();
        List<RoutePlanner.Point> route = RouteClient.route();
        var goal = ekuzo.crazyworldprogression.client.WaypointClient.active();
        if (route == null || goal == null || !goal.dimension().equals(dimension.identifier())) return;
        Long2ObjectOpenHashMap<int[]> tiles = new Long2ObjectOpenHashMap<>();
        RoadTiles.route(route, RouteClient.progress(), (tile, index, color) ->
                tiles.computeIfAbsent(tile, ignored -> new int[RoadTiles.SIZE * RoadTiles.SIZE])[index] = color);
        for (var entry : tiles.long2ObjectEntrySet()) {
            ImageOverlay overlay = tileOverlay(dimension, entry.getLongKey(), entry.getValue(), "Route", 45);
            api.show(overlay);
            routeOverlays.add(overlay);
        }
        // The goal itself.
        MapImage flag = new MapImage(MapStyle.questIcon, 0, 0, MapStyle.questIconSize, MapStyle.questIconSize,
                MapStyle.tintQuestIcon ? MapStyle.routeColor & 0xFFFFFF : 0xFFFFFF, 1.0F)
                .setDisplayWidth(18).setDisplayHeight(18).centerAnchors();
        MarkerOverlay marker = new MarkerOverlay(MOD_ID, BlockPos.containing(goal.x(), goal.y(), goal.z()), flag);
        marker.setDimension(dimension);
        marker.setOverlayGroupName("Route").setTitle("Destination").setDisplayOrder(230);
        api.show(marker);
        routeOverlays.add(marker);
    }

    // ---- quests ----

    private void quests(ResourceKey<Level> dimension) throws Exception {
        List<QuestMapData.QuestMarker> quests = QuestMapData.quests();
        String state = dimension.identifier() + "|" + quests;
        if (state.equals(questsShown)) return;
        questsShown = state;
        questOverlays.forEach(api::remove);
        questOverlays.clear();
        String here = dimension.identifier().toString();
        for (QuestMapData.QuestMarker quest : quests) {
            int color = (quest.tracked() ? MapStyle.trackedQuestColor : MapStyle.questColor) & 0xFFFFFF;
            QuestMapData.Area area = quest.area();
            if (area != null && area.dimension().equals(here)) {
                ShapeProperties shape = new ShapeProperties().setStrokeColor(color).setStrokeOpacity(0.95F)
                        .setStrokeWidth(quest.tracked() ? 3.0F : 2.0F).setFillColor(color)
                        .setFillOpacity(quest.tracked() ? 0.18F : 0.1F);
                MapPolygon outline = area.round() ? circle(area.x(), area.z(), area.sizeX(), 72) : new MapPolygon(
                        BlockPos.containing(area.x(), 64, area.z()),
                        BlockPos.containing(area.x() + area.sizeX(), 64, area.z()),
                        BlockPos.containing(area.x() + area.sizeX(), 64, area.z() + area.sizeZ()),
                        BlockPos.containing(area.x(), 64, area.z() + area.sizeZ()));
                PolygonOverlay polygon = new PolygonOverlay(MOD_ID, dimension, shape, outline);
                polygon.setOverlayGroupName("Quests").setTitle(quest.title() + ": " + quest.step())
                        .setLabel(quest.goal() == null ? quest.title() : null)
                        .setTextProperties(new TextProperties().setColor(color).setBackgroundColor(MapStyle.labelBackground)
                                .setBackgroundOpacity(MapStyle.labelBackgroundOpacity))
                        .setDisplayOrder(quest.tracked() ? 125 : 120);
                api.show(polygon);
                questOverlays.add(polygon);
            }
            QuestMapData.Goal goal = quest.goal();
            if (goal != null && goal.dimension().equals(here)) {
                MapImage icon = new MapImage(MapStyle.questIcon, 0, 0, MapStyle.questIconSize, MapStyle.questIconSize,
                        MapStyle.tintQuestIcon ? color : 0xFFFFFF, 1.0F)
                        .setDisplayWidth(quest.tracked() ? 22 : 18).setDisplayHeight(quest.tracked() ? 22 : 18).centerAnchors();
                MarkerOverlay marker = new MarkerOverlay(MOD_ID, BlockPos.containing(goal.x(), goal.y(), goal.z()), icon);
                marker.setDimension(dimension);
                marker.setOverlayGroupName("Quests").setLabel(quest.title()).setTitle(quest.title() + ": " + quest.step())
                        .setTextProperties(new TextProperties().setColor(color).setOffsetY(14)
                                .setBackgroundColor(MapStyle.labelBackground).setBackgroundOpacity(MapStyle.labelBackgroundOpacity))
                        .setDisplayOrder(quest.tracked() ? 225 : 220);
                api.show(marker);
                questOverlays.add(marker);
            }
        }
    }

    static MapPolygon circle(double x, double z, double radius, int points) {
        List<BlockPos> ring = new ArrayList<>(points);
        for (int k = 0; k < points; k++) {
            double angle = k * Math.PI * 2 / points;
            ring.add(BlockPos.containing(x + Math.cos(angle) * radius, 64, z + Math.sin(angle) * radius));
        }
        return new MapPolygon(ring);
    }

    static ResourceKey<Level> dimension(String id) {
        return ResourceKey.create(Registries.DIMENSION, Identifier.parse(id));
    }
}
