package ekuzo.crazyworldprogression.client.map;

import ekuzo.crazyworldprogression.CrazyWorldProgression;
import journeymap.api.v2.client.IClientAPI;
import journeymap.api.v2.common.waypoint.Waypoint;

import java.util.List;

/**
 * No death waypoints: JourneyMap's death waypoint events are cancelled ({@link JourneyMapIntegration}), its
 * "create deathpoints" option is switched off, and death waypoints it made before are deleted. Telling them apart needs
 * JourneyMap internals ({@code ClientWaypointImpl.isDeathPoint}, {@code WaypointProperties.createDeathpoints}) through
 * reflection: if those change in a JourneyMap update, this quietly does nothing more than the events do.
 */
final class DeathPoints {
    private static boolean optionOff, failed;

    private DeathPoints() { }

    static void removeAll(IClientAPI api) {
        if (failed) return;
        try {
            if (!optionOff) optionOff = switchOptionOff();
            List<? extends Waypoint> waypoints = api.getAllWaypoints();
            if (waypoints == null) return;
            int removed = 0;
            for (Waypoint waypoint : List.copyOf(waypoints)) {
                if (!isDeathPoint(waypoint)) continue;
                api.removeWaypoint(waypoint.getModId(), waypoint);
                removed++;
            }
            if (removed > 0) CrazyWorldProgression.LOGGER.info("Removed {} JourneyMap death waypoints", removed);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError exception) {
            failed = true;
            CrazyWorldProgression.LOGGER.warn("Could not remove JourneyMap death waypoints: {}", exception.toString());
        }
    }

    private static boolean isDeathPoint(Waypoint waypoint) throws ReflectiveOperationException {
        try {
            return (Boolean) waypoint.getClass().getMethod("isDeathPoint").invoke(waypoint);
        } catch (NoSuchMethodException exception) {
            return false;
        }
    }

    /** JourneyMap's waypoint option "create deathpoints" off (it is checked again before every death). */
    private static boolean switchOptionOff() throws ReflectiveOperationException {
        Object journeyMap = Class.forName("journeymap.client.JourneymapClient").getMethod("getInstance").invoke(null);
        if (journeyMap == null) return false;
        Object properties = journeyMap.getClass().getMethod("getWaypointProperties").invoke(journeyMap);
        if (properties == null) return false;
        Object field = properties.getClass().getField("createDeathpoints").get(properties);
        if (Boolean.FALSE.equals(field.getClass().getMethod("get").invoke(field))) return true;
        field.getClass().getMethod("set", Object.class).invoke(field, Boolean.FALSE);
        properties.getClass().getMethod("save").invoke(properties);
        return true;
    }
}
