package ekuzo.crazyworldprogression.mobforge.script;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Text operations of the in-game script editor that do not need Minecraft: color spans, commenting, indenting,
 * auto-indent, find, and reading the line of a load error.
 */
public final class ScriptEditorText {
    public static final String INDENT = "    ";
    private static final Set<String> KEYWORDS = Set.of("if", "while", "else", "and", "or", "not", "true", "false",
            "script", "elif", "for", "in", "def", "return", "break", "continue", "pass", "True", "False", "None",
            "null", "is", "global", "checkpoint");
    private static final Pattern ERROR_LINE = Pattern.compile("^Line (\\d+): (.*)$", Pattern.DOTALL);

    private ScriptEditorText() { }

    /** What a piece of a line is, for its color. */
    public enum Kind { TEXT, KEYWORD, COMMAND, CONDITION, ARGUMENT, STRING, NUMBER, COMMENT }

    /** Characters {@code start} (inclusive) to {@code end} (exclusive) of one line. */
    public record Span(int start, int end, Kind kind) { }

    /** New text and selection after an edit; {@code anchor == cursor} when nothing is selected. */
    public record Edit(String text, int anchor, int cursor) { }

    /** A load error: its 1-based file line (or -1 when the message names none) and the message without the prefix. */
    public record Problem(int line, String message) { }

    /** Splits one source line into colored pieces. Calls on an {@code if} or {@code while} line are conditions. */
    public static List<Span> highlight(String line) {
        List<Span> spans = new ArrayList<>();
        String trimmed = line.stripLeading();
        boolean header = trimmed.startsWith("if ") || trimmed.startsWith("while ") || trimmed.startsWith("else")
                || trimmed.startsWith("elif ");
        int index = 0, length = line.length();
        while (index < length) {
            char c = line.charAt(index);
            int start = index;
            Kind kind;
            if (c == '#') {
                index = length;
                kind = Kind.COMMENT;
            } else if (c == '"' || c == '\'') {
                index++;
                while (index < length && line.charAt(index) != c) {
                    if (line.charAt(index) == '\\') index++;
                    index++;
                }
                index = Math.min(length, index + 1);
                kind = Kind.STRING;
            } else if (Character.isDigit(c) || c == '-' && index + 1 < length && Character.isDigit(line.charAt(index + 1))
                    && (index == 0 || !isWord(line.charAt(index - 1)))) {
                index++;
                while (index < length && (Character.isDigit(line.charAt(index)) || line.charAt(index) == '.')) index++;
                kind = Kind.NUMBER;
            } else if (Character.isLetter(c) || c == '_') {
                while (index < length && isWord(line.charAt(index))) index++;
                String word = line.substring(start, index);
                int next = index;
                while (next < length && line.charAt(next) == ' ') next++;
                char after = next < length ? line.charAt(next) : 0;
                boolean assigns = after == '=' && (next + 1 >= length || line.charAt(next + 1) != '=');
                if (after == '(') kind = header ? Kind.CONDITION : Kind.COMMAND;
                else if (assigns) kind = Kind.ARGUMENT;
                else if (KEYWORDS.contains(word)) kind = Kind.KEYWORD;
                else kind = Kind.TEXT;
            } else {
                index++;
                kind = Kind.TEXT;
            }
            if (!spans.isEmpty() && spans.getLast().kind() == kind && spans.getLast().end() == start)
                spans.set(spans.size() - 1, new Span(spans.getLast().start(), index, kind));
            else spans.add(new Span(start, index, kind));
        }
        return spans;
    }

    private static boolean isWord(char c) { return Character.isLetterOrDigit(c) || c == '_'; }

