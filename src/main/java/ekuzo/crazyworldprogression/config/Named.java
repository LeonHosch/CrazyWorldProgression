package ekuzo.crazyworldprogression.config;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Names instead of IDs in game. A suggestion (panel field, dropdown, quest graph, script values) can carry a name:
 * "id" + {@link #SEPARATOR} + "name". The game shows the name and saves the ID; typing either finds the entry. Two
 * entries with the same name show "Name (id)" so every shown name stays unique.
 */
public final class Named {
    /** Between the ID and the name of one suggestion (a control character no ID or name contains). */
    public static final char SEPARATOR = '\u001F';

    private Named() { }

    /** One suggestion for an ID and its name (just the ID when the name is blank or the same). */
    public static String of(String id, String name) {
        return name == null || name.isBlank() || name.equals(id) ? id : id + SEPARATOR + name.trim();
    }

    /** Suggestions for IDs and their names, in the map's order; equal names get their ID added. */
    public static List<String> list(Map<String, String> namesById) {
        Map<String, Integer> counts = new HashMap<>();
        namesById.values().forEach(name -> counts.merge(key(name), 1, Integer::sum));
        List<String> list = new ArrayList<>();
        namesById.forEach((id, name) -> list.add(name == null || name.isBlank() ? id
                : of(id, counts.getOrDefault(key(name), 0) > 1 ? name.trim() + " (" + id + ")" : name)));
        return list;
    }

    public static String id(String suggestion) {
        int separator = suggestion.indexOf(SEPARATOR);
        return separator < 0 ? suggestion : suggestion.substring(0, separator);
    }

    public static String name(String suggestion) {
        int separator = suggestion.indexOf(SEPARATOR);
        return separator < 0 ? suggestion : suggestion.substring(separator + 1);
    }

    public static boolean named(String suggestion) { return suggestion.indexOf(SEPARATOR) >= 0; }

    /** The name to show for a saved ID (the ID itself when no suggestion has it). */
    public static String nameOf(Collection<String> suggestions, String id) {
        if (id == null) return "";
        for (String suggestion : suggestions) if (named(suggestion) && id(suggestion).equals(id)) return name(suggestion);
        return id;
    }

    /**
     * The ID for what was typed: a shown name (any case), an ID, or an ID without its mod: part. Anything else stays
     * as typed, so the server can still check it and say what is wrong.
     */
    public static String idOf(Collection<String> suggestions, String typed) {
        if (typed == null) return "";
        String wanted = typed.trim();
        if (wanted.isEmpty()) return typed;
        String lower = key(wanted), byPath = null;
        int paths = 0;
        for (String suggestion : suggestions) {
            if (!named(suggestion)) continue;
            String id = id(suggestion);
            if (key(name(suggestion)).equals(lower) || id.equals(wanted)) return id;
            if (id.substring(id.indexOf(':') + 1).equals(wanted)) { byPath = id; paths++; }
        }
        return paths == 1 ? byPath : typed;
    }

    /** True when the text is exactly one of the suggestions, by its name or its ID. */
    public static boolean exact(Collection<String> suggestions, String text) {
        if (text == null) return false;
        for (String suggestion : suggestions)
            if (suggestion.equals(text) || id(suggestion).equals(text) || name(suggestion).equalsIgnoreCase(text)) return true;
        return false;
    }

    private static String key(String name) { return name == null ? "" : name.trim().toLowerCase(Locale.ROOT); }
}
