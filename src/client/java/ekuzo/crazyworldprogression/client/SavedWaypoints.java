package ekuzo.crazyworldprogression.client;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import ekuzo.crazyworldprogression.CrazyWorldProgression;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.resources.Identifier;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * The places a player saved for the coordinate guide, with their own names. They are kept on this computer only, one
 * list per server (by address) or single-player world (by folder), in config/crazy-world-progression/waypoints.json.
 */
public final class SavedWaypoints {
    private static final Path FILE = FabricLoader.getInstance().getConfigDir().resolve("crazy-world-progression").resolve("waypoints.json");
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    /** Longest name; names cannot hold the characters the chat form uses ([ ] :). */
    public static final int NAME_LENGTH = 32;

    public record Point(String name, Identifier dimension, double x, double y, double z) {
        public int blockX() { return (int) Math.floor(x); }

        public int blockY() { return (int) Math.floor(y); }

        public int blockZ() { return (int) Math.floor(z); }
    }

    private static JsonObject data;

    private SavedWaypoints() { }

    /** The current world's key: "server:address" or "world:folder"; null when not in a world. */
    private static String worldKey() {
        Minecraft client = Minecraft.getInstance();
        if (client.level == null) return null;
        if (client.getSingleplayerServer() != null)
            return "world:" + client.getSingleplayerServer().getWorldData().getLevelName();
        ServerData server = client.getCurrentServer();
        return server == null ? "unknown" : "server:" + server.ip.toLowerCase(Locale.ROOT);
    }

    private static JsonObject data() {
        if (data != null) return data;
        data = new JsonObject();
        if (Files.isRegularFile(FILE)) {
            try {
                data = JsonParser.parseString(Files.readString(FILE, StandardCharsets.UTF_8)).getAsJsonObject();
            } catch (IOException | RuntimeException exception) {
                CrazyWorldProgression.LOGGER.warn("Could not read saved waypoints", exception);
            }
        }
        return data;
    }

    /** The current world's saved places, in the order they were saved. */
    public static List<Point> list() {
        String key = worldKey();
        List<Point> points = new ArrayList<>();
        if (key == null || !data().has(key)) return points;
        for (JsonElement element : data().getAsJsonArray(key)) {
            try {
                JsonObject point = element.getAsJsonObject();
                points.add(new Point(point.get("name").getAsString(), Identifier.parse(point.get("dimension").getAsString()),
                        point.get("x").getAsDouble(), point.get("y").getAsDouble(), point.get("z").getAsDouble()));
            } catch (RuntimeException ignored) {
                // A broken entry (edited by hand) is skipped.
            }
        }
        return points;
    }

    /** Replaces the current world's list. */
    public static void store(List<Point> points) {
        String key = worldKey();
        if (key == null) return;
        JsonArray array = new JsonArray();
        for (Point point : points) {
            JsonObject entry = new JsonObject();
            entry.addProperty("name", point.name());
            entry.addProperty("dimension", point.dimension().toString());
            entry.addProperty("x", point.x());
            entry.addProperty("y", point.y());
            entry.addProperty("z", point.z());
            array.add(entry);
        }
        data().add(key, array);
        try {
            Files.createDirectories(FILE.getParent());
            Files.writeString(FILE, GSON.toJson(data()), StandardCharsets.UTF_8);
        } catch (IOException exception) {
            CrazyWorldProgression.LOGGER.warn("Could not save waypoints", exception);
        }
    }

    /** A name as it can be saved and shared: without [ ] : and at most {@link #NAME_LENGTH} characters. */
    public static String cleanName(String name) {
        String clean = name.replaceAll("[\\[\\]:§]", "").strip();
        return clean.length() > NAME_LENGTH ? clean.substring(0, NAME_LENGTH).strip() : clean;
    }

    /** The chat text for a saved place: "[Name: x, y, z]" (plus the dimension outside the overworld). */
    public static String chatText(Point point) {
        String coordinates = CoordinateLinks.format(point.dimension(), point.blockX(), point.blockY(), point.blockZ());
        return "[" + point.name() + ": " + coordinates.substring(1);
    }
}