    /**
     * Comments out ({@code comment}) or uncomments every line the selection touches, like VS Code: {@code # } goes in
     * at the smallest indentation of the lines, and uncommenting removes the first {@code #} and one space after it.
     */
    public static Edit comment(String text, int anchor, int cursor, boolean comment) {
        int[] range = lineRange(text, anchor, cursor);
        List<int[]> changes = new ArrayList<>();
        StringBuilder out = new StringBuilder(text.length() + 64);
        out.append(text, 0, range[0]);
        String[] lines = text.substring(range[0], range[1]).split("\n", -1);
        int minIndent = Integer.MAX_VALUE;
        for (String line : lines) if (!line.isBlank()) minIndent = Math.min(minIndent, indent(line));
        int position = range[0];
        for (int index = 0; index < lines.length; index++) {
            String line = lines[index];
            if (index > 0) out.append('\n');
            if (comment && !line.isBlank()) {
                out.append(line, 0, minIndent).append("# ").append(line.substring(minIndent));
                changes.add(new int[] {position + minIndent, 2});
            } else if (!comment && line.stripLeading().startsWith("#")) {
                int hash = indent(line);
                int remove = hash + 1 < line.length() && line.charAt(hash + 1) == ' ' ? 2 : 1;
                out.append(line, 0, hash).append(line.substring(hash + remove));
                changes.add(new int[] {position + hash, -remove});
            } else {
                out.append(line);
            }
            position += line.length() + 1;
        }
        out.append(text.substring(range[1]));
        return new Edit(out.toString(), shift(anchor, changes), shift(cursor, changes));
    }

    /** Indents every line the selection touches by four spaces, or removes up to four leading spaces from each. */
    public static Edit indent(String text, int anchor, int cursor, boolean outdent) {
        int[] range = lineRange(text, anchor, cursor);
        List<int[]> changes = new ArrayList<>();
        StringBuilder out = new StringBuilder(text.length() + 64);
        out.append(text, 0, range[0]);
        String[] lines = text.substring(range[0], range[1]).split("\n", -1);
        int position = range[0];
        for (int index = 0; index < lines.length; index++) {
            String line = lines[index];
            if (index > 0) out.append('\n');
            if (!outdent) {
                if (line.isEmpty()) out.append(line);
                else {
                    out.append(INDENT).append(line);
                    changes.add(new int[] {position, INDENT.length()});
                }
            } else {
                int remove = Math.min(INDENT.length(), indent(line));
                out.append(line.substring(remove));
                if (remove > 0) changes.add(new int[] {position, -remove});
            }
            position += line.length() + 1;
        }
        out.append(text.substring(range[1]));
        return new Edit(out.toString(), shift(anchor, changes), shift(cursor, changes));
    }

    /** What Enter inserts at the cursor: a line break and the line's indentation, one level deeper after a ':'. */
    public static String newline(String text, int cursor) {
        int lineStart = text.lastIndexOf('\n', cursor - 1) + 1;
        String before = text.substring(lineStart, cursor);
        int spaces = Math.min(indent(before), before.length());
        String indent = " ".repeat(spaces);
        if (code(before).endsWith(":")) indent += INDENT;
        return "\n" + indent;
    }

    /**
     * Start (inclusive) and end (exclusive) of the {@code {"x":..,"y":..,"z":..}} position the cursor is in, or null.
     */
    public static int[] position(String text, int cursor) {
        int lineStart = text.lastIndexOf('\n', cursor - 1) + 1;
        int lineEnd = text.indexOf('\n', cursor);
        if (lineEnd < 0) lineEnd = text.length();
        int open = -1;
        for (int index = Math.min(cursor, lineEnd) - 1; index >= lineStart; index--) {
            char c = text.charAt(index);
            if (c == '}' && index < cursor - 1) return null;
            if (c == '{') {
                open = index;
                break;
            }
        }
        if (open < 0) return null;
        int close = text.indexOf('}', Math.max(open, cursor - 1));
        if (close < 0 || close >= lineEnd) return null;
        String inside = text.substring(open + 1, close);
        if (!inside.contains("\"x\"") || !inside.contains("\"z\"") || inside.contains("{")) return null;
        return new int[] {open, close + 1};
    }

    /** A script position for block or player coordinates. */
    public static String formatPosition(int x, int y, int z) {
        return "{\"x\":" + x + ",\"y\":" + y + ",\"z\":" + z + "}";
    }

