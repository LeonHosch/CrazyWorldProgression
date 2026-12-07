package ekuzo.crazyworldprogression.mobforge.script;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Folded blocks of the in-game script editor. The editor shows {@link #display()}, the source with the bodies of
 * folded blocks left out; {@link #source()} puts them back. Folding is local to the editor and never changes the
 * saved script.
 */
public final class CodeFolds {
    /** A folded block: its header line in the display and the full source lines hidden after it. */
    private static final class Fold {
        int header;
        final List<String> hidden;

        Fold(int header, List<String> hidden) {
            this.header = header;
            this.hidden = hidden;
        }
    }

    /** The display and folds at one moment, for undo. */
    public static final class State {
        private final String display;
        private final List<Fold> folds;

        private State(String display, List<Fold> folds) {
            this.display = display;
            this.folds = folds;
        }

        public String display() { return display; }
    }

    private final List<Fold> folds = new ArrayList<>();
    private String display = "";
    private String sourceCache;

    public State state() {
        List<Fold> copy = new ArrayList<>();
        for (Fold fold : folds) copy.add(new Fold(fold.header, List.copyOf(fold.hidden)));
        return new State(display, copy);
    }

    public void restore(State state) {
        folds.clear();
        for (Fold fold : state.folds) folds.add(new Fold(fold.header, new ArrayList<>(fold.hidden)));
        display = state.display;
        sourceCache = null;
    }

    /** Forgets every fold and shows the whole source. */
    public void reset(String source) {
        folds.clear();
        display = source == null ? "" : source;
        sourceCache = null;
    }

    public String display() { return display; }

    public boolean hasFolds() { return !folds.isEmpty(); }

    /** The full source: the display with every hidden body put back after its header. */
    public String source() {
        if (folds.isEmpty()) return display;
        if (sourceCache == null) sourceCache = joinSource();
        return sourceCache;
    }

    private String joinSource() {
        String[] lines = lines(display);
        List<String> out = new ArrayList<>(lines.length + 16);
        for (int line = 0; line < lines.length; line++) {
            out.add(lines[line]);
            for (Fold fold : folds) if (fold.header == line) out.addAll(fold.hidden);
        }
        // A fold whose header is past the end (cannot normally happen) still keeps its lines.
        for (Fold fold : folds) if (fold.header >= lines.length) out.addAll(fold.hidden);
        return String.join("\n", out);
    }

    /** Line number in the full source (from 1) of a display line. */
    public int fileLine(int displayLine) {
        int line = displayLine + 1;
        for (Fold fold : folds) if (fold.header < displayLine) line += fold.hidden.size();
        return line;
    }

    /** How many source lines are hidden after a display line, 0 when it is not folded. */
    public int hiddenAfter(int displayLine) {
        int count = 0;
        for (Fold fold : folds) if (fold.header == displayLine) count += fold.hidden.size();
        return count;
    }

    /** Whether a display line starts a block (a line ending in ':') with an indented body that can be folded. */
    public boolean foldable(int displayLine) {
        return blockEnd(lines(display), displayLine) > displayLine;
    }

    /**
     * Folds the block that starts on a display line, or unfolds it when it is folded. Returns where the cursor goes
     * in the new display, or -1 when the line has nothing to fold.
     */
    public int toggle(int displayLine, int cursor) {
        String[] lines = lines(display);
        if (displayLine < 0 || displayLine >= lines.length) return -1;
        sourceCache = null;
        int headerEnd = lineStart(lines, displayLine) + lines[displayLine].length();
        if (hiddenAfter(displayLine) > 0) {
            List<String> hidden = new ArrayList<>();
            folds.removeIf(fold -> {
                if (fold.header != displayLine) return false;
                hidden.addAll(fold.hidden);
                return true;
            });
            for (Fold fold : folds) if (fold.header > displayLine) fold.header += hidden.size();
            List<String> out = new ArrayList<>(Arrays.asList(lines));
            out.addAll(displayLine + 1, hidden);
            display = String.join("\n", out);
            int inserted = hidden.stream().mapToInt(text -> text.length() + 1).sum();
            return cursor > headerEnd ? cursor + inserted : cursor;
        }
        int end = blockEnd(lines, displayLine);
        if (end <= displayLine) return -1;
        // The body, with any folds inside it opened up, so the new fold holds the full source lines.
        List<String> hidden = new ArrayList<>();
        for (int line = displayLine + 1; line <= end; line++) {
            hidden.add(lines[line]);
            for (Fold fold : folds) if (fold.header == line) hidden.addAll(fold.hidden);
        }
        int removed = end - displayLine;
        folds.removeIf(fold -> fold.header > displayLine && fold.header <= end);
        for (Fold fold : folds) if (fold.header > end) fold.header -= removed;
        folds.add(new Fold(displayLine, hidden));
        List<String> out = new ArrayList<>(Arrays.asList(lines));
        out.subList(displayLine + 1, end + 1).clear();
        display = String.join("\n", out);
        int bodyEnd = lineStart(lines, end) + lines[end].length();
        if (cursor <= headerEnd) return cursor;
        if (cursor <= bodyEnd) return headerEnd;
        return cursor - (bodyEnd - headerEnd);
    }

    /**
     * Follows an edit the player made in the editor, so every fold stays after its header line. A fold whose
     * header line was deleted as a whole is deleted with it, the way folded code is in other editors.
     */
    public void edited(String newDisplay) {
        if (newDisplay == null) newDisplay = "";
        String old = display;
        display = newDisplay;
        sourceCache = null;
        if (folds.isEmpty() || old.equals(newDisplay)) return;
        if (newDisplay.isEmpty()) {
            folds.clear();
            return;
        }
        int prefix = 0, limit = Math.min(old.length(), newDisplay.length());
        while (prefix < limit && old.charAt(prefix) == newDisplay.charAt(prefix)) prefix++;
        int suffix = 0;
        while (suffix < limit - prefix
                && old.charAt(old.length() - 1 - suffix) == newDisplay.charAt(newDisplay.length() - 1 - suffix))
            suffix++;
        int oldChangeEnd = old.length() - suffix;
        int delta = count(newDisplay, 0, newDisplay.length()) - count(old, 0, old.length());
        int landing = count(newDisplay, 0, newDisplay.length() - suffix);
        String[] oldLines = lines(old);
        int changeStart = prefix;
        folds.removeIf(fold -> {
            if (fold.header >= oldLines.length) return false;
            int start = lineStart(oldLines, fold.header);
            int anchor = start + oldLines[fold.header].length();
            // The header's text and at least one line break are gone: the header line was deleted.
            if (start >= changeStart && anchor <= oldChangeEnd && delta < 0) return true;
            if (anchor < changeStart) return false;
            if (anchor >= oldChangeEnd) fold.header += delta;
            else fold.header = landing;
            return false;
        });
    }

    /** Folds every outermost block. Returns where the cursor goes. */
    public int foldAll(int cursor) {
        for (int line = 0; line < lines(display).length; line++)
            if (hiddenAfter(line) == 0 && foldable(line)) cursor = toggle(line, cursor);
        return cursor;
    }

    /** Opens every fold. Returns where the cursor goes. */
    public int unfoldAll(int cursor) {
        if (folds.isEmpty()) return cursor;
        int line = 0, column = 0;
        for (int index = 0; index < Math.min(cursor, display.length()); index++) {
            if (display.charAt(index) == '\n') {
                line++;
                column = 0;
            } else column++;
        }
        int fileLine = fileLine(line);
        String source = source();
        reset(source);
        String[] lines = lines(source);
        int target = Math.min(fileLine - 1, lines.length - 1);
        return lineStart(lines, target) + Math.min(column, lines[target].length());
    }

    /** Number of lines of the full source. */
    public int fileLines() { return lines(source()).length; }

    /**
     * The display line that shows a file line (from 1): the line itself, or the header of the fold that hides it.
     */
    public int displayLineFor(int fileLine) {
        int count = lines(display).length;
        for (int line = 0; line < count; line++) {
            int at = fileLine(line);
            if (at == fileLine || fileLine > at && fileLine <= at + hiddenAfter(line)) return line;
            if (at > fileLine) break;
        }
        return Math.max(0, count - 1);
    }

    /** Opens the folds that hide a file line (from 1) and returns its display line. */
    public int reveal(int fileLine) {
        for (int guard = 0; guard < 1000; guard++) {
            int line = displayLineFor(fileLine);
            if (fileLine(line) == fileLine || hiddenAfter(line) == 0) return line;
            toggle(line, 0);
        }
        return displayLineFor(fileLine);
    }

    /** Start offset of a display line in the display. */
    public int displayOffset(int displayLine) {
        String[] lines = lines(display);
        return lineStart(lines, Math.max(0, Math.min(displayLine, lines.length - 1)));
    }

    /** Last line of the block a header line starts, or the header itself when it has no indented body. */
    private static int blockEnd(String[] lines, int header) {
        if (header < 0 || header >= lines.length || !code(lines[header]).endsWith(":")) return header;
        int indent = indent(lines[header]), end = header;
        for (int line = header + 1; line < lines.length; line++) {
            if (code(lines[line]).isEmpty()) continue;
            if (indent(lines[line]) <= indent) break;
            end = line;
        }
        return end;
    }

    private static String[] lines(String text) { return text.split("\n", -1); }

    private static int lineStart(String[] lines, int line) {
        int start = 0;
        for (int index = 0; index < line; index++) start += lines[index].length() + 1;
        return start;
    }

    private static int count(String text, int from, int to) {
        int newlines = 0;
        for (int index = from; index < to; index++) if (text.charAt(index) == '\n') newlines++;
        return newlines;
    }

    private static int indent(String line) {
        int spaces = 0;
        while (spaces < line.length() && (line.charAt(spaces) == ' ' || line.charAt(spaces) == '\t')) spaces++;
        return spaces;
    }

    /** The line without its comment and surrounding spaces. */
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
