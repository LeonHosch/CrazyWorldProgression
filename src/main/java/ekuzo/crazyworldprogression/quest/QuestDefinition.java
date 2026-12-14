package ekuzo.crazyworldprogression.quest;

import ekuzo.crazyworldprogression.config.DefinitionFolder;
import ekuzo.crazyworldprogression.requirements.Requirement;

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
 * requirements:                # anything else the player needs (see Requirement): skill levels,
 *   - skill: farming           # advancements, reputation, clan level and members, server stats
 *     level: 3
 * repeatable: false            # repeating it gives no rewards again (only the first completion does)
 * daily: village               # a daily quest of the pool "village" (or true: the pool "daily"); each day
 *                              # everyone gets the same quests of each pool (config/cwp/quest_settings.yml)
 *                              # and may do each once; dailies reward every day
 * scope: player                # clan: a clan quest, started by a clan officer or leader, progress shared by
 *                              # the whole clan; every member who helped gets the rewards once
 * chain: The Miller            # journal: shown with the quest, sorts quests of a chain by order
 * order: 2
 * hidden: false                # true: not listed as available ("???") in the journal until started
 * giver: Gate guard at the north gate   # who or where starts it (shown while it is available; default from start)
 * start:                       # where the quest starts (the journal names it and can guide there):
 *   npc: gate_guard            #   the NPC offers it: its dialog gets an option to accept it (by_dialog: true:
 *                              #   the dialog starts it itself with quest_start; NPCs without dialog start it on talk)
 *   # location: {x: 10, z: 20, radius: 6}   entering the place starts it (offer: true: a chat button to accept)
 *   # box: {from: {x: 0, y: 60, z: 0}, to: {x: 10, y: 70, z: 10}}   the same for a box
 *   # dungeon: miller_cave     entering that portal's (or pocket's) instance starts it for everyone entering
 * outcomes:                    # other endings with their own rewards (instead of the quest's rewards)
 *   kept_seeds:
 *     text: You kept the seeds for yourself.
 *     rewards:
 *       - reputation: gardener
 *         amount: -5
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
 *   - id: wheat
 *     text: Harvest 10 wheat
 *     type: harvest            # breaking fully grown crops of this kind (wheat, carrots, nether_wart, melon, ...)
 *     crop: minecraft:wheat
 *     count: 10
 *   - id: well
 *     text: Look at the old well
 *     type: reach              # done when the player is within radius of location
 *     location: {x: 120, y: 64, z: -40, dimension: overworld, radius: 4}
 *                              # any step may have a location (or an npc): the journal can guide there
 *   - id: herbs
 *     text: Find 3 moonpetals in the old forest
 *     type: collect            # picking the item up (item or #tag, like deliver) counts
 *     item: minecraft:allium
 *     count: 3
 *     area: {x: 300, z: -120, radius: 60, dimension: overworld}
 *                              # any step may have an area: shown on maps as the place to search; kill, harvest and
 *                              # collect steps with an area only count there. A box: area: {from: {x: 0, z: 0}, to: {x: 50, z: 80}}
 *                              # shown_at: {x: 320, z: -90} inside area: moves only the circle (or box) drawn on maps
 *                              # and the guide's target, so the map need not give the exact spot away; what counts
 *                              # stays where x/z (or from/to) say
 *   - id: ruins
 *     text: Investigate the ruins
 *     type: search             # several finds in one area (area required); the step's count is the number of finds,
 *     area: {x: 410, z: 75, radius: 40, shown_at: {x: 430, z: 60}}   # each counts once ("Found: Diary (1/3)")
 *     finds:                   # each with a name and exactly one of:
 *       - name: Diary
 *         item: minecraft:writable_book   #   item (id or #tag): picking it up inside the area
 *       - name: Skeleton
 *         block: minecraft:skeleton_skull #   block: right-clicking such a block inside the area
 *       - name: Sword
 *         entity: minecraft:armor_stand   #   entity (id, MobForge template or tag, like kill steps): killing it inside
 *                              #   the area, or right-clicking it when it is not a living mob (armor stands, item
 *                              #   frames, NPCs)
 *       - name: Old letter
 *         item: minecraft:written_book    # an item find can be placed in the world instead of found as a drop:
 *         at: {x: 415, y: 64, z: 80}      #   the block it lies in (inside the area)
 *         on: wall                        #   ground (default) or wall: hung like in an item frame (no frame)
 *         facing: south                   #   for wall: away from the wall (north, south, east or west)
 *         pages: ["Day 3. The well is dry...", "They came at night."]   # optional book text (author: optional)
 *         keep: false                     #   true: the item stays after the quest
 *                              # placed finds show only to players on the step who have not found them; right-click
 *                              # gives the item as a quest item (no dropping or putting away, kept on death, gone
 *                              # when the quest ends but kept in the journal's collection). Losing it anyway (a bug,
 *                              # an admin) resets the whole search step
 *   - id: bread
 *     text: Bring the guard 5 bread
 *     type: deliver            # the NPC's dialog gets an option to hand the items in (taken from the inventory)
 *     npc: gate_guard
 *     item: minecraft:bread
 *     count: 5
 *     min_quality: fine        # optional: only items of this quality or better (miserable .. perfect); without it
 *                              # every quality counts (only the item matters; item: #minecraft:flowers takes a tag)
 *     next: report             # the step after this one (default: the next in the list); end: the quest is done
 *     outcome: ""              # with next: end, the outcome the quest ends with
 *                              # dialogs and scripts can also jump (quest_set_step) or end it (quest_complete)
 * rewards:
 *   - currency: crazy-world-progression:gold
 *     amount: 50
 *   - skill_xp: fighting
 *     amount: 200
 *   - loot_pool: crazy-world-progression:village_chest
 *   - loot_table: minecraft:chests/village/village_weaponsmith
 *   - reputation: gate_guard   # reputation with an NPC (may be negative)
 *     amount: 10
 *   - clan_xp: 200             # XP for the player's clan (for a clan quest: once for the clan)
 * </pre>
 */
