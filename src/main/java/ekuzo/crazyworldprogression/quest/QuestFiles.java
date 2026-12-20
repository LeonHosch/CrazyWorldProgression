package ekuzo.crazyworldprogression.quest;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import ekuzo.crazyworldprogression.config.DefinitionFolder;
import net.minecraft.server.MinecraftServer;
import org.yaml.snakeyaml.DumperOptions;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;
import org.yaml.snakeyaml.nodes.Tag;
import org.yaml.snakeyaml.representer.Representer;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Reading and writing quest files (config/cwp/quests/ID.yml) for the in-game quest editor: the raw text for the file
 * editor, the fields as a map for the form and the graph, and saving either one. Every save is parsed as a quest first,
 * so a broken quest is never written; after writing, the quests are reloaded.
 */
public final class QuestFiles {
    /** Graph positions of the editor (ignored by the quest parser): editor: {nodes: {step_id: [x, y], ...}}. */
    public static final String EDITOR_KEY = "editor";
    public static final int MAX_SOURCE_LENGTH = 65_536;

    private QuestFiles() { }

    /** The quest's file, or where a new quest with this ID is written. */
    public static Path file(String questId) {
        Path loaded = QuestService.DEFINITIONS.file(questId);
        return loaded != null ? loaded : QuestService.DEFINITIONS.directory().resolve(questId + ".yml");
    }

    public static boolean exists(String questId) {
        return QuestService.DEFINITIONS.get(questId) != null || Files.isRegularFile(file(questId));
    }

    /** The file's text, or a small starting quest when there is no file yet. */
    public static String source(String questId) {
        Path file = file(questId);
        try {
            if (Files.isRegularFile(file)) return Files.readString(file, StandardCharsets.UTF_8);
        } catch (IOException exception) {
            throw new IllegalStateException("Could not read " + file.getFileName() + ": " + exception.getMessage(), exception);
        }
        return starter(questId);
    }

    /** A new quest: one talk step, so it parses. */
    public static String starter(String questId) {
        return "id: " + questId + "\n"
                + "title: " + questId.replace('_', ' ') + "\n"
                + "description: \"\"\n"
                + "repeatable: false\n"
                + "steps:\n"
                + "  - id: first_step\n"
                + "    text: Do something\n"
                + "    type: script\n";
    }

    /** The file's fields in file order (a new map for a new quest). */
    public static Map<String, Object> fields(String questId) {
        return load(source(questId));
    }

    public static Map<String, Object> load(String text) {
        Object root = new Yaml(new SafeConstructor(new LoaderOptions())).load(text);
        Map<String, Object> fields = new LinkedHashMap<>();
        if (root == null) return fields;
        if (!(root instanceof Map<?, ?> map)) throw new IllegalArgumentException("the file must be a map of fields");
        map.forEach((key, value) -> fields.put(String.valueOf(key), value));
        return fields;
    }

    /** The fields as YAML text, in block style with two-space indents. */
    public static String dump(Map<String, Object> fields) {
        DumperOptions options = new DumperOptions();
        options.setDefaultFlowStyle(DumperOptions.FlowStyle.BLOCK);
        options.setIndent(2);
        options.setIndicatorIndent(2);
        options.setIndentWithIndicator(true);
        options.setWidth(160);
        options.setSplitLines(false);
        options.setPrettyFlow(false);
        return new Yaml(new CompactRepresenter(options), options).dump(fields);
    }

    /** Locations and short lists of plain values on one line: {x: 1, y: 64, z: 2}, [a, b]. */
    private static final class CompactRepresenter extends Representer {
        CompactRepresenter(DumperOptions options) {
            super(options);
            multiRepresenters.put(Map.class, data -> {
                Map<?, ?> map = (Map<?, ?>) data;
                // Only coordinates: content packs rename IDs line by line (YamlRefs), so maps with IDs stay in blocks.
                boolean flat = map.size() <= 6 && map.entrySet().stream().allMatch(entry -> entry.getValue() instanceof Number
                        || "dimension".equals(entry.getKey()) && entry.getValue() instanceof String);
                return representMapping(Tag.MAP, map, flat ? DumperOptions.FlowStyle.FLOW : DumperOptions.FlowStyle.BLOCK);
            });
            multiRepresenters.put(List.class, data -> {
                List<?> list = (List<?>) data;
                boolean flat = list.size() <= 8 && list.stream().allMatch(QuestFiles::plain);
                return representSequence(Tag.SEQ, list, flat ? DumperOptions.FlowStyle.FLOW : DumperOptions.FlowStyle.BLOCK);
            });
        }
    }

