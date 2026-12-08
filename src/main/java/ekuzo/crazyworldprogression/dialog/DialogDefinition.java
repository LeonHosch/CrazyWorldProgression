package ekuzo.crazyworldprogression.dialog;

import ekuzo.crazyworldprogression.config.DefinitionFolder;
import ekuzo.crazyworldprogression.requirements.Requirement;
import ekuzo.crazyworldprogression.script.lang.Program;
import ekuzo.crazyworldprogression.script.lang.ScriptError;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * One dialog from config/cwp/dialogs/ID.yml. Conditions ({@code if}) are expressions and actions ({@code do}) are
 * statements of the script language, run for the talking player:
 * <pre>
 * id: guard_intro
 * start: greet
 * entries:                       # the first entry whose condition holds picks the start node
 *   - if: quest_step("rescue_miller") == "report"
 *     node: report
 * nodes:
 *   greet:
 *     speaker: Gate Guard        # default: the NPC's name
 *     text: Halt, {player}! The road is not safe.
 *     options:
 *       - text: Have you seen the miller?
 *         if: not quest_done("rescue_miller")
 *         do:
 *           - quest_start("rescue_miller")
 *         next: miller
 *       - text: The plant is overwatered anyway.
 *         requirements:          # shown only to players who meet them, as "[Farming level 4+] The plant ..."
 *           - skill: farming
 *             level: 4
 *         do: quest_set_step("gardener", "seeds")
 *       - text: Farewell.
 *         next: end
 *   miller:
 *     text: He went to the old cave. Take care of the wolves.
 *     options:
 *       - text: I will find him.
 *         call: miller_events.wolves     # a function of a Python-style MobForge script
 *         run_script: cave_ambience      # or a whole script
 *         next: end
 *   report:
 *     text: You found him? Thank you!
 *     options:
 *       - text: He is safe at home.
 *         do: quest_progress("rescue_miller", "report")
 *         next: end
 * </pre>
 * The node a dialog opens with also lists, before its own options, the quests the NPC offers the player (quests with
 * {@code start: {npc: ...}}) and the deliver steps the player can hand in to it.
 */
public record DialogDefinition(String id, String start, List<Entry> entries, Map<String, Node> nodes) {
    public static final String END = "end";

    public DialogDefinition {
        entries = List.copyOf(entries);
        nodes = Map.copyOf(nodes);
    }

    /** A start node picked by a condition. */
    public record Entry(Code condition, String node) { }

    public record Node(String id, String speaker, String text, List<Option> options) {
        public Node {
            options = List.copyOf(options);
        }
    }

    /**
     * {@code call} is SCRIPTID.FUNCTION (empty for none); {@code next} is a node id or "end". {@code requirements}: the
     * option shows only when the player meets them, with them in front of its text, such as "[Farming level 4+]".
     */
    public record Option(String text, Code condition, Code action, String call, String runScript, String next,
                         List<Requirement> requirements) {
        public Option {
            requirements = List.copyOf(requirements);
        }

        public Option(String text, Code condition, Code action, String call, String runScript, String next) {
            this(text, condition, action, call, runScript, next, List.of());
        }

        /** The text with the requirements in front. */
        public String label() {
            if (requirements.isEmpty()) return text;
            StringBuilder label = new StringBuilder("[");
            for (int i = 0; i < requirements.size(); i++) label.append(i == 0 ? "" : ", ").append(requirements.get(i).describe());
            return label.append("] ").append(text).toString();
        }
    }

    /** Script code with its source, compiled when the dialog loads (null fields: no code). */
    public record Code(String source, Program program) { }

