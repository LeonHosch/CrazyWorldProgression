package ekuzo.crazyworldprogression.mobforge.script;

import com.google.gson.Gson;
import org.snakeyaml.engine.v2.api.Load;
import org.snakeyaml.engine.v2.api.LoadSettings;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** A deliberately limited Python-like source format. No Python code is executed. */
public final class MobScriptCode {
    private static final Gson JSON = new Gson();
    private final Load load = new Load(LoadSettings.builder().setLabel("MobForge code").setCodePointLimit(1_000_000).build());
    private final MobScriptYaml yaml = new MobScriptYaml();

    /**
     * Reads a script in the Python-style language. Command names and constant inputs are checked here, so mistakes
     * are reported with their line on load.
     */
    public MobScript decode(String source) {
        return decodeWithLines(source, new ArrayList<>());
    }

    /**
     * Like {@link #decode(String)}; {@code at} receives the source line (from 0) of every command written out in full,
     * -1 where a command has no line of its own.
     */
    private MobScript decodeWithLines(String source, List<Integer> at) {
        if (source == null || source.length() > 1_000_000) throw new IllegalArgumentException("Script source is too large");
        at.clear();
        ekuzo.crazyworldprogression.script.lang.Program program;
        List<ScriptCommands.Placed> placed;
        try {
            program = ekuzo.crazyworldprogression.script.lang.Program.compile(source);
            if (program.id().isEmpty()) throw new ekuzo.crazyworldprogression.script.lang.ScriptError(1, "First line must be script <id>");
            placed = ScriptCommands.check(program, yaml);
        } catch (ekuzo.crazyworldprogression.script.lang.ScriptError languageError) {
            throw new IllegalArgumentException(languageError.getMessage(), languageError);
        }
        List<MobScript.Step> steps = new ArrayList<>();
        for (ScriptCommands.Placed command : placed) {
            steps.add(command.step());
            at.add(command.wholeLine() ? command.line() - 1 : -1);
        }
        return MobScript.program(program, steps);
    }

    /** Writes commands one per line, for a new script and for replacing single commands in place. */
    public String encode(MobScript script) {
        Object parsed = load.loadFromString(yaml.encode(script));
        if (!(parsed instanceof Map<?, ?> root) || !(root.get("steps") instanceof List<?> steps))
            throw new IllegalStateException("Could not encode script");
        StringBuilder out = new StringBuilder("script ").append(script.id()).append("\n\n");
        for (Object raw : steps) {
            if (!(raw instanceof Map<?, ?> step) || step.size() != 1) throw new IllegalStateException("Invalid step data");
            String name = String.valueOf(step.keySet().iterator().next());
            Object body = step.get(name);
            if (!(body instanceof Map<?, ?> fields)) {
                out.append(name).append("()\n");
                continue;
            }
            List<String> args = new ArrayList<>();
            fields.forEach((key, value) -> args.add(key + "=" + JSON.toJson(value)));
            out.append(name).append('(').append(String.join(", ", args)).append(")\n");
        }
        return out.toString();
    }

    /** The source line (from 0) a decoded command comes from, or -1 when it has no line of its own. */
    public int stepLine(String source, int index) {
        List<Integer> at = new ArrayList<>();
        decodeWithLines(source, at);
        return index < 0 || index >= at.size() ? -1 : at.get(index);
    }

    /**
     * The source with only the given commands (by index) rewritten in place: each keeps its line, indentation and
     * trailing comment, and every other line stays exactly as written. Only single-line commands can be replaced.
     */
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
            if (!(code.endsWith(")") && balanced(code)))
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
}
