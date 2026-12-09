package ekuzo.crazyworldprogression.content;

import java.util.Map;
import java.util.function.UnaryOperator;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Changes IDs in a YAML file line by line, so its comments, order and layout stay exactly as written. A key named in
 * the rules has the IDs of its value changed, whether the value is one ID, a [flow, list] or a block list below it.
 */
public final class YamlRefs {
    private static final Pattern KEY_LINE = Pattern.compile("^(\\s*)(-\\s+)?([A-Za-z0-9_]+)(\\s*:)(.*)$");
    private static final Pattern ITEM_LINE = Pattern.compile("^(\\s*)-\\s+(.*)$");
    private static final Pattern TOKEN = Pattern.compile("[A-Za-z0-9_.:/\\-]+");
    private static final Pattern TOP_ID = Pattern.compile("^id(\\s*:\\s*)(['\"]?)([^'\"#\\s]+)(['\"]?)(.*)$");

    private YamlRefs() { }

    /** The text with the values under the given keys passed through their change. */
    public static String rewrite(String text, Map<String, UnaryOperator<String>> rules) {
        String[] lines = text.split("\\R", -1);
        String blockKey = null;
        int blockIndent = -1;
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i];
            if (line.isBlank() || line.stripLeading().startsWith("#")) continue;
            Matcher key = KEY_LINE.matcher(line);
            Matcher item = ITEM_LINE.matcher(line);
            int indent = line.length() - line.stripLeading().length();
            if (blockKey != null && item.matches() && indent >= blockIndent && !key.matches()) {
                lines[i] = item.group(1) + "- " + tokens(item.group(2), rules.get(blockKey));
                continue;
            }
            if (blockKey != null && indent <= blockIndent && !(item.matches() && indent == blockIndent && !key.matches()))
                blockKey = null;
            if (!key.matches()) continue;
            String name = key.group(3);
            UnaryOperator<String> change = rules.get(name);
            if (change == null) continue;
            String value = key.group(5);
            if (stripComment(value).isBlank()) {
                blockKey = name;
                blockIndent = key.group(1).length() + (key.group(2) == null ? 0 : key.group(2).length());
                continue;
            }
            lines[i] = key.group(1) + (key.group(2) == null ? "" : key.group(2)) + name + key.group(4)
                    + tokens(value, change);
        }
        return String.join(text.contains("\r\n") ? "\r\n" : "\n", lines);
    }

    /** The text with the top-level "id:" set to {@code id}; unchanged when the file has none (its name is its ID). */
    public static String renameTopId(String text, String id) {
        String[] lines = text.split("\\R", -1);
        for (int i = 0; i < lines.length; i++) {
            Matcher matcher = TOP_ID.matcher(lines[i]);
            if (matcher.matches()) {
                lines[i] = "id" + matcher.group(1) + matcher.group(2) + id + matcher.group(4) + matcher.group(5);
                break;
            }
        }
        return String.join(text.contains("\r\n") ? "\r\n" : "\n", lines);
    }

    /** Every quoted ID that follows {@code prefix(} in script code, such as quest_start("rescue_miller"). */
    public static String rewriteCalls(String text, String callPrefix, UnaryOperator<String> change) {
        Pattern call = Pattern.compile("(" + Pattern.quote(callPrefix) + "[a-z_]*\\(\\s*)([\"'])([^\"'\\\\]+)\\2");
        Matcher matcher = call.matcher(text);
        StringBuilder out = new StringBuilder();
        while (matcher.find()) {
            String replacement = matcher.group(1) + matcher.group(2) + change.apply(matcher.group(3)) + matcher.group(2);
            matcher.appendReplacement(out, Matcher.quoteReplacement(replacement));
        }
        matcher.appendTail(out);
        return out.toString();
    }

    /** The value (before any comment) with each ID-like word passed through the change. */
    private static String tokens(String value, UnaryOperator<String> change) {
        if (change == null) return value;
        String code = stripComment(value);
        String comment = value.substring(code.length());
        Matcher matcher = TOKEN.matcher(code);
        StringBuilder out = new StringBuilder();
        while (matcher.find()) matcher.appendReplacement(out, Matcher.quoteReplacement(change.apply(matcher.group())));
        matcher.appendTail(out);
        return out + comment;
    }

    private static String stripComment(String value) {
        char quote = 0;
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (quote != 0) {
                if (c == quote) quote = 0;
                continue;
            }
            if (c == '"' || c == '\'') quote = c;
            else if (c == '#' && (i == 0 || Character.isWhitespace(value.charAt(i - 1)))) return value.substring(0, i);
        }
        return value;
    }
}
