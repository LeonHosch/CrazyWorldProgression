package ekuzo.crazyworldprogression.content;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;

import java.util.function.UnaryOperator;

/**
 * Changes text values inside JSON at a small path: "pool", "definition.template", "entries[].target",
 * "entries[kind=pool].target" (only list items whose kind is pool) or "locations{}.pocket" (every value of a map).
 * A text list at the end of the path has each of its texts changed.
 */
public final class JsonPaths {
    private JsonPaths() { }

    public static void replace(JsonElement root, String path, UnaryOperator<String> change) {
        walk(root, path.split("\\."), 0, change);
    }

    private static void walk(JsonElement element, String[] segments, int index, UnaryOperator<String> change) {
        if (!(element instanceof JsonObject object)) return;
        String segment = segments[index];
        boolean last = index == segments.length - 1;
        int bracket = segment.indexOf('[');
        if (segment.endsWith("{}")) {
            JsonElement value = object.get(segment.substring(0, segment.length() - 2));
            if (!(value instanceof JsonObject map)) return;
            for (String key : map.keySet()) {
                if (last) map.add(key, changed(map.get(key), change));
                else walk(map.get(key), segments, index + 1, change);
            }
            return;
        }
        if (bracket < 0) {
            JsonElement value = object.get(segment);
            if (value == null) return;
            if (last) object.add(segment, changed(value, change));
            else walk(value, segments, index + 1, change);
            return;
        }
        String name = segment.substring(0, bracket);
        String filter = segment.substring(bracket + 1, segment.length() - 1);
        if (!(object.get(name) instanceof JsonArray array)) return;
        for (int i = 0; i < array.size(); i++) {
            JsonElement item = array.get(i);
            if (!filter.isEmpty()) {
                int equals = filter.indexOf('=');
                if (!(item instanceof JsonObject itemObject)
                        || !(itemObject.get(filter.substring(0, equals)) instanceof JsonPrimitive primitive)
                        || !primitive.getAsString().equals(filter.substring(equals + 1))) continue;
            }
            if (last) array.set(i, changed(item, change));
            else walk(item, segments, index + 1, change);
        }
    }

    private static JsonElement changed(JsonElement value, UnaryOperator<String> change) {
        if (value instanceof JsonPrimitive primitive && primitive.isString()) {
            String text = primitive.getAsString();
            return text.isEmpty() ? value : new JsonPrimitive(change.apply(text));
        }
        if (value instanceof JsonArray array) {
            JsonArray copy = new JsonArray();
            for (JsonElement item : array) copy.add(changed(item, change));
            return copy;
        }
        return value;
    }
}
