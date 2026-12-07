package ekuzo.crazyworldprogression.mobforge.script;

import com.google.gson.Gson;
import org.snakeyaml.engine.v2.api.Dump;
import org.snakeyaml.engine.v2.api.DumpSettings;
import org.snakeyaml.engine.v2.api.Load;
import org.snakeyaml.engine.v2.api.LoadSettings;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** A deliberately limited Python-like source format. No Python code is executed. */
public final class MobScriptCode {
    private static final Pattern CALL = Pattern.compile("([a-z][a-z0-9_]*)\\((.*)\\)");
    private static final Pattern ID = Pattern.compile("[a-z0-9_-]+");
    private static final Gson JSON = new Gson();
    private final Load load = new Load(LoadSettings.builder().setLabel("MobForge code").setCodePointLimit(1_000_000).build());
    private final Dump dump = new Dump(DumpSettings.builder().build());
    private final MobScriptYaml yaml = new MobScriptYaml();

    /**
     * Reads a script. Files in the older step format load as steps, exactly as before. A file that does not fit that
     * format but is valid in the Python-style language (variables, functions, for, elif, ...) loads as a program; its
     * command names and constant inputs are checked here, so mistakes are still reported with their line on load.
     */
    public MobScript decode(String source) {
        return decodeWithLines(source, new ArrayList<>());
    }

    /**
     * Like {@link #decode(String)}; {@code at} receives the source line (from 0) of every step, -1 where a step has
     * no line of its own. For Python-style scripts these are the commands written out in full.
     */
    private MobScript decodeWithLines(String source, List<Integer> at) {
        try {
            return decode(source, at);
        } catch (IllegalArgumentException legacyError) {
            at.clear();
            ekuzo.crazyworldprogression.script.lang.Program program;
            List<ScriptCommands.Placed> placed;
            try {
                program = ekuzo.crazyworldprogression.script.lang.Program.compile(source);
                if (program.id().isEmpty()) throw new ekuzo.crazyworldprogression.script.lang.ScriptError(1, "First line must be script <id>");
                placed = ScriptCommands.check(program, yaml);
            } catch (ekuzo.crazyworldprogression.script.lang.ScriptError languageError) {
                // A file written entirely in the older format keeps its older error message.
                if (looksLikeStepFormat(source)) throw legacyError;
                throw new IllegalArgumentException(languageError.getMessage(), languageError);
            }
            List<MobScript.Step> steps = new ArrayList<>();
            for (ScriptCommands.Placed command : placed) {
                steps.add(command.step());
                at.add(command.wholeLine() ? command.line() - 1 : -1);
            }
            return MobScript.program(program, steps);
        }
    }

    /**
     * The script in the Python-style language (tabs, elif, check functions), running the same commands. Only files in
     * the older step format can be converted.
     */
    public String toLanguage(String source) {
        MobScript before = decode(source);
        if (before.usesLanguage()) throw new IllegalArgumentException("Script " + before.id() + " already uses the new style");
        String converted = ScriptConverter.convert(source);
        MobScript after;
        try {
            after = decode(converted);
        } catch (IllegalArgumentException exception) {
            throw new IllegalArgumentException("Could not convert " + before.id() + ": " + exception.getMessage(), exception);
        }
        if (!after.id().equals(before.id())) throw new IllegalArgumentException("Could not convert " + before.id());
        // A script without blocks or shortened inputs reads the same in both styles and keeps running as steps.
        if (!after.usesLanguage() && !after.steps().equals(before.steps()))
            throw new IllegalArgumentException("Could not convert " + before.id());
        return converted;
    }

    /**
     * True when every code line is a command call, if/else/while or a comment, indented with spaces, as in the older
     * format.
     */
    private static boolean looksLikeStepFormat(String source) {
        for (String raw : source.split("\\R")) {
            if (raw.startsWith("\t") || raw.startsWith(" ") && raw.stripLeading().startsWith("\t")) return false;
            String text = stripComment(raw).trim();
            if (text.isEmpty() || text.startsWith("script ") || text.equals("else:")) continue;
            if (text.startsWith("if ") || text.startsWith("while ")) continue;
            if (CALL.matcher(text).matches()) continue;
            return false;
        }
        return true;
    }

