package ekuzo.crazyworldprogression.quest;

import ekuzo.crazyworldprogression.config.DefinitionFolder;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * One quest from config/cwp/quests/ID.yml:
 * <pre>
 * id: rescue_miller
 * title: The Missing Miller
 * description: The miller went to the old cave and never came back.
 * requires: [arrival]          # quests that must be done first
 * repeatable: false
 * steps:
 *   - id: ask_guard
 *     text: Ask the gate guard about the miller
 *     type: talk
 *     npc: gate_guard
 *     complete: open          # open (default): opening the NPC's dialog; action: a dialog action does it
 *   - id: wolves
 *     text: Kill wolves on the road
 *     type: kill
 *     entity: minecraft:wolf  # an entity id, a MobForge template or a script tag
 *     count: 5
 *   - id: cave
 *     text: Clear the cave's first hall
 *     type: dungeon_phase
 *     dungeon: miller_cave     # the portal or the pocket
 *     encounter: 1
 *   - id: protect
 *     text: Keep the miller alive
 *     type: defend
 *     npc: miller
 *     reset_to: ask_guard      # used when the miller dies for real
 *   - id: home
 *     text: Bring the miller home
 *     type: escort
 *     npc: miller
 *     rewards:
 *       - item: minecraft:bread
 *         count: 3
 *   - id: report
 *     text: Report back
 *     type: script             # only scripts and dialogs advance it
 * rewards:
 *   - currency: crazy-world-progression:gold
 *     amount: 50
 *   - skill_xp: fighting
 *     amount: 200
 *   - loot_pool: crazy-world-progression:village_chest
 *   - loot_table: minecraft:chests/village/village_weaponsmith
 * </pre>
 */
