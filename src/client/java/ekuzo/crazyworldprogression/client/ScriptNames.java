package ekuzo.crazyworldprogression.client;

import ekuzo.crazyworldprogression.config.Named;

import java.util.List;
import java.util.Map;

/**
 * Names instead of IDs in the script editor. The .mfs file keeps IDs; in game, every quoted input whose value list
 * knows names (mobs, loot pools, portals, buildings, currencies …) shows the name, and saving turns the names back
 * into IDs. Only inputs with such a list are touched, so a message that happens to read like a name stays as it is.
 */
final class ScriptNames {
    private ScriptNames() { }

    /** The source with known IDs shown as names. */
    static String toNames(String source, Map<String, List<String>> lists) {
        return transform(source, lists, true);
    }

    /** The source with shown names turned back into IDs (typed IDs stay IDs). */
    static String toIds(String source, Map<String, List<String>> lists) {
        return transform(source, lists, false);
    }

    private static String transform(String source, Map<String, List<String>> lists, boolean toNames) {
        if (source == null || source.isEmpty() || lists.values().stream().noneMatch(list -> list.stream().anyMatch(Named::named)))
            return source;
        StringBuilder out = new StringBuilder(source.length());
        int copied = 0;
        char quote = 0;
        boolean escaped = false, comment = false;
        int start = -1;
        for (int index = 0; index < source.length(); index++) {
            char c = source.charAt(index);
            if (c == '\n') { comment = false; quote = 0; escaped = false; continue; }
            if (comment) continue;
            if (quote != 0) {
                if (escaped) { escaped = false; continue; }
                if (c == '\\') { escaped = true; continue; }
                if (c != quote) continue;
                // A whole string: start..index (without its quotes).
                String replacement = replacement(source, start, index, lists, toNames);
                if (replacement != null) {
                    out.append(source, copied, start).append(replacement);
                    copied = index;
                }
                quote = 0;
                continue;
            }
            if (c == '#') comment = true;
            else if (c == '"' || c == '\'') { quote = c; start = index + 1; }
        }
        if (copied == 0) return source;
        return out.append(source, copied, source.length()).toString();
    }

    private static String replacement(String source, int start, int end, Map<String, List<String>> lists, boolean toNames) {
        ScriptSignatures.Context context = ScriptSignatures.at(source, start);
        if (context.stringStart() != start) return null;
        ScriptSignatures.Arg arg = context.currentArg();
        if (arg == null || arg.values() == null) return null;
        List<String> list = lists.get(arg.values());
        if (list == null || list.isEmpty()) return null;
        String value = source.substring(start, end);
        String changed = toNames ? Named.nameOf(list, value) : Named.idOf(list, value);
        // A name that cannot sit inside quotes keeps its ID.
        if (changed.equals(value) || toNames && (changed.indexOf('"') >= 0 || changed.indexOf('\'') >= 0
                || changed.indexOf('\\') >= 0 || changed.indexOf('\n') >= 0)) return null;
        return changed;
    }

    /** Parses the server's "list<TAB>entry" lines. */
    static Map<String, List<String>> lists(List<String> suggestions) {
        Map<String, List<String>> lists = new java.util.HashMap<>();
        for (String entry : suggestions) {
            int tab = entry.indexOf('\t');
            if (tab > 0) lists.computeIfAbsent(entry.substring(0, tab), ignored -> new java.util.ArrayList<>())
                    .add(entry.substring(tab + 1));
        }
        return lists;
    }
}