    /** {@code at} receives, for every decoded step, the source line it came from (-1 for implied block ends). */
    private MobScript decode(String source, List<Integer> at) {
        if (source == null || source.length() > 1_000_000) throw new IllegalArgumentException("Script source is too large");
        String id = null;
        List<Object> steps = new ArrayList<>();
        ArrayDeque<Block> blocks = new ArrayDeque<>();
        String[] lines = source.split("\\R", -1);
        for (int lineNumber = 0; lineNumber < lines.length; lineNumber++) {
            String raw = stripComment(lines[lineNumber]);
            if (raw.isBlank()) continue;
            int spaces = 0;
            while (spaces < raw.length() && raw.charAt(spaces) == ' ') spaces++;
            if (spaces % 4 != 0 || raw.substring(spaces).indexOf('\t') >= 0)
                throw error(lineNumber, "Use four spaces per indentation level and no tabs");
            int depth = spaces / 4;
            String text = raw.substring(spaces).trim();
            if (id == null) {
                if (depth != 0 || !text.startsWith("script ")) throw error(lineNumber, "First line must be script <id>");
                id = text.substring(7).trim();
                if (!ID.matcher(id).matches()) throw error(lineNumber, "Script ID must use lowercase letters, numbers, _ or -");
                continue;
            }
            if (text.startsWith("else")) {
                while (blocks.size() > depth + 1) close(blocks, steps, at, lineNumber);
                if (!text.equals("else:") || blocks.size() != depth + 1 || blocks.isEmpty()
                        || !blocks.peek().kind.equals("if") || blocks.peek().elseSeen)
                    throw error(lineNumber, "else: must match the preceding if block");
                if (steps.size() == blocks.peek().bodyStart) throw error(lineNumber, "if block is empty");
                Block previous = blocks.pop();
                steps.add(Map.of("else", true));
                at.add(lineNumber);
                blocks.push(new Block("if", true, steps.size()));
                continue;
            }
            if (depth > blocks.size()) throw error(lineNumber, "Unexpected indentation");
            while (blocks.size() > depth) close(blocks, steps, at, lineNumber);
            if (text.startsWith("if ") && text.endsWith(":")) {
                String condition = text.substring(3, text.length() - 1).trim();
                ScriptCondition.validate(condition);
                steps.add(Map.of("if", condition));
                at.add(lineNumber);
                blocks.push(new Block("if", false, steps.size()));
            } else if (text.startsWith("while ") && text.endsWith(":")) {
                String header = text.substring(6, text.length() - 1).trim();
                int comma = topLevelLastComma(header);
                int limit = 1000;
                if (comma >= 0) {
                    String option = header.substring(comma + 1).trim();
                    if (!option.startsWith("max_iterations=")) throw error(lineNumber, "Expected max_iterations=<number>");
                    limit = Integer.parseInt(option.substring(15).trim());
                    header = header.substring(0, comma).trim();
                }
                ScriptCondition.validate(header);
                steps.add(Map.of("loop", Map.of("condition", header, "max_iterations", limit)));
                at.add(lineNumber);
                blocks.push(new Block("while", false, steps.size()));
            } else {
                Matcher call = CALL.matcher(text);
                if (!call.matches()) throw error(lineNumber, "Expected a script command, if, or while");
                String name = call.group(1);
                if (List.of("if", "else", "end_if", "loop", "end_loop").contains(name))
                    throw error(lineNumber, "Control flow uses indentation");
                Object body = arguments(call.group(2), lineNumber);
				if ((name.equals("finish_instance") || name.equals("encounter_start") || name.equals("encounter_end")
						|| name.equals("wipe")) && body instanceof Map<?, ?> map && map.isEmpty()) body = true;
                steps.add(Map.of(name, body));
                at.add(lineNumber);
            }
        }
        if (id == null) throw new IllegalArgumentException("First line must be script <id>");
        while (!blocks.isEmpty()) close(blocks, steps, at, lines.length);
        try {
            return yaml.decode(dump.dumpToString(Map.of("id", id, "steps", steps)));
        } catch (IllegalArgumentException exception) {
            // Name the source line instead of the internal step number.
            Matcher step = Pattern.compile("steps\\[(\\d+)]").matcher(String.valueOf(exception.getMessage()));
            if (!step.find()) throw exception;
            int index = Integer.parseInt(step.group(1));
            if (index >= at.size() || at.get(index) < 0) throw exception;
            throw new IllegalArgumentException("Line " + (at.get(index) + 1) + ": "
                    + exception.getMessage().replace(step.group() + ": ", "").replace(step.group(), "step"), exception);
        }
    }