public record QuestDefinition(String id, String title, String description, List<String> requires, boolean repeatable,
                              List<Step> steps, List<Reward> rewards) {
    public QuestDefinition {
        requires = List.copyOf(requires);
        steps = List.copyOf(steps);
        rewards = List.copyOf(rewards);
    }

    public enum Type { TALK, KILL, DUNGEON_PHASE, DEFEND, ESCORT, SCRIPT }

    /**
     * {@code target} is the entity or template of kill steps, {@code dungeon} the portal or pocket of dungeon_phase
     * steps; {@code completeOnOpen} only matters for talk steps.
     */
    public record Step(String id, String text, Type type, String npc, String target, String dungeon, int encounter,
                       int count, String resetTo, boolean completeOnOpen, List<Reward> rewards) {
        public Step {
            rewards = List.copyOf(rewards);
        }

        public String typeName() { return type.name().toLowerCase(Locale.ROOT); }
    }

    /** kind: currency, item, skill_xp, loot_pool or loot_table; amount is the count, XP or rolls. */
    public record Reward(String kind, String id, long amount) {
        public static final List<String> KINDS = List.of("currency", "item", "skill_xp", "loot_pool", "loot_table");

        public String describe() {
            return switch (kind) {
                case "currency" -> amount + " " + id;
                case "item" -> amount + "× " + id;
                case "skill_xp" -> amount + " " + id + " XP";
                default -> (amount > 1 ? amount + "× " : "") + id;
            };
        }
    }

    public Step step(String stepId) {
        for (Step step : steps) if (step.id().equals(stepId)) return step;
        return null;
    }

    public int index(String stepId) {
        for (int i = 0; i < steps.size(); i++) if (steps.get(i).id().equals(stepId)) return i;
        return -1;
    }

    public List<String> stepIds() { return steps.stream().map(Step::id).toList(); }

    public static QuestDefinition parse(Map<String, Object> fields) {
        String id = DefinitionFolder.id(fields);
        List<Step> steps = new ArrayList<>();
        Set<String> stepIds = new HashSet<>();
        List<Object> rawSteps = DefinitionFolder.list(fields.get("steps"), "steps");
        for (int i = 0; i < rawSteps.size(); i++) {
            Step step = step(DefinitionFolder.map(rawSteps.get(i), "step " + (i + 1)), i);
            if (!stepIds.add(step.id())) throw new IllegalArgumentException("step id " + step.id() + " is used twice");
            steps.add(step);
        }
        if (steps.isEmpty()) throw new IllegalArgumentException("a quest needs at least one step");
        for (Step step : steps)
            if (!step.resetTo().isEmpty() && !stepIds.contains(step.resetTo()))
                throw new IllegalArgumentException("step " + step.id() + ": reset_to " + step.resetTo() + " is not a step of this quest");
        List<String> requires = DefinitionFolder.strings(fields, "requires").stream().map(String::trim)
                .filter(value -> !value.isEmpty()).toList();
        if (requires.contains(id)) throw new IllegalArgumentException("a quest cannot require itself");
        return new QuestDefinition(id, DefinitionFolder.string(fields, "title", id),
                DefinitionFolder.string(fields, "description", ""), requires,
                DefinitionFolder.bool(fields, "repeatable", false), steps, rewards(fields.get("rewards"), "rewards"));
    }

    private static Step step(Map<String, Object> fields, int index) {
        String where = "step " + (index + 1);
        String id = DefinitionFolder.string(fields, "id", "step" + (index + 1)).trim().toLowerCase(Locale.ROOT);
        if (!DefinitionFolder.SAFE_ID.matcher(id).matches()) throw new IllegalArgumentException(where + ": invalid id " + id);
        where = "step " + id;
        Type type;
        try {
            type = Type.valueOf(DefinitionFolder.string(fields, "type", "script").trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException exception) {
            throw new IllegalArgumentException(where + ": type must be talk, kill, dungeon_phase, defend, escort or script");
        }
        String npc = DefinitionFolder.string(fields, "npc", "").trim();
        if ((type == Type.TALK || type == Type.DEFEND || type == Type.ESCORT) && npc.isEmpty())
            throw new IllegalArgumentException(where + ": a " + type.name().toLowerCase(Locale.ROOT) + " step needs npc");
        String target = DefinitionFolder.string(fields, "entity", DefinitionFolder.string(fields, "template",
                DefinitionFolder.string(fields, "mob", ""))).trim();
        if (type == Type.KILL && target.isEmpty()) throw new IllegalArgumentException(where + ": a kill step needs entity (or template)");
        String dungeon = DefinitionFolder.string(fields, "dungeon", DefinitionFolder.string(fields, "pocket", "")).trim();
        int encounter = DefinitionFolder.integer(fields, "encounter", 1);
        if (type == Type.DUNGEON_PHASE && (dungeon.isEmpty() || encounter < 1))
            throw new IllegalArgumentException(where + ": a dungeon_phase step needs dungeon and an encounter of 1 or more");
        int count = DefinitionFolder.integer(fields, "count", 1);
        if (count < 1) throw new IllegalArgumentException(where + ": count must be 1 or more");
        String complete = DefinitionFolder.string(fields, "complete", "open").trim().toLowerCase(Locale.ROOT);
        if (!complete.equals("open") && !complete.equals("action"))
            throw new IllegalArgumentException(where + ": complete must be open or action");
        return new Step(id, DefinitionFolder.string(fields, "text", id), type, npc, target, dungeon, encounter, count,
                DefinitionFolder.string(fields, "reset_to", "").trim().toLowerCase(Locale.ROOT), complete.equals("open"),
                rewards(fields.get("rewards"), where + " rewards"));
    }

    static List<Reward> rewards(Object value, String where) {
        List<Reward> rewards = new ArrayList<>();
        for (Object item : DefinitionFolder.list(value, where)) {
            Map<String, Object> fields = DefinitionFolder.map(item, where);
            String kind = null;
            for (String candidate : Reward.KINDS) if (fields.containsKey(candidate)) {
                if (kind != null) throw new IllegalArgumentException(where + ": one reward per list entry");
                kind = candidate;
            }
            if (kind == null) throw new IllegalArgumentException(where + ": a reward needs one of " + String.join(", ", Reward.KINDS));
            String id = DefinitionFolder.string(fields, kind, "").trim();
            if (id.isEmpty()) throw new IllegalArgumentException(where + ": " + kind + " needs an id");
            long amount = DefinitionFolder.integer(fields, kind.equals("item") ? "count" : kind.startsWith("loot") ? "rolls" : "amount",
                    DefinitionFolder.integer(fields, "amount", DefinitionFolder.integer(fields, "count", 1)));
            if (amount < 1) throw new IllegalArgumentException(where + ": " + kind + " amount must be 1 or more");
            rewards.add(new Reward(kind, id, amount));
        }
        return rewards;
    }
}