    public static DialogDefinition parse(Map<String, Object> fields) {
        String id = DefinitionFolder.id(fields);
        Map<String, Node> nodes = new LinkedHashMap<>();
        Map<String, Object> rawNodes = DefinitionFolder.map(fields.get("nodes"), "nodes");
        if (rawNodes.isEmpty()) throw new IllegalArgumentException("a dialog needs nodes");
        rawNodes.forEach((nodeId, raw) -> nodes.put(nodeId, node(nodeId, DefinitionFolder.map(raw, "node " + nodeId))));
        String start = DefinitionFolder.string(fields, "start", rawNodes.keySet().iterator().next());
        if (!nodes.containsKey(start)) throw new IllegalArgumentException("start node " + start + " does not exist");
        List<Entry> entries = new ArrayList<>();
        List<Object> rawEntries = DefinitionFolder.list(fields.get("entries"), "entries");
        for (int i = 0; i < rawEntries.size(); i++) {
            Map<String, Object> entry = DefinitionFolder.map(rawEntries.get(i), "entry " + (i + 1));
            String node = DefinitionFolder.string(entry, "node", "");
            if (!nodes.containsKey(node)) throw new IllegalArgumentException("entry " + (i + 1) + ": node " + node + " does not exist");
            Code condition = condition(entry.get("if"), "entry " + (i + 1));
            if (condition == null) throw new IllegalArgumentException("entry " + (i + 1) + " needs if");
            entries.add(new Entry(condition, node));
        }
        for (Node node : nodes.values())
            for (Option option : node.options())
                if (!option.next().equals(END) && !nodes.containsKey(option.next()))
                    throw new IllegalArgumentException("node " + node.id() + ": next " + option.next() + " does not exist");
        return new DialogDefinition(id, start, entries, nodes);
    }

    private static Node node(String id, Map<String, Object> fields) {
        List<Option> options = new ArrayList<>();
        List<Object> raw = DefinitionFolder.list(fields.get("options"), "node " + id + " options");
        for (int i = 0; i < raw.size(); i++) {
            String where = "node " + id + " option " + (i + 1);
            Map<String, Object> option = DefinitionFolder.map(raw.get(i), where);
            String text = DefinitionFolder.string(option, "text", "").trim();
            if (text.isEmpty()) throw new IllegalArgumentException(where + " needs text");
            String call = DefinitionFolder.string(option, "call", "").trim();
            if (!call.isEmpty() && !call.matches("[a-z0-9_.\\-/]+\\.[A-Za-z_][A-Za-z0-9_]*"))
                throw new IllegalArgumentException(where + ": call must be SCRIPTID.FUNCTION");
            options.add(new Option(text, condition(option.get("if"), where), action(option.get("do"), where), call,
                    DefinitionFolder.string(option, "run_script", "").trim(),
                    DefinitionFolder.string(option, "next", END).trim(),
                    Requirement.parseList(option.get("requirements"), where + " requirements")));
        }
        return new Node(id, DefinitionFolder.string(fields, "speaker", "").trim(),
                DefinitionFolder.string(fields, "text", "").trim(), options);
    }

    /** Variable the compiled condition stores its value in. */
    public static final String RESULT = "__result";

    static Code condition(Object value, String where) {
        if (value == null) return null;
        String source = String.valueOf(value).trim();
        if (source.isEmpty()) return null;
        if (source.contains("\n")) throw new IllegalArgumentException(where + ": if must be one expression");
        return compile(RESULT + " = (" + source + ")\n", source, where + " if");
    }

    static Code action(Object value, String where) {
        if (value == null) return null;
        List<String> lines = value instanceof List<?> list ? list.stream().map(String::valueOf).toList()
                : List.of(String.valueOf(value).split("\n"));
        StringBuilder source = new StringBuilder();
        for (String line : lines) if (!line.isBlank()) source.append(line.stripTrailing()).append('\n');
        if (source.isEmpty()) return null;
        return compile(source.toString(), source.toString().trim(), where + " do");
    }

    private static Code compile(String code, String source, String where) {
        try {
            return new Code(source, Program.compile(code));
        } catch (ScriptError error) {
            throw new IllegalArgumentException(where + ": " + error.reason());
        }
    }
}