    public String encode(MobScript script) {
        Object parsed = load.loadFromString(yaml.encode(script));
        if (!(parsed instanceof Map<?, ?> root) || !(root.get("steps") instanceof List<?> steps))
            throw new IllegalStateException("Could not encode script");
        StringBuilder out = new StringBuilder("script ").append(script.id()).append("\n\n");
        int depth = 0;
        for (Object raw : steps) {
            if (!(raw instanceof Map<?, ?> step) || step.size() != 1) throw new IllegalStateException("Invalid step data");
            String name = String.valueOf(step.keySet().iterator().next());
            Object body = step.get(name);
            if (name.equals("end_if") || name.equals("end_loop")) { depth--; continue; }
            if (name.equals("else")) { depth--; out.append("    ".repeat(depth)).append("else:\n"); depth++; continue; }
            out.append("    ".repeat(depth));
            if (name.equals("if")) { out.append("if ").append(body).append(":\n"); depth++; }
            else if (name.equals("loop")) {
                Map<?, ?> loop = (Map<?, ?>) body;
                out.append("while ").append(loop.get("condition")).append(", max_iterations=")
                        .append(loop.get("max_iterations")).append(":\n"); depth++;
			} else if ((name.equals("finish_instance") || name.equals("encounter_start") || name.equals("encounter_end")
                    || name.equals("wipe")) && !(body instanceof Map<?, ?>))
                out.append(name).append("()\n");
            else if (body instanceof Map<?, ?> fields) {
                List<String> args = new ArrayList<>();
                fields.forEach((key, value) -> args.add(key + "=" + JSON.toJson(value)));
                out.append(name).append('(').append(String.join(", ", args)).append(")\n");
            } else throw new IllegalStateException("Unsupported step " + name);
        }
        return out.toString();
    }

    private Object arguments(String content, int line) {
        Map<String, Object> fields = new LinkedHashMap<>();
        if (content.isBlank()) return fields;
        for (String argument : splitTopLevel(content, ',')) {
            int equals = topLevelIndex(argument, '=');
            if (equals < 0) throw error(line, "Use named arguments such as count=3");
            String key = argument.substring(0, equals).trim();
            if (!key.matches("[a-z][a-z0-9_]*") || fields.containsKey(key)) throw error(line, "Invalid or repeated argument " + key);
            Object value = load.loadFromString(argument.substring(equals + 1).trim());
            if (value == null) throw error(line, "Empty argument " + key);
            fields.put(key, value);
        }
        return fields;
    }

    private static void close(ArrayDeque<Block> blocks, List<Object> steps, List<Integer> at, int line) {
        Block block = blocks.pop();
        if (steps.size() == block.bodyStart) throw error(line, block.kind + " block is empty");
        steps.add(Map.of(block.kind.equals("if") ? "end_if" : "end_loop", true));
        at.add(-1);
    }

    /**
     * The source with only the given steps (by index) rewritten in place: each keeps its line, indentation and
     * trailing comment, and every other line stays exactly as written. Only single-line command steps can be replaced.
     */
    /** The source line (from 0) a decoded step comes from, or -1 for implied block ends and unknown steps. */
    public int stepLine(String source, int index) {
        List<Integer> at = new ArrayList<>();
        decodeWithLines(source, at);
        return index < 0 || index >= at.size() ? -1 : at.get(index);
    }