    private static boolean plain(Object value) {
        return value instanceof Number || value instanceof Boolean
                || value instanceof String text && text.length() <= 40 && !text.contains("\n");
    }

    /**
     * Checks the text as the quest {@code questId} and writes it (a different id in the text is refused: the file name
     * and the id stay the same). Reloads the quests and returns the saved quest.
     */
    public static QuestDefinition save(MinecraftServer server, String questId, String text) {
        if (text == null || text.length() > MAX_SOURCE_LENGTH)
            throw new IllegalArgumentException("The quest file is missing or longer than " + MAX_SOURCE_LENGTH + " characters");
        QuestDefinition quest;
        try {
            quest = QuestService.DEFINITIONS.parse(text, questId);
        } catch (RuntimeException exception) {
            throw new IllegalArgumentException("Not saved: " + message(exception), exception);
        }
        if (!quest.id().equals(questId))
            throw new IllegalArgumentException("Not saved: the id must stay " + questId + " (make a new quest for another id)");
        Path file = file(questId);
        try {
            Files.createDirectories(file.getParent());
            Path temporary = file.resolveSibling(file.getFileName() + ".tmp");
            Files.writeString(temporary, text, StandardCharsets.UTF_8);
            Files.move(temporary, file, java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                    java.nio.file.StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException exception) {
            throw new IllegalStateException("Could not write " + file.getFileName() + ": " + exception.getMessage(), exception);
        }
        QuestService.reload(server);
        return quest;
    }

    /** Saves the fields (rewritten as YAML: comments in the file are not kept). */
    public static QuestDefinition save(MinecraftServer server, String questId, Map<String, Object> fields) {
        Map<String, Object> copy = new LinkedHashMap<>();
        copy.put("id", questId);
        fields.forEach((key, value) -> { if (!key.equals("id")) copy.put(key, value); });
        return save(server, questId, dump(copy));
    }

    /** Deletes the quest's file and reloads. */
    public static void delete(MinecraftServer server, String questId) {
        Path file = QuestService.DEFINITIONS.file(questId);
        if (file == null) throw new IllegalArgumentException("Unknown quest: " + questId);
        try {
            Files.deleteIfExists(file);
        } catch (IOException exception) {
            throw new IllegalStateException("Could not delete " + file.getFileName() + ": " + exception.getMessage(), exception);
        }
        QuestService.reload(server);
    }

    public static boolean validId(String questId) {
        return questId != null && DefinitionFolder.SAFE_ID.matcher(questId).matches() && !questId.contains("/");
    }

    private static String message(Throwable exception) {
        Throwable cause = exception;
        while (cause.getCause() != null && cause.getMessage() == null) cause = cause.getCause();
        return cause.getMessage() == null ? cause.getClass().getSimpleName() : cause.getMessage();
    }

    // ---- YAML values <-> JSON, for the graph editor ----

    public static JsonElement toJson(Object value) {
        if (value == null) return JsonNull.INSTANCE;
        if (value instanceof Map<?, ?> map) {
            JsonObject object = new JsonObject();
            map.forEach((key, item) -> object.add(String.valueOf(key), toJson(item)));
            return object;
        }
        if (value instanceof List<?> list) {
            JsonArray array = new JsonArray();
            list.forEach(item -> array.add(toJson(item)));
            return array;
        }
        if (value instanceof Boolean flag) return new JsonPrimitive(flag);
        if (value instanceof Number number) return new JsonPrimitive(number);
        return new JsonPrimitive(String.valueOf(value));
    }

    /** JSON back to plain YAML values; whole numbers become integers. */
    public static Object fromJson(JsonElement element) {
        if (element == null || element.isJsonNull()) return null;
        if (element.isJsonObject()) {
            Map<String, Object> map = new LinkedHashMap<>();
            for (Map.Entry<String, JsonElement> entry : element.getAsJsonObject().entrySet()) {
                Object value = fromJson(entry.getValue());
                if (value != null) map.put(entry.getKey(), value);
            }
            return map;
        }
        if (element.isJsonArray()) {
            List<Object> list = new ArrayList<>();
            for (JsonElement item : element.getAsJsonArray()) {
                Object value = fromJson(item);
                if (value != null) list.add(value);
            }
            return list;
        }
        JsonPrimitive primitive = element.getAsJsonPrimitive();
        if (primitive.isBoolean()) return primitive.getAsBoolean();
        if (primitive.isNumber()) {
            double number = primitive.getAsDouble();
            if (number == Math.rint(number) && Math.abs(number) < 1e15) {
                long whole = (long) number;
                return whole == (int) whole ? (Object) (int) whole : (Object) whole;
            }
            return number;
        }
        return primitive.getAsString();
    }
}