    /** Where {@code query} occurs in the text, ignoring case. */
    public static List<Integer> find(String text, String query) {
        List<Integer> found = new ArrayList<>();
        if (query == null || query.isEmpty()) return found;
        String haystack = text.toLowerCase(Locale.ROOT), needle = query.toLowerCase(Locale.ROOT);
        for (int index = haystack.indexOf(needle); index >= 0 && found.size() < 10_000;
                index = haystack.indexOf(needle, index + Math.max(1, needle.length())))
            found.add(index);
        return found;
    }

    /**
     * The source as the in-game editor shows it: each leading tab becomes four spaces (Minecraft's font has no tab
     * width). {@link #spacesToTabs} turns it back when a Python-style script is saved.
     */
    public static String tabsToSpaces(String source) {
        StringBuilder out = new StringBuilder(source.length() + 64);
        for (String line : source.split("\n", -1)) {
            int tabs = 0;
            while (tabs < line.length() && line.charAt(tabs) == '\t') tabs++;
            out.append(INDENT.repeat(tabs)).append(line, tabs, line.length()).append('\n');
        }
        out.setLength(out.length() - 1);
        return out.toString();
    }

    /**
     * Leading groups of four spaces as tabs, for saving Python-style scripts. Returns the text unchanged when any
     * indented line is not a whole number of four-space steps (or already mixes in tabs).
     */
    public static String spacesToTabs(String source) {
        String[] lines = source.split("\n", -1);
        for (String line : lines) {
            if (line.isBlank()) continue;
            int spaces = 0;
            while (spaces < line.length() && line.charAt(spaces) == ' ') spaces++;
            if (spaces % 4 != 0 || spaces < line.length() && line.charAt(spaces) == '\t') return source;
        }
        StringBuilder out = new StringBuilder(source.length());
        for (int index = 0; index < lines.length; index++) {
            String line = lines[index];
            if (index > 0) out.append('\n');
            if (line.isBlank()) continue;
            int spaces = 0;
            while (spaces < line.length() && line.charAt(spaces) == ' ') spaces++;
            out.append("\t".repeat(spaces / 4)).append(line, spaces, line.length());
        }
        return out.toString();
    }

    /** Reads "Line N: message" from a load error. */
    public static Problem problem(String message) {
        String text = message == null || message.isBlank() ? "Invalid script" : message.strip();
        Matcher matcher = ERROR_LINE.matcher(text);
        if (!matcher.matches()) return new Problem(-1, text);
        try {
            return new Problem(Integer.parseInt(matcher.group(1)), matcher.group(2));
        } catch (NumberFormatException exception) {
            return new Problem(-1, text);
        }
    }

    /** Leading spaces of a line. */
    public static int indent(String line) {
        int spaces = 0;
        while (spaces < line.length() && line.charAt(spaces) == ' ') spaces++;
        return spaces;
    }

    /** Start of the first and end of the last line the selection touches; a selection ending at a line start skips it. */
    private static int[] lineRange(String text, int anchor, int cursor) {
        int from = Math.min(anchor, cursor), to = Math.max(anchor, cursor);
        if (to > from && to > 0 && text.charAt(to - 1) == '\n') to--;
        int start = text.lastIndexOf('\n', from - 1) + 1;
        int end = text.indexOf('\n', to);
        if (end < 0) end = text.length();
        return new int[] {start, Math.max(start, end)};
    }

    /** Moves an offset by insertions (positive) and removals (negative) made at earlier positions. */
    private static int shift(int offset, List<int[]> changes) {
        int moved = offset;
        for (int[] change : changes) {
            if (change[1] > 0 && change[0] <= offset) moved += change[1];
            else if (change[1] < 0 && offset > change[0]) moved -= Math.min(-change[1], offset - change[0]);
        }
        return moved;
    }

    private static String code(String line) {
        boolean quoted = false, escaped = false;
        char quote = 0;
        for (int index = 0; index < line.length(); index++) {
            char c = line.charAt(index);
            if (escaped) { escaped = false; continue; }
            if (c == '\\' && quoted) { escaped = true; continue; }
            if (quoted && c == quote) { quoted = false; continue; }
            if (!quoted && (c == '"' || c == '\'')) { quoted = true; quote = c; continue; }
            if (!quoted && c == '#') return line.substring(0, index).strip();
        }
        return line.strip();
    }
}