public record QuestDefinition(String id, String title, String description, List<String> requires, boolean repeatable,
                              List<Step> steps, List<Reward> rewards, Journal journal, List<Requirement> requirements,
                              boolean clan, String daily, Start start, Map<String, Outcome> outcomes) {
    public static final String END = "end";

    public QuestDefinition {
        requires = List.copyOf(requires);
        steps = List.copyOf(steps);
        rewards = List.copyOf(rewards);
        requirements = List.copyOf(requirements);
        daily = daily == null ? "" : daily;
        start = start == null ? Start.NONE : start;
        outcomes = Map.copyOf(outcomes);
    }

    /** Another ending of the quest, with its own text and rewards. */
    public record Outcome(String text, List<Reward> rewards) {
        public Outcome {
            rewards = List.copyOf(rewards);
        }
    }

    /** The rewards of completing with {@code outcome} ("" or unknown: the quest's own rewards). */
    public List<Reward> rewardsFor(String outcome) {
        Outcome found = outcome == null ? null : outcomes.get(outcome);
        return found == null ? rewards : found.rewards();
    }

    /**
     * Where the quest starts: offered by an NPC ({@code byDialog}: its dialog starts it itself), on entering a place
     * (a location or a box; {@code offer}: a chat button to accept instead of starting at once), or on entering a
     * dungeon or raid instance. NONE: only scripts, dialogs and admins start it.
     */
    public record Start(String npc, boolean byDialog, Location location, Box box, String dungeon, boolean offer) {
        public static final Start NONE = new Start("", false, null, null, "", false);

        public boolean none() { return npc.isEmpty() && location == null && box == null && dungeon.isEmpty(); }

        /** Whether a player at this place is in the start area. */
        public boolean inside(String dimension, double x, double y, double z) {
            return location != null && location.contains(dimension, x, y, z) || box != null && box.contains(dimension, x, y, z);
        }
    }

    /** A box of blocks (both corners included). */
    public record Box(String dimension, double minX, double minY, double minZ, double maxX, double maxY, double maxZ) {
        public boolean contains(String dimension, double x, double y, double z) {
            return this.dimension.equals(dimension) && x >= minX && x < maxX + 1 && y >= minY && y < maxY + 1
                    && z >= minZ && z < maxZ + 1;
        }

        public double centerX() { return (minX + maxX + 1) / 2; }
        public double centerY() { return minY; }
        public double centerZ() { return (minZ + maxZ + 1) / 2; }
    }

    /** A daily quest (of the pool {@link #daily}). */
    public boolean isDaily() { return !daily.isEmpty(); }

    public enum Type { TALK, KILL, DUNGEON_PHASE, DEFEND, ESCORT, SCRIPT, REACH, DELIVER, HARVEST, COLLECT, SEARCH }

    /**
     * An area a step happens in (shown on maps as where to search): a circle ({@code round}, radius {@code sizeX}) or a
     * box from (minX, minZ) to (maxX, maxZ) as {@code x, z, sizeX, sizeZ} = its corner and size. Any height.
     * {@code shownX, shownZ} (NaN: not set) is where maps and the guide show its middle instead of the real one.
     */
    public record Area(String dimension, boolean round, double x, double z, double sizeX, double sizeZ,
                       double shownX, double shownZ) {
        public Area(String dimension, boolean round, double x, double z, double sizeX, double sizeZ) {
            this(dimension, round, x, z, sizeX, sizeZ, Double.NaN, Double.NaN);
        }

        /** Whether shown_at moves the area on maps. */
        public boolean moved() { return !Double.isNaN(shownX) && !Double.isNaN(shownZ); }

        /** The area as maps show it: the same size, its middle at shown_at (itself when not moved). */
        public Area shown() {
            if (!moved()) return this;
            return round ? new Area(dimension, true, shownX, shownZ, sizeX, sizeZ)
                    : new Area(dimension, false, shownX - sizeX / 2, shownZ - sizeZ / 2, sizeX, sizeZ);
        }

        public boolean contains(String dimension, double px, double pz) {
            if (!this.dimension.equals(dimension)) return false;
            if (round) {
                double dx = px - x, dz = pz - z;
                return dx * dx + dz * dz <= sizeX * sizeX;
            }
            return px >= x && px < x + sizeX && pz >= z && pz < z + sizeZ;
        }

        public double centerX() { return round ? x : x + sizeX / 2; }

        public double centerZ() { return round ? z : z + sizeZ / 2; }
    }

    /** Item qualities a deliver step can ask for at least (min_quality), lowest first. */
    public static final List<String> QUALITIES = List.of("miserable", "normal", "fine", "superior", "perfect");

    /**
     * How the quest shows in the journal: {@code chain} groups quests of a series (in {@code order}), {@code hidden}
     * keeps it from being listed as available ("???"), and {@code giver} says who or where starts it.
     */
    public record Journal(String chain, int order, boolean hidden, String giver) {
        public static final Journal NONE = new Journal("", 0, false, "");
    }

    /**
     * A place a step points to (the journal can guide there; reach steps complete within {@code radius}). Without y
     * ({@code NaN}) any height counts.
     */
    public record Location(String dimension, double x, double y, double z, double radius) {
        public static final double DEFAULT_RADIUS = 5;

        public boolean contains(String dimension, double px, double py, double pz) {
            if (!this.dimension.equals(dimension)) return false;
            double dx = px - x, dy = py - y, dz = pz - z;
            return dx * dx + dz * dz <= radius * radius && (Double.isNaN(y) || Math.abs(dy) <= Math.max(radius, 4));
        }
    }

    /**
     * One find of a search step: its shown name and what finds it ({@code kind} item, block or entity, and the id).
     * {@code placed} (null: none) puts an item find into the world as a quest prop (see {@link Placed}).
     */
    public record Find(String name, String kind, String target, Placed placed) {
        public static final List<String> KINDS = List.of("item", "block", "entity");

        public Find(String name, String kind, String target) { this(name, kind, target, null); }
    }

    /**
     * An item find placed in the world ({@code at}): the item lies on the ground of block (x, y, z) or hangs on a wall
     * there like in an item frame (without one), facing {@code facing} (north, south, east or west: away from the
     * wall). Only players on the step who have not found it yet see it; right-clicking it gives them the item as a
     * quest item and counts the find. Quest items cannot be dropped or put away and stay on death; they leave the
     * inventory when the quest ends ({@code keep}: they stay) and are kept in the journal's collection. {@code pages}
     * (and {@code author}) write a book's text into a writable or written book.
     */
    public record Placed(int x, int y, int z, boolean wall, String facing, boolean keep, List<String> pages, String author) {
        public static final List<String> FACINGS = List.of("north", "south", "east", "west");

        public Placed {
            pages = pages == null ? List.of() : List.copyOf(pages);
            facing = facing == null ? "" : facing;
            author = author == null ? "" : author;
        }
    }

    /**
     * {@code target} is the entity or template of kill steps, {@code dungeon} the portal or pocket of dungeon_phase
     * steps, the item (or #tag) of deliver steps, the crop of harvest steps; {@code minQuality} the lowest quality a deliver
 * step takes ("" any); {@code completeOnOpen} only matters for talk steps. {@code next} names the step
     * after this one ("" the next in the list, "end" the end of the quest, with {@code outcome}). {@code finds} are
     * a search step's finds (its count is their number).
     */
    public record Step(String id, String text, Type type, String npc, String target, String dungeon, int encounter,
                       int count, String resetTo, boolean completeOnOpen, List<Reward> rewards, Location location,
                       String next, String outcome, String minQuality, Area area, List<Find> finds) {
        public Step {
            rewards = List.copyOf(rewards);
            minQuality = minQuality == null ? "" : minQuality;
            finds = finds == null ? List.of() : List.copyOf(finds);
        }

        /** Whether an event at this place counts for the step: anywhere without an area, else inside it. */
        public boolean inArea(String dimension, double x, double z) { return area == null || area.contains(dimension, x, z); }

        public String typeName() { return type.name().toLowerCase(Locale.ROOT); }
    }

    /**
     * kind: currency, item, skill_xp, loot_pool, loot_table, reputation (id the NPC) or clan_xp (no id); amount is the
     * count, XP, rolls or reputation.
     */
    public record Reward(String kind, String id, long amount) {
        public static final List<String> KINDS = List.of("currency", "item", "skill_xp", "loot_pool", "loot_table",
                "reputation", "clan_xp");

        /** Clan XP goes to the clan, not to a player. */
        public boolean forClan() { return kind.equals("clan_xp"); }

        public String describe() {
            return switch (kind) {
                case "currency" -> amount + " " + id;
                case "item" -> amount + "× " + id;
                case "skill_xp" -> amount + " " + id + " XP";
                case "reputation" -> (amount > 0 ? "+" : "") + amount + " reputation with " + id;
                case "clan_xp" -> amount + " clan XP";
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
        Map<String, Outcome> outcomes = new java.util.LinkedHashMap<>();
        DefinitionFolder.map(fields.get("outcomes"), "outcomes").forEach((name, raw) -> {
            Map<String, Object> outcome = DefinitionFolder.map(raw, "outcome " + name);
            outcomes.put(name.trim().toLowerCase(Locale.ROOT), new Outcome(DefinitionFolder.string(outcome, "text", "").trim(),
                    rewards(outcome.get("rewards"), "outcome " + name + " rewards")));
        });
        for (Step step : steps) {
            if (!step.resetTo().isEmpty() && !stepIds.contains(step.resetTo()))
                throw new IllegalArgumentException("step " + step.id() + ": reset_to " + step.resetTo() + " is not a step of this quest");
            if (!step.next().isEmpty() && !step.next().equals(END) && !stepIds.contains(step.next()))
                throw new IllegalArgumentException("step " + step.id() + ": next " + step.next() + " is not a step of this quest (or end)");
            if (!step.outcome().isEmpty() && !outcomes.containsKey(step.outcome()))
                throw new IllegalArgumentException("step " + step.id() + ": outcome " + step.outcome() + " is not in outcomes");
        }
        List<String> requires = DefinitionFolder.strings(fields, "requires").stream().map(String::trim)
                .filter(value -> !value.isEmpty()).toList();
        if (requires.contains(id)) throw new IllegalArgumentException("a quest cannot require itself");
        List<Requirement> requirements = new ArrayList<>();
        for (String quest : requires) requirements.add(Requirement.quest(quest));
        requirements.addAll(Requirement.parseList(fields.get("requirements"), "requirements"));
        if (requirements.contains(Requirement.quest(id))) throw new IllegalArgumentException("a quest cannot require itself");
        String scope = DefinitionFolder.string(fields, "scope", "player").trim().toLowerCase(Locale.ROOT);
        if (!scope.equals("player") && !scope.equals("clan")) throw new IllegalArgumentException("scope must be player or clan");
        Object dailyValue = fields.get("daily");
        String daily = dailyValue == null || dailyValue instanceof Boolean flag && !flag
                || String.valueOf(dailyValue).trim().equalsIgnoreCase("false") ? ""
                : dailyValue instanceof Boolean || String.valueOf(dailyValue).trim().equalsIgnoreCase("true") ? "daily"
                : String.valueOf(dailyValue).trim().toLowerCase(Locale.ROOT);
        if (!daily.isEmpty() && !DefinitionFolder.SAFE_ID.matcher(daily).matches())
            throw new IllegalArgumentException("daily must be true or a pool name");
        return new QuestDefinition(id, DefinitionFolder.string(fields, "title", id),
                DefinitionFolder.string(fields, "description", ""), requires,
                DefinitionFolder.bool(fields, "repeatable", false), steps, rewards(fields.get("rewards"), "rewards"),
                new Journal(DefinitionFolder.string(fields, "chain", "").trim(), DefinitionFolder.integer(fields, "order", 0),
                        DefinitionFolder.bool(fields, "hidden", false), DefinitionFolder.string(fields, "giver", "").trim()),
                requirements, scope.equals("clan"), daily, start(fields.get("start")), outcomes);
    }

    static Start start(Object value) {
        if (value == null) return Start.NONE;
        Map<String, Object> fields = DefinitionFolder.map(value, "start");
        String npc = DefinitionFolder.string(fields, "npc", "").trim().toLowerCase(Locale.ROOT);
        Location location = location(fields.get("location"), "start");
        Box box = box(fields.get("box"));
        String dungeon = DefinitionFolder.string(fields, "dungeon", DefinitionFolder.string(fields, "pocket", "")).trim();
        int kinds = (npc.isEmpty() ? 0 : 1) + (location == null ? 0 : 1) + (box == null ? 0 : 1) + (dungeon.isEmpty() ? 0 : 1);
        if (kinds != 1) throw new IllegalArgumentException("start needs exactly one of npc, location, box or dungeon");
        return new Start(npc, DefinitionFolder.bool(fields, "by_dialog", false), location, box, dungeon,
                DefinitionFolder.bool(fields, "offer", false));
    }

    private static Box box(Object value) {
        if (value == null) return null;
        Map<String, Object> fields = DefinitionFolder.map(value, "start box");
        Map<String, Object> from = DefinitionFolder.map(fields.get("from"), "start box from");
        Map<String, Object> to = DefinitionFolder.map(fields.get("to"), "start box to");
        for (Map<String, Object> corner : List.of(from, to))
            for (String axis : List.of("x", "y", "z"))
                if (!(corner.get(axis) instanceof Number)) throw new IllegalArgumentException("start box needs from and to with x, y and z");
        String dimension = DefinitionFolder.string(fields, "dimension", "minecraft:overworld").trim();
        if (!dimension.contains(":")) dimension = "minecraft:" + dimension;
        double[] a = {num(from, "x"), num(from, "y"), num(from, "z")}, b = {num(to, "x"), num(to, "y"), num(to, "z")};
        return new Box(dimension, Math.min(a[0], b[0]), Math.min(a[1], b[1]), Math.min(a[2], b[2]),
                Math.max(a[0], b[0]), Math.max(a[1], b[1]), Math.max(a[2], b[2]));
    }

    private static double num(Map<String, Object> fields, String key) { return ((Number) fields.get(key)).doubleValue(); }

    private static Step step(Map<String, Object> fields, int index) {
        String where = "step " + (index + 1);
        String id = DefinitionFolder.string(fields, "id", "step" + (index + 1)).trim().toLowerCase(Locale.ROOT);
        if (!DefinitionFolder.SAFE_ID.matcher(id).matches()) throw new IllegalArgumentException(where + ": invalid id " + id);
        if (id.equals(END)) throw new IllegalArgumentException(where + ": a step cannot be called end");
        where = "step " + id;
        Type type;
        try {
            type = Type.valueOf(DefinitionFolder.string(fields, "type", "script").trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException exception) {
            throw new IllegalArgumentException(where + ": type must be talk, kill, dungeon_phase, defend, escort, reach, deliver, harvest, collect, search or script");
        }
        String npc = DefinitionFolder.string(fields, "npc", "").trim();
        if ((type == Type.TALK || type == Type.DEFEND || type == Type.ESCORT || type == Type.DELIVER) && npc.isEmpty())
            throw new IllegalArgumentException(where + ": a " + type.name().toLowerCase(Locale.ROOT) + " step needs npc");
        String target = DefinitionFolder.string(fields, "entity", DefinitionFolder.string(fields, "template",
                DefinitionFolder.string(fields, "mob", DefinitionFolder.string(fields, "item",
                        DefinitionFolder.string(fields, "block", DefinitionFolder.string(fields, "crop", "")))))).trim();
        if ((type == Type.DELIVER || type == Type.COLLECT) && target.isEmpty())
            throw new IllegalArgumentException(where + ": a " + type.name().toLowerCase(Locale.ROOT) + " step needs item");
        if (type == Type.HARVEST && target.isEmpty()) throw new IllegalArgumentException(where + ": a harvest step needs crop");
        if ((type == Type.DELIVER || type == Type.HARVEST || type == Type.COLLECT) && !target.contains(":"))
            target = target.startsWith("#") ? "#minecraft:" + target.substring(1) : "minecraft:" + target;
        String minQuality = DefinitionFolder.string(fields, "min_quality", "").trim().toLowerCase(Locale.ROOT);
        if (!minQuality.isEmpty() && !QUALITIES.contains(minQuality))
            throw new IllegalArgumentException(where + ": min_quality must be one of " + String.join(", ", QUALITIES));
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
        Location location = location(fields.get("location"), where);
        if (type == Type.REACH && location == null) throw new IllegalArgumentException(where + ": a reach step needs location");
        Area area = area(fields.get("area"), where);
        List<Find> finds = List.of();
        if (type == Type.SEARCH) {
            if (area == null) throw new IllegalArgumentException(where + ": a search step needs area");
            finds = finds(fields.get("finds"), where);
            count = finds.size();
            for (Find find : finds)
                if (find.placed() != null && !area.contains(area.dimension(), find.placed().x() + 0.5, find.placed().z() + 0.5))
                    throw new IllegalArgumentException(where + " (" + find.name() + "): at lies outside the step's area");
        } else if (fields.containsKey("finds")) {
            throw new IllegalArgumentException(where + ": only search steps have finds");
        }
        return new Step(id, DefinitionFolder.string(fields, "text", id), type, npc, target, dungeon, encounter, count,
                DefinitionFolder.string(fields, "reset_to", "").trim().toLowerCase(Locale.ROOT), complete.equals("open"),
                rewards(fields.get("rewards"), where + " rewards"), location,
                DefinitionFolder.string(fields, "next", "").trim().toLowerCase(Locale.ROOT),
                DefinitionFolder.string(fields, "outcome", "").trim().toLowerCase(Locale.ROOT), minQuality, area, finds);
    }

    /** finds: a list of {name, and one of item (id or #tag), block (id) or entity (id, template or tag)}. */
    static List<Find> finds(Object value, String where) {
        if (value == null) throw new IllegalArgumentException(where + ": a search step needs finds (a list of things to find)");
        List<Object> raw = DefinitionFolder.list(value, where + " finds");
        if (raw.isEmpty()) throw new IllegalArgumentException(where + ": a search step needs at least one find");
        List<Find> finds = new ArrayList<>();
        Set<String> names = new HashSet<>();
        for (int i = 0; i < raw.size(); i++) {
            String at = where + " find " + (i + 1);
            Map<String, Object> fields = DefinitionFolder.map(raw.get(i), at);
            String name = DefinitionFolder.string(fields, "name", "").trim();
            if (name.isEmpty()) throw new IllegalArgumentException(at + ": a find needs a name");
            if (!names.add(name.toLowerCase(Locale.ROOT))) throw new IllegalArgumentException(at + ": the find " + name + " is listed twice");
            String kind = null;
            for (String candidate : Find.KINDS) if (fields.containsKey(candidate)) {
                if (kind != null) throw new IllegalArgumentException(at + " (" + name + "): only one of item, block or entity");
                kind = candidate;
            }
            if (kind == null) throw new IllegalArgumentException(at + " (" + name + "): a find needs one of item, block or entity");
            String target = DefinitionFolder.string(fields, kind, "").trim();
            if (target.isEmpty() || target.equals("#")) throw new IllegalArgumentException(at + " (" + name + "): " + kind + " needs an id");
            if (!kind.equals("entity")) {
                if (target.startsWith("#") && kind.equals("block"))
                    throw new IllegalArgumentException(at + " (" + name + "): block takes a block id, not a tag");
                if (!target.contains(":")) target = target.startsWith("#") ? "#minecraft:" + target.substring(1) : "minecraft:" + target;
            }
            finds.add(new Find(name, kind, target, placed(fields, kind, target, at + " (" + name + ")")));
        }
        return finds;
    }

    /** A find's at/on/facing/keep/pages/author, or null without at. */
    static Placed placed(Map<String, Object> fields, String kind, String target, String where) {
        // YAML 1.1 reads the key on as the boolean true.
        if (!fields.containsKey("on") && fields.containsKey("true")) {
            fields = new java.util.LinkedHashMap<>(fields);
            fields.put("on", fields.remove("true"));
        }
        if (!fields.containsKey("at")) {
            for (String key : List.of("on", "facing", "keep", "pages", "author"))
                if (fields.containsKey(key)) throw new IllegalArgumentException(where + ": " + key + " only goes with at");
            return null;
        }
        if (!kind.equals("item") || target.startsWith("#"))
            throw new IllegalArgumentException(where + ": at places an item, so the find needs item with an item id (not a tag)");
        Map<String, Object> at = DefinitionFolder.map(fields.get("at"), where + " at");
        for (String axis : List.of("x", "y", "z"))
            if (!(at.get(axis) instanceof Number)) throw new IllegalArgumentException(where + ": at needs numbers x, y and z");
        String on = DefinitionFolder.string(fields, "on", "ground").trim().toLowerCase(Locale.ROOT);
        if (!on.equals("ground") && !on.equals("wall")) throw new IllegalArgumentException(where + ": on must be ground or wall");
        String facing = DefinitionFolder.string(fields, "facing", "").trim().toLowerCase(Locale.ROOT);
        if (on.equals("wall") && !Placed.FACINGS.contains(facing))
            throw new IllegalArgumentException(where + ": on: wall needs facing: north, south, east or west (away from the wall)");
        if (on.equals("ground") && !facing.isEmpty() && !Placed.FACINGS.contains(facing))
            throw new IllegalArgumentException(where + ": facing must be north, south, east or west");
        List<String> pages = fields.containsKey("pages") ? DefinitionFolder.strings(fields, "pages") : List.of();
        if ((!pages.isEmpty() || fields.containsKey("author"))
                && !target.equals("minecraft:writable_book") && !target.equals("minecraft:written_book"))
            throw new IllegalArgumentException(where + ": pages and author need a writable_book or written_book");
        return new Placed((int) Math.floor(((Number) at.get("x")).doubleValue()), (int) Math.floor(((Number) at.get("y")).doubleValue()),
                (int) Math.floor(((Number) at.get("z")).doubleValue()), on.equals("wall"), facing,
                DefinitionFolder.bool(fields, "keep", false), pages, DefinitionFolder.string(fields, "author", "").trim());
    }

    /**
     * area: {x, z, radius, dimension} (a circle) or {from: {x, z}, to: {x, z}, dimension} (a box), or null; either may
     * have shown_at: {x, z}, where maps show its middle.
     */
    static Area area(Object value, String where) {
        if (value == null) return null;
        Map<String, Object> fields = DefinitionFolder.map(value, where + " area");
        double shownX = Double.NaN, shownZ = Double.NaN;
        if (fields.get("shown_at") != null) {
            Map<String, Object> shown = DefinitionFolder.map(fields.get("shown_at"), where + " area shown_at");
            if (!(shown.get("x") instanceof Number) || !(shown.get("z") instanceof Number))
                throw new IllegalArgumentException(where + ": area shown_at needs numbers x and z");
            shownX = num(shown, "x");
            shownZ = num(shown, "z");
        }
        Area plain = plainArea(fields, where);
        return new Area(plain.dimension(), plain.round(), plain.x(), plain.z(), plain.sizeX(), plain.sizeZ(), shownX, shownZ);
    }

    private static Area plainArea(Map<String, Object> fields, String where) {
        String dimension = DefinitionFolder.string(fields, "dimension", "minecraft:overworld").trim();
        if (!dimension.contains(":")) dimension = "minecraft:" + dimension;
        if (fields.containsKey("from") || fields.containsKey("to")) {
            Map<String, Object> from = DefinitionFolder.map(fields.get("from"), where + " area from");
            Map<String, Object> to = DefinitionFolder.map(fields.get("to"), where + " area to");
            for (Map<String, Object> corner : List.of(from, to))
                for (String axis : List.of("x", "z"))
                    if (!(corner.get(axis) instanceof Number)) throw new IllegalArgumentException(where + ": area needs from and to with x and z");
            double minX = Math.min(num(from, "x"), num(to, "x")), maxX = Math.max(num(from, "x"), num(to, "x"));
            double minZ = Math.min(num(from, "z"), num(to, "z")), maxZ = Math.max(num(from, "z"), num(to, "z"));
            return new Area(dimension, false, minX, minZ, maxX - minX + 1, maxZ - minZ + 1);
        }
        for (String axis : List.of("x", "z"))
            if (!(fields.get(axis) instanceof Number)) throw new IllegalArgumentException(where + ": area needs numbers x and z and a radius");
        double radius = DefinitionFolder.decimal(fields, "radius", 0);
        if (radius <= 0) throw new IllegalArgumentException(where + ": area radius must be above 0");
        return new Area(dimension, true, num(fields, "x"), num(fields, "z"), radius, radius);
    }

    /** location: {x, y, z, dimension (default the overworld), radius (default 5)}, or null; y may be left out (any height). */
    static Location location(Object value, String where) {
        if (value == null) return null;
        Map<String, Object> fields = DefinitionFolder.map(value, where + " location");
        for (String axis : List.of("x", "z"))
            if (!(fields.get(axis) instanceof Number)) throw new IllegalArgumentException(where + ": location needs numbers x and z (and y)");
        if (fields.containsKey("y") && !(fields.get("y") instanceof Number))
            throw new IllegalArgumentException(where + ": location y must be a number");
        String dimension = DefinitionFolder.string(fields, "dimension", "minecraft:overworld").trim();
        if (!dimension.contains(":")) dimension = "minecraft:" + dimension;
        double radius = DefinitionFolder.decimal(fields, "radius", Location.DEFAULT_RADIUS);
        if (radius <= 0) throw new IllegalArgumentException(where + ": location radius must be above 0");
        return new Location(dimension, ((Number) fields.get("x")).doubleValue(),
                fields.get("y") instanceof Number y ? y.doubleValue() : Double.NaN,
                ((Number) fields.get("z")).doubleValue(), radius);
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
            if (kind.equals("clan_xp")) {
                int amount = DefinitionFolder.integer(fields, "clan_xp", 0);
                if (amount < 1) throw new IllegalArgumentException(where + ": clan_xp must be 1 or more");
                rewards.add(new Reward(kind, "", amount));
                continue;
            }
            String id = DefinitionFolder.string(fields, kind, "").trim();
            if (id.isEmpty()) throw new IllegalArgumentException(where + ": " + kind + " needs an id");
            long amount = DefinitionFolder.integer(fields, kind.equals("item") ? "count" : kind.startsWith("loot") ? "rolls" : "amount",
                    DefinitionFolder.integer(fields, "amount", DefinitionFolder.integer(fields, "count", 1)));
            if (kind.equals("reputation") ? amount == 0 : amount < 1)
                throw new IllegalArgumentException(where + ": " + kind + (kind.equals("reputation") ? " amount must not be 0" : " amount must be 1 or more"));
            rewards.add(new Reward(kind, kind.equals("reputation") ? id.toLowerCase(Locale.ROOT) : id, amount));
        }
        return rewards;
    }
}
