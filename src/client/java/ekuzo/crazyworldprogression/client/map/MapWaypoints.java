package ekuzo.crazyworldprogression.client.map;

import ekuzo.crazyworldprogression.CrazyWorldProgression;
import journeymap.api.v2.common.event.common.WaypointEvent;

/** Keeps players from making JourneyMap waypoints: CWP's guide (Navigate here, coordinate links) replaces them. */
final class MapWaypoints {
    private MapWaypoints() { }

    static void refuse(WaypointEvent event) {
        try {
            if (event.getContext() != WaypointEvent.Context.CREATE) return;
            String mod = event.getWaypoint() == null ? null : event.getWaypoint().getModId();
            // Waypoints other mods make on purpose stay; JourneyMap's own (made by the player) are refused.
            if (mod == null || mod.isBlank() || mod.equals("journeymap") || mod.equals(CrazyWorldProgression.MOD_ID)) event.cancel();
        } catch (RuntimeException ignored) {
            // A JourneyMap that changed its waypoint events: nothing to refuse.
        }
    }
}