    public String replaceSteps(String source, Map<Integer, MobScript.Step> replacements) {
        List<Integer> at = new ArrayList<>();
        MobScript script = decodeWithLines(source, at);
        String[] lines = source.split("\\R", -1);
        for (Map.Entry<Integer, MobScript.Step> entry : replacements.entrySet()) {
            int index = entry.getKey();
            if (index < 0 || index >= at.size() || at.get(index) < 0)
                throw new IllegalArgumentException("No source line for step " + (index + 1));
            String[] encoded = encode(new MobScript(script.id(), List.of(entry.getValue()))).split("\n");
            if (encoded.length != 3 || encoded[2].isBlank())
                throw new IllegalArgumentException("Step " + (index + 1) + " is not a single command");
            String original = lines[at.get(index)];
            int spaces = 0;
            while (spaces < original.length() && (original.charAt(spaces) == ' ' || original.charAt(spaces) == '\t')) spaces++;
            String code = stripComment(original).strip();
            // A call that goes on over more lines cannot be replaced line by line.
            if (script.usesLanguage() && !(code.endsWith(")") && balanced(code)))
                throw new IllegalArgumentException("Step " + (index + 1) + " is not a single-line command");
            String comment = original.substring(stripComment(original).length());
            lines[at.get(index)] = original.substring(0, spaces) + encoded[2] + (comment.isEmpty() ? "" : "  " + comment);
        }
        return String.join(source.contains("\r\n") ? "\r\n" : "\n", lines);
    }

    /** True when every bracket opened in the text is closed again (outside strings). */
    private static boolean balanced(String code) {
        int depth = 0; char quote = 0;
        for (int i = 0; i < code.length(); i++) {
            char c = code.charAt(i);
            if (quote != 0) {
                if (c == '\\') i++;
                else if (c == quote) quote = 0;
                continue;
            }
            if (c == '"' || c == '\'') quote = c;
            else if (c == '(' || c == '[' || c == '{') depth++;
            else if (c == ')' || c == ']' || c == '}') depth--;
        }
        return depth == 0 && quote == 0;
    }

    private static String stripComment(String line) {
        boolean quoted = false, escaped = false;
        char quote = 0;
        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            if (escaped) { escaped = false; continue; }
            if (c == '\\' && quoted) { escaped = true; continue; }
            if (quoted && c == quote) { quoted = false; continue; }
            if (!quoted && (c == '"' || c == '\'')) { quoted = true; quote = c; continue; }
            if (!quoted && c == '#') return line.substring(0, i);
        }
        return line;
    }

    private static int topLevelLastComma(String value) {
        int last = -1, start = 0;
        while (start < value.length()) {
            int next = topLevelIndex(value.substring(start), ',');
            if (next < 0) break;
            last = start + next; start = last + 1;
        }
        return last;
    }

    private static int topLevelIndex(String value, char target) {
        int nesting = 0; char quote = 0; boolean escaped = false;
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (escaped) { escaped = false; continue; }
            if (quote != 0) { if (c == '\\') escaped = true; else if (c == quote) quote = 0; continue; }
            if (c == '"' || c == '\'') { quote = c; continue; }
            if (c == '(' || c == '{' || c == '[') nesting++;
            else if (c == ')' || c == '}' || c == ']') nesting--;
            else if (nesting == 0 && c == target) return i;
        }
        return -1;
    }

    private static List<String> splitTopLevel(String value, char delimiter) {
        List<String> parts = new ArrayList<>(); int start = 0;
        while (start < value.length()) {
            int index = topLevelIndex(value.substring(start), delimiter);
            if (index < 0) { parts.add(value.substring(start).trim()); break; }
            parts.add(value.substring(start, start + index).trim()); start += index + 1;
        }
        return parts;
    }

    private static IllegalArgumentException error(int line, String message) {
        return new IllegalArgumentException("Line " + (line + 1) + ": " + message);
    }

    private record Block(String kind, boolean elseSeen, int bodyStart) { }
}
