package ekuzo.crazyworldprogression.client.map;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;

import java.util.ArrayList;
import java.util.List;

/**
 * Where the player's active quests lead, for maps: each quest's goal (the guide's target: a place or an NPC) and the
 * area its current step happens in (where to search; the server already moved it by shown_at). Read from the quest
 * list the server sends with every change.
 */
public final class QuestMapData {
    /** One active quest; {@code goal} or {@code area} may be null. */
    public record QuestMarker(String id, String title, String step, boolean tracked, Goal goal, Area area) { }

    public record Goal(String dimension, double x, double y, double z, String label) { }

    /** A circle ({@code round}: centre x, z, radius sizeX) or a box (corner x, z, size sizeX by sizeZ). */
    public record Area(String dimension, boolean round, double x, double z, double sizeX, double sizeZ) {
        public double centerX() { return round ? x : x + sizeX / 2; }

        public double centerZ() { return round ? z : z + sizeZ / 2; }
    }

    private static volatile List<QuestMarker> quests = List.of();
    private static int version;
    private static boolean registered;

    private QuestMapData() { }

    public static List<QuestMarker> quests() { return quests; }

    /** Changes with every new quest list, so maps can redraw. */
    public static int version() { return version; }

    /** Called with every quest list (FishingJournalScreen). */
    public static void read(JsonObject root) {
        if (!registered) {
            registered = true;
            ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> {
                quests = List.of();
                version++;
            });
        }
        String tracked = root.has("tracked") ? root.get("tracked").getAsString() : "";
        List<QuestMarker> found = new ArrayList<>();
        for (JsonElement element : root.getAsJsonArray("quests")) {
            JsonObject quest = element.getAsJsonObject();
            if (!quest.has("map")) continue;
            JsonObject map = quest.getAsJsonObject("map");
            Goal goal = null;
            if (map.has("goal")) {
                JsonObject g = map.getAsJsonObject("goal");
                goal = new Goal(g.get("dimension").getAsString(), g.get("x").getAsDouble(), g.get("y").getAsDouble(),
                        g.get("z").getAsDouble(), g.get("label").getAsString());
            }
            Area area = null;
            if (map.has("area")) {
                JsonObject a = map.getAsJsonObject("area");
                area = new Area(a.get("dimension").getAsString(), a.get("round").getAsBoolean(), a.get("x").getAsDouble(),
                        a.get("z").getAsDouble(), a.get("size_x").getAsDouble(), a.get("size_z").getAsDouble());
            }
            if (goal == null && area == null) continue;
            String id = quest.get("id").getAsString();
            found.add(new QuestMarker(id, quest.get("title").getAsString(),
                    quest.has("step") ? quest.get("step").getAsString() : "", id.equals(tracked), goal, area));
        }
        if (!found.equals(quests)) {
            quests = List.copyOf(found);
            version++;
        }
    }
}
