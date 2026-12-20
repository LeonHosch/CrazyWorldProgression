package ekuzo.crazyworldprogression.client;

import com.google.gson.Gson;
import com.google.gson.JsonParser;
import ekuzo.crazyworldprogression.quest.QuestFiles;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

/**
 * The visual quest editor inside the admin panel's Graph tab: a blueprint-like canvas where the quest's start, every
 * step and every ending is a node. A wire from a node's right pin to another node sets what comes next (a step's
 * {@code next}, or its ending and outcome); a dashed red line shows {@code reset_to}. Clicking a node opens its fields
 * on the right. Quests this one needs stand left of Start, quests that follow it right of the endings; clicking one
 * opens that quest's graph. Every change writes the quest's fields as JSON into the page's graph field, so the panel's
 * Save, Discard and unsaved-changes checks work as for any other field. Node positions are kept under {@code editor}.
 * All coordinates are the panel's design units, so the graph does not depend on Minecraft's GUI scale.
 */
final class QuestGraphEditor {
    /** What the panel does for the graph. */
    interface Host {
        <T extends AbstractWidget> T add(T widget);

        /** Rebuilds the panel's widgets (the side panel shows the selected node). */
        void rebuild();

        /** The graph changed: its new JSON for the page's graph field. */
        void changed(String json);

        /** Opens another quest's graph (asks about unsaved changes first). */
        void openQuest(String questId);

        boolean typing();

        void unfocus();

        Font font();
    }

    /** A quest linked to this one: needed before it (before) or following it (after). */
    record Link(String questId, String title, String why) { }

    private static final Gson GSON = new Gson();
    private static final List<String> TYPES = List.of("talk", "kill", "reach", "deliver", "harvest", "defend", "escort",
            "dungeon_phase", "script");
    private static final List<String> QUALITIES = List.of("", "miserable", "normal", "fine", "superior", "perfect");
    private static final List<String> START_KINDS = List.of("none", "npc", "location", "dungeon");
    private static final String START_KEY = "@start", END_KEY = "@end", OUTCOME_PREFIX = "@end:";
    private static final int TOOL_BAR = 22, STATUS_BAR = 13, SIDE_WIDTH = 210;
    private static final int NODE_WIDTH = 176, HEADER = 16, LINE = 10, PIN = 5;
    private static final int GRID = 32;
    private static final double MIN_ZOOM = 0.3, MAX_ZOOM = 2.0;
    private static final int COLUMN_GAP = 240, ROW_GAP = 130;
    private static final int LINK_COLOR = 0xFFB79CFF;

    private enum Kind { START, STEP, END, BEFORE, AFTER }

    /** One node: the start, a step (its YAML map), an ending (plain or an outcome) or a linked quest. */
    private static final class Node {
        final Kind kind;
        final Map<String, Object> data;
        String outcome;
        Link link;
        double x, y;
        Node target;
        /** Made in this editor and not saved yet: its ID still follows its text (after saving, the ID never changes). */
        boolean fresh;

        Node(Kind kind, Map<String, Object> data) {
            this.kind = kind;
            this.data = data;
        }

        boolean plainEnd() { return kind == Kind.END && outcome == null; }

        boolean linked() { return kind == Kind.BEFORE || kind == Kind.AFTER; }

        boolean hasOutput() { return kind == Kind.START || kind == Kind.STEP; }

        boolean hasInput() { return kind == Kind.STEP || kind == Kind.END; }

        String id() { return kind == Kind.STEP ? text(data, "id") : ""; }

        String type() {
            String type = text(data, "type").toLowerCase(Locale.ROOT);
            return type.isEmpty() ? "script" : type;
        }

        String key() {
            return switch (kind) {
                case START -> START_KEY;
                case END -> outcome == null ? END_KEY : OUTCOME_PREFIX + outcome;
                case STEP -> id();
                default -> "";
            };
        }
    }

    private record MenuItem(String label, Runnable action) { }

    private final Host host;
    private final String questId;
    private final Map<String, List<String>> lists;
    private final List<Link> before, after;
    private Map<String, Object> quest;
    private final List<Node> nodes = new ArrayList<>();
    /** The JSON last loaded or written; the panel's field holding anything else means it was reset or reloaded. */
    private String json;
    private Node selected;
    private double camX = -40, camY = -60, zoom = 1.0;
    private boolean framed;
    private String status = "";
    private boolean statusError;
    private long statusAt;
    private int left, top, width, height;

    // Mouse gestures.
    private Node dragging, wireFrom;
    private boolean panning;
    private double wireX, wireY;
    private List<MenuItem> menu = List.of();
    private int menuX, menuY;

    // Side panel inputs and their suggestion lists.
    private final Map<EditBox, List<String>> suggestions = new LinkedHashMap<>();
    private final List<Label> labels = new ArrayList<>();
    private String rewardProblem;
    private int sideTextY;

    QuestGraphEditor(Host host, String questId, String json, Map<String, List<String>> lists, List<Link> before,
                     List<Link> after) {
        this.host = host;
        this.questId = questId;
        this.lists = lists;
        this.before = List.copyOf(before);
        this.after = List.copyOf(after);
        load(json);
    }

    String questId() { return questId; }

    String json() { return json; }

    /** Loads the quest again from JSON (after a save, Discard, or a reload); the camera stays where it is. */
    void load(String json) {
        this.json = json;
        Object parsed;
        try {
            parsed = QuestFiles.fromJson(JsonParser.parseString(json == null || json.isBlank() ? "{}" : json));
        } catch (RuntimeException exception) {
            parsed = null;
        }
        quest = parsed instanceof Map<?, ?> ? map(parsed) : new LinkedHashMap<>();
        nodes.clear();
        selected = null;
        dragging = null;
        wireFrom = null;
        menu = List.of();
        buildNodes();
    }

    // ---- model: YAML fields <-> nodes ----

    private void buildNodes() {
        Map<String, Object> layout = map(map(quest.get(QuestFiles.EDITOR_KEY)).get("nodes"));
        Node start = new Node(Kind.START, null);
        nodes.add(start);
        Node end = new Node(Kind.END, null);
        nodes.add(end);
        Map<String, Node> outcomes = new LinkedHashMap<>();
        map(quest.get("outcomes")).forEach((name, value) -> {
            Node node = new Node(Kind.END, map(value));
            node.outcome = name;
            nodes.add(node);
            outcomes.put(name, node);
        });
        List<Node> steps = new ArrayList<>();
        for (Object raw : list(quest.get("steps"))) {
            Node node = new Node(Kind.STEP, map(raw));
            nodes.add(node);
            steps.add(node);
        }
        start.target = steps.isEmpty() ? null : steps.getFirst();
        for (int i = 0; i < steps.size(); i++) {
            Node step = steps.get(i);
            String next = text(step.data, "next").toLowerCase(Locale.ROOT);
            if (next.isEmpty()) step.target = i + 1 < steps.size() ? steps.get(i + 1) : end;
            else if (next.equals("end")) {
                String outcome = text(step.data, "outcome").toLowerCase(Locale.ROOT);
                step.target = outcome.isEmpty() ? end : outcomes.getOrDefault(outcome, end);
            } else step.target = steps.stream().filter(other -> other.id().equals(next)).findFirst().orElse(null);
            step.data.remove("next");
            step.data.remove("outcome");
        }
        boolean placed = true;
        for (Node node : nodes) {
            List<Object> position = list(layout.get(node.key()));
            if (position.size() >= 2 && position.get(0) instanceof Number x && position.get(1) instanceof Number y) {
                node.x = x.doubleValue();
                node.y = y.doubleValue();
            } else placed = false;
        }
        if (!placed) autoLayout();
        for (Link link : before) {
            Node node = new Node(Kind.BEFORE, null);
            node.link = link;
            nodes.add(node);
        }
        for (Link link : after) {
            Node node = new Node(Kind.AFTER, null);
            node.link = link;
            nodes.add(node);
        }
        placeLinks();
    }

    /** Needed quests in a column left of Start, following quests in a column right of the rightmost ending. */
    private void placeLinks() {
        Node start = start();
        double right = -Double.MAX_VALUE, endTop = Double.MAX_VALUE;
        for (Node node : nodes) {
            if (node.kind == Kind.END) endTop = Math.min(endTop, node.y);
            if (!node.linked()) right = Math.max(right, node.x);
        }
        int beforeRow = 0, afterRow = 0;
        for (Node node : nodes) {
            if (node.kind == Kind.BEFORE) {
                node.x = start.x - COLUMN_GAP;
                node.y = start.y + beforeRow++ * (ROW_GAP / 1.6);
            } else if (node.kind == Kind.AFTER) {
                node.x = right + COLUMN_GAP;
                node.y = (endTop == Double.MAX_VALUE ? 0 : endTop) + afterRow++ * (ROW_GAP / 1.6);
            }
        }
    }

    /** Columns by distance from the start along the wires; unreached steps go in a row below. */
    private void autoLayout() {
        Map<Node, Integer> column = new LinkedHashMap<>();
        Node start = start();
        column.put(start, 0);
        Node walk = start.target;
        int depth = 1;
        while (walk != null && !column.containsKey(walk)) {
            column.put(walk, depth++);
            walk = walk.target;
        }
        int maxDepth = depth;
        List<Node> rest = new ArrayList<>();
        for (Node node : nodes) if (node.kind == Kind.STEP && !column.containsKey(node)) rest.add(node);
        for (Map.Entry<Node, Integer> entry : column.entrySet()) {
            if (entry.getKey().kind == Kind.END) continue;
            entry.getKey().x = entry.getValue() * COLUMN_GAP;
            entry.getKey().y = 0;
        }
        int restColumn = 1;
        for (Node node : rest) {
            node.x = restColumn++ * COLUMN_GAP;
            node.y = ROW_GAP * 2;
        }
        int endRow = 0;
        for (Node node : nodes) {
            if (node.kind != Kind.END) continue;
            node.x = Math.max(maxDepth, restColumn) * COLUMN_GAP;
            node.y = endRow++ * (ROW_GAP / 1.5);
        }
    }

    /** The quest's fields with the graph put back: steps in wire order with next and outcome, outcomes, positions. */
    private Map<String, Object> fields() {
        Map<String, Object> fields = new LinkedHashMap<>(quest);
        List<Node> order = new ArrayList<>();
        Set<Node> seen = new HashSet<>();
        Node walk = start().target;
        while (walk != null && walk.kind == Kind.STEP && seen.add(walk)) {
            order.add(walk);
            walk = walk.target;
        }
        for (Node node : nodes) {
            if (node.kind != Kind.STEP || seen.contains(node)) continue;
            Node chain = node;
            while (chain != null && chain.kind == Kind.STEP && seen.add(chain)) {
                order.add(chain);
                chain = chain.target;
            }
        }
        List<Object> steps = new ArrayList<>();
        for (int i = 0; i < order.size(); i++) {
            Node step = order.get(i);
            Map<String, Object> data = new LinkedHashMap<>(step.data);
            data.remove("next");
            data.remove("outcome");
            boolean last = i == order.size() - 1;
            Node target = step.target;
            if (target == null) {
                if (!last) data.put("next", "end");
            } else if (target.kind == Kind.STEP) {
                if (last || order.get(i + 1) != target) data.put("next", target.id());
            } else if (target.kind == Kind.END) {
                if (target.outcome != null) {
                    data.put("next", "end");
                    data.put("outcome", target.outcome);
                } else if (!last) data.put("next", "end");
            }
            steps.add(data);
        }
        fields.put("steps", steps);
        Map<String, Object> outcomes = new LinkedHashMap<>();
        for (Node node : nodes) if (node.kind == Kind.END && node.outcome != null) outcomes.put(node.outcome, node.data);
        if (outcomes.isEmpty()) fields.remove("outcomes");
        else fields.put("outcomes", outcomes);
        Map<String, Object> positions = new LinkedHashMap<>();
        for (Node node : nodes) {
            if (node.key().isEmpty()) continue;
            positions.put(node.key(), List.of((int) Math.round(node.x), (int) Math.round(node.y)));
        }
        Map<String, Object> editor = new LinkedHashMap<>();
        editor.put("nodes", positions);
        fields.remove(QuestFiles.EDITOR_KEY);
        fields.put(QuestFiles.EDITOR_KEY, editor);
        return fields;
    }

    private Node start() {
        for (Node node : nodes) if (node.kind == Kind.START) return node;
        throw new IllegalStateException("no start node");
    }

    private Node plainEnd() {
        for (Node node : nodes) if (node.plainEnd()) return node;
        throw new IllegalStateException("no end node");
    }

    /** What is wrong with a node as the server would see it, or null. */
    private String problem(Node node) {
        if (node.kind == Kind.END && node.outcome != null) {
            if (!node.outcome.matches("[a-z0-9_\\-.]+")) return "Outcome names use a-z, 0-9 and _";
            return null;
        }
        if (node.kind != Kind.STEP) return null;
        String id = node.id();
        if (id.isEmpty()) return "The step needs an id";
        if (!id.matches("[a-z0-9_.\\-/]{1,64}") || id.equals("end")) return "Invalid id (a-z, 0-9, _; not end)";
        for (Node other : nodes) if (other != node && other.kind == Kind.STEP && other.id().equals(id)) return "Id used twice";
        String type = node.type();
        if (!TYPES.contains(type)) return "Unknown type " + type;
        if (List.of("talk", "defend", "escort", "deliver").contains(type) && text(node.data, "npc").isEmpty())
            return "A " + type + " step needs an NPC";
        if (type.equals("kill") && text(node.data, targetKey(node)).isEmpty()) return "A kill step needs an entity";
        if (type.equals("deliver") && text(node.data, "item").isEmpty()) return "A deliver step needs an item";
        if (type.equals("harvest") && text(node.data, "crop").isEmpty()) return "A harvest step needs a crop";
        if (type.equals("reach") && map(node.data.get("location")).isEmpty()) return "A reach step needs a location";
        if (type.equals("dungeon_phase") && text(node.data, "dungeon").isEmpty() && text(node.data, "pocket").isEmpty())
            return "A dungeon phase step needs a dungeon";
        String reset = text(node.data, "reset_to");
        if (!reset.isEmpty() && stepById(reset) == null) return "reset_to " + reset + " is not a step";
        return null;
    }

    /** The first problem that would stop the quest from saving (the node gets selected), or null. */
    String problemBeforeSave() {
        for (Node node : nodes) {
            String problem = problem(node);
            if (problem != null) {
                select(node);
                setStatus(nodeTitle(node) + ": " + problem, true);
                return nodeTitle(node) + ": " + problem;
            }
        }
        if (nodes.stream().noneMatch(node -> node.kind == Kind.STEP)) {
            setStatus("A quest needs at least one step", true);
            return "A quest needs at least one step";
        }
        return null;
    }

    private Node stepById(String id) {
        for (Node node : nodes) if (node.kind == Kind.STEP && node.id().equals(id)) return node;
        return null;
    }

    /** The key a kill step keeps its target under (entity, or template / mob when the file used those). */
    private static String targetKey(Node node) {
        for (String key : List.of("entity", "template", "mob")) if (node.data.containsKey(key)) return key;
        return "entity";
    }

    private void changed() {
        json = GSON.toJson(QuestFiles.toJson(fields()));
        host.changed(json);
    }

    // ---- layout and widgets ----

    /** Places the graph in the tab's area and adds the toolbar and side panel widgets. */
    void init(int left, int top, int width, int height) {
        this.left = left;
        this.top = top;
        this.width = width;
        this.height = height;
        suggestions.clear();
        labels.clear();
        dropBox = null;
        dropMatches = List.of();
        if (!framed) {
            framed = true;
            frameAll();
        }
        int x = left + 6;
        x += toolButton("+ Step", x, () -> {
            double cx = camX + (canvasRight() - canvasLeft()) / 2.0 / zoom, cy = camY + (canvasBottom() - canvasTop()) / 2.0 / zoom;
            openAddMenu(x0Menu(), canvasTop() + 2, cx, cy);
        });
        x += toolButton("Auto layout", x, () -> {
            autoLayout();
            placeLinks();
            changed();
        });
        toolButton("Fit (F)", x, this::frameAll);
        if (selected != null) buildSidePanel();
    }

    private int x0Menu() { return left + 6; }

    private int toolButton(String label, int x, Runnable action) {
        int w = host.font().width(label) + 14;
        host.add(AdminStyle.button(label, AdminStyle.Kind.SECONDARY, ignored -> action.run(), x, top + 3, w, 16));
        return w + 4;
    }

    private int canvasLeft() { return left; }

    private int canvasTop() { return top + TOOL_BAR; }

    private int canvasRight() { return selected == null ? left + width : left + width - SIDE_WIDTH; }

    private int canvasBottom() { return top + height - STATUS_BAR; }

    boolean inCanvas(double x, double y) {
        return x >= canvasLeft() && x < canvasRight() && y >= canvasTop() && y < canvasBottom();
    }

    boolean inArea(double x, double y) {
        return x >= left && x < left + width && y >= top && y < top + height;
    }

    private double worldX(double screenX) { return camX + (screenX - canvasLeft()) / zoom; }

    private double worldY(double screenY) { return camY + (screenY - canvasTop()) / zoom; }

    private void select(Node node) {
        if (selected == node) return;
        selected = node != null && node.linked() ? null : node;
        rewardProblem = null;
        host.rebuild();
    }

    // ---- side panel ----

    private void buildSidePanel() {
        int x = left + width - SIDE_WIDTH + 8, w = SIDE_WIDTH - 16;
        int y = canvasTop() + 18;
        Node node = selected;
        switch (node.kind) {
            case START -> y = buildStartPanel(x, y, w);
            case END -> y = buildEndPanel(node, x, y, w);
            case STEP -> y = buildStepPanel(node, x, y, w);
            default -> { }
        }
        sideTextY = y;
    }

    private int buildStepPanel(Node node, int x, int y, int w) {
        // The ID is made from the step's text while the step is new, then never changes (saved progress uses it).
        labels.add(new Label("ID " + node.id() + (node.fresh ? "  (follows the text until saved)" : "  (never changes)"), x, y));
        y += 12;
        y = textField(x, y, w, "Text (journal)", text(node.data, "text"), 300, List.of(), value -> {
            set(node.data, "text", value);
            if (node.fresh && !value.isBlank()) renameStep(node, ekuzo.crazyworldprogression.config.Ids.unique(
                    value.length() > 32 ? value.substring(0, 32) : value,
                    id -> !id.equals(node.id()) && stepById(id) != null));
        });
        String type = node.type();
        host.add(AdminStyle.button("Type: " + type + "  ▸", AdminStyle.Kind.SELECT, ignored -> {
            String next = TYPES.get((TYPES.indexOf(node.type()) + 1) % TYPES.size());
            changeType(node, next);
        }, x, y + 10, w, 16));
        y += 30;
        switch (type) {
            case "talk" -> {
                y = textField(x, y, w, "NPC", text(node.data, "npc"), 64, lists.getOrDefault("npcs", List.of()),
                        value -> set(node.data, "npc", value));
                boolean action = text(node.data, "complete").equals("action");
                host.add(AdminStyle.button(action ? "Completes: by a dialog action" : "Completes: when the dialog opens",
                        AdminStyle.Kind.SELECT, ignored -> {
                            if (action) node.data.remove("complete");
                            else node.data.put("complete", "action");
                            changed();
                            host.rebuild();
                        }, x, y + 10, w, 16));
                y += 30;
            }
            case "kill" -> {
                String key = targetKey(node);
                List<String> mobs = new ArrayList<>(lists.getOrDefault("templates", List.of()));
                BuiltInRegistries.ENTITY_TYPE.keySet().forEach(id -> mobs.add(id.toString()));
                y = textField(x, y, w, "Entity / template", text(node.data, key), 120, mobs, value -> set(node.data, key, value));
                y = countField(node, x, y, w);
            }
            case "deliver" -> {
                y = textField(x, y, w, "NPC", text(node.data, "npc"), 64, lists.getOrDefault("npcs", List.of()),
                        value -> set(node.data, "npc", value));
                y = textField(x, y, w, "Item (or #tag)", text(node.data, "item"), 120, items(), value -> set(node.data, "item", value));
                y = countField(node, x, y, w);
                String quality = text(node.data, "min_quality");
                host.add(AdminStyle.button("Min quality: " + (quality.isEmpty() ? "any" : quality) + "  ▸",
                        AdminStyle.Kind.SELECT, ignored -> {
                            String next = QUALITIES.get((Math.max(0, QUALITIES.indexOf(text(node.data, "min_quality"))) + 1) % QUALITIES.size());
                            set(node.data, "min_quality", next);
                            host.rebuild();
                        }, x, y + 10, w, 16));
                y += 30;
            }
            case "harvest" -> {
                y = textField(x, y, w, "Crop", text(node.data, "crop"), 120, items(), value -> set(node.data, "crop", value));
                y = countField(node, x, y, w);
            }
            case "defend" -> {
                y = textField(x, y, w, "NPC", text(node.data, "npc"), 64, lists.getOrDefault("npcs", List.of()),
                        value -> set(node.data, "npc", value));
                List<String> steps = new ArrayList<>();
                for (Node other : nodes) if (other.kind == Kind.STEP && other != node) steps.add(other.id());
                y = textField(x, y, w, "Reset to step (when the NPC dies)", text(node.data, "reset_to"), 64, steps,
                        value -> set(node.data, "reset_to", value.toLowerCase(Locale.ROOT)));
            }
            case "escort" -> y = textField(x, y, w, "NPC", text(node.data, "npc"), 64, lists.getOrDefault("npcs", List.of()),
                    value -> set(node.data, "npc", value));
            case "dungeon_phase" -> {
                String key = node.data.containsKey("pocket") ? "pocket" : "dungeon";
                y = textField(x, y, w, "Dungeon (portal or pocket)", text(node.data, key), 120,
                        lists.getOrDefault("dungeons", List.of()), value -> set(node.data, key, value));
                y = textField(x, y, w, "Encounter", text(node.data, "encounter"), 4, List.of(), value -> setNumber(node.data, "encounter", value));
            }
            default -> { }
        }
        y = locationField(node.data, x, y, w);
        y = rewardsField(node.data, "rewards", "Step rewards", x, y, w);
        host.add(AdminStyle.button("Delete step", AdminStyle.Kind.DANGER, ignored -> delete(node), x, y + 6, w, 16));
        return y + 28;
    }

    private int buildStartPanel(int x, int y, int w) {
        Map<String, Object> start = map(quest.get("start"));
        String kind = start.containsKey("npc") ? "npc" : start.containsKey("location") ? "location"
                : start.containsKey("dungeon") || start.containsKey("pocket") ? "dungeon" : "none";
        y = textField(x, y, w, "Quest title", text(quest, "title"), 120, List.of(), value -> set(quest, "title", value));
        host.add(AdminStyle.button("Starts by: " + kind + "  ▸", AdminStyle.Kind.SELECT, ignored -> {
            String next = START_KINDS.get((START_KINDS.indexOf(kind) + 1) % START_KINDS.size());
            Map<String, Object> fresh = new LinkedHashMap<>();
            switch (next) {
                case "npc" -> fresh.put("npc", "");
                case "location" -> fresh.put("location", playerLocation());
                case "dungeon" -> fresh.put("dungeon", "");
                default -> { }
            }
            if (fresh.isEmpty()) quest.remove("start");
            else quest.put("start", fresh);
            changed();
            host.rebuild();
        }, x, y + 10, w, 16));
        y += 30;
        switch (kind) {
            case "npc" -> {
                y = textField(x, y, w, "NPC", text(start, "npc"), 64, lists.getOrDefault("npcs", List.of()), value -> {
                    start.put("npc", value.trim());
                    quest.put("start", start);
                    changed();
                });
                boolean byDialog = Boolean.TRUE.equals(start.get("by_dialog"));
                host.add(AdminStyle.button(byDialog ? "Its dialog starts the quest itself" : "Its dialog offers the quest",
                        AdminStyle.Kind.SELECT, ignored -> {
                            if (byDialog) start.remove("by_dialog");
                            else start.put("by_dialog", true);
                            quest.put("start", start);
                            changed();
                            host.rebuild();
                        }, x, y + 10, w, 16));
                y += 30;
            }
            case "location" -> {
                Map<String, Object> location = map(start.get("location"));
                y = textField(x, y, w, "Location (x y z radius)", locationText(location), 80, List.of(), value -> {
                    Map<String, Object> parsed = parseLocation(value, location);
                    if (parsed != null) {
                        start.put("location", parsed);
                        quest.put("start", start);
                        changed();
                    }
                });
                host.add(AdminStyle.button("Use my position", AdminStyle.Kind.SECONDARY, ignored -> {
                    start.put("location", playerLocation());
                    quest.put("start", start);
                    changed();
                    host.rebuild();
                }, x, y + 2, w, 16));
                y += 22;
            }
            case "dungeon" -> y = textField(x, y, w, "Dungeon (portal or pocket)", text(start, "dungeon"), 120,
                    lists.getOrDefault("dungeons", List.of()), value -> {
                        start.remove("pocket");
                        start.put("dungeon", value.trim());
                        quest.put("start", start);
                        changed();
                    });
            default -> { }
        }
        return y;
    }

    private int buildEndPanel(Node node, int x, int y, int w) {
        if (node.outcome == null) return rewardsField(quest, "rewards", "Quest rewards (normal ending)", x, y, w);
        y = textField(x, y, w, "Outcome name", node.outcome, 64, List.of(), value -> {
            node.outcome = value.trim().toLowerCase(Locale.ROOT);
            changed();
        });
        y = textField(x, y, w, "Ending text", text(node.data, "text"), 300, List.of(), value -> set(node.data, "text", value));
        y = rewardsField(node.data, "rewards", "Rewards of this ending", x, y, w);
        host.add(AdminStyle.button("Delete ending", AdminStyle.Kind.DANGER, ignored -> delete(node), x, y + 6, w, 16));
        return y + 28;
    }

    /** A labelled text field (label drawn in renderOverlay); returns the y below it. */
    private int textField(int x, int y, int w, String label, String value, int max, List<String> values, Consumer<String> onChange) {
        AdminStyle.FlatEditBox box = new AdminStyle.FlatEditBox(host.font(), x, y + 10, w, 16, Component.literal(label));
        box.setMaxLength(max);
        // Names instead of IDs: the box shows a suggestion's name, the quest keeps its ID.
        String name = ekuzo.crazyworldprogression.config.Named.nameOf(values, value);
        box.setValue(name.length() <= max ? name : value);
        box.moveCursorToStart(false);
        box.setResponder(text -> {
            onChange.accept(ekuzo.crazyworldprogression.config.Named.idOf(values, text));
            updateSuggestion(box);
        });
        host.add(box);
        if (!values.isEmpty()) suggestions.put(box, values);
        labels.add(new Label(label, x, y));
        return y + 30;
    }

    private record Label(String text, int x, int y) { }

    private int countField(Node node, int x, int y, int w) {
        return textField(x, y, w, "Count", text(node.data, "count"), 6, List.of(), value -> setNumber(node.data, "count", value));
    }

    private int locationField(Map<String, Object> data, int x, int y, int w) {
        Map<String, Object> location = map(data.get("location"));
        y = textField(x, y, w, "Location (x y z radius), empty for none", locationText(location), 80, List.of(), value -> {
            if (value.isBlank()) {
                data.remove("location");
                changed();
                return;
            }
            Map<String, Object> parsed = parseLocation(value, location);
            if (parsed != null) {
                data.put("location", parsed);
                changed();
            }
        });
        host.add(AdminStyle.button("Use my position", AdminStyle.Kind.SECONDARY, ignored -> {
            data.put("location", playerLocation());
            changed();
            host.rebuild();
        }, x, y + 2, w, 16));
        return y + 22;
    }

    /** Rewards as one line: "item minecraft:bread 3; currency some:coin 25; clan_xp 100". */
    private int rewardsField(Map<String, Object> data, String key, String label, int x, int y, int w) {
        return textField(x, y, w, label, rewardsText(list(data.get(key))), 1000, List.of(), value -> {
            try {
                List<Object> rewards = parseRewards(value);
                if (rewards.isEmpty()) data.remove(key);
                else data.put(key, rewards);
                rewardProblem = null;
                changed();
            } catch (IllegalArgumentException exception) {
                rewardProblem = exception.getMessage();
            }
        });
    }

    private void changeType(Node node, String type) {
        node.data.put("type", type);
        if (type.equals("talk") || type.equals("defend") || type.equals("escort") || type.equals("deliver"))
            node.data.putIfAbsent("npc", "");
        changed();
        host.rebuild();
    }

    private void delete(Node node) {
        if (node.kind == Kind.START || node.plainEnd() || node.linked()) return;
        for (Node other : nodes) if (other.target == node) other.target = node.kind == Kind.STEP ? node.target : plainEnd();
        if (node.kind == Kind.STEP)
            for (Node other : nodes) if (other.kind == Kind.STEP && node.id().equals(text(other.data, "reset_to"))) other.data.remove("reset_to");
        nodes.remove(node);
        if (selected == node) selected = null;
        changed();
        host.rebuild();
    }

    /** Gives a new step another ID and moves every reference to it along. */
    private void renameStep(Node node, String id) {
        String old = node.id();
        if (old.equals(id)) return;
        node.data.put("id", id);
        for (Node other : nodes)
            if (other.kind == Kind.STEP && !old.isEmpty() && old.equals(text(other.data, "reset_to"))) other.data.put("reset_to", id);
        changed();
    }

    private Node addStep(String type, double x, double y) {
        Map<String, Object> data = new LinkedHashMap<>();
        String base = type.equals("dungeon_phase") ? "phase" : type;
        int number = 1;
        while (stepById(base + "_" + number) != null) number++;
        data.put("id", base + "_" + number);
        data.put("text", switch (type) {
            case "talk" -> "Talk to someone";
            case "kill" -> "Defeat the enemy";
            case "reach" -> "Go to the place";
            case "deliver" -> "Bring the items";
            case "harvest" -> "Harvest crops";
            case "defend" -> "Keep them alive";
            case "escort" -> "Bring them safely";
            case "dungeon_phase" -> "Clear the hall";
            default -> "Something happens";
        });
        data.put("type", type);
        switch (type) {
            case "talk", "defend", "escort" -> data.put("npc", "");
            case "kill" -> data.put("entity", "");
            case "deliver" -> {
                data.put("npc", "");
                data.put("item", "");
            }
            case "harvest" -> data.put("crop", "minecraft:wheat");
            case "reach" -> data.put("location", playerLocation());
            case "dungeon_phase" -> {
                data.put("dungeon", "");
                data.put("encounter", 1);
            }
            default -> { }
        }
        Node node = new Node(Kind.STEP, data);
        node.fresh = true;
        node.x = x;
        node.y = y;
        // Wire it in after the selected step, so building in a row stays quick.
        if (selected != null && selected.hasOutput()) {
            node.target = selected.target;
            selected.target = node;
        } else node.target = plainEnd();
        nodes.add(node);
        changed();
        return node;
    }

    private void addOutcome(double x, double y) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("text", "The quest ended differently.");
        Node node = new Node(Kind.END, data);
        int number = 1;
        Set<String> used = new HashSet<>();
        for (Node other : nodes) if (other.outcome != null) used.add(other.outcome);
        while (used.contains("outcome_" + number)) number++;
        node.outcome = "outcome_" + number;
        node.x = x;
        node.y = y;
        nodes.add(node);
        changed();
        select(node);
    }

    private void openAddMenu(int screenX, int screenY, double worldX, double worldY) {
        List<MenuItem> items = new ArrayList<>();
        for (String type : TYPES) items.add(new MenuItem("Add " + type.replace('_', ' ') + " step",
                () -> select(addStep(type, worldX, worldY))));
        items.add(new MenuItem("Add ending (outcome)", () -> addOutcome(worldX, worldY)));
        openMenu(items, screenX, screenY);
    }

    private void openMenu(List<MenuItem> items, int screenX, int screenY) {
        menu = items;
        menuX = Math.min(screenX, left + width - 150);
        // Menus open downward from where they were asked for; only a menu that would leave the graph moves up.
        menuY = Math.min(screenY, top + height - items.size() * 14 - 4);
    }

    private void setStatus(String message, boolean error) {
        status = message;
        statusError = error;
        statusAt = net.minecraft.util.Util.getMillis();
    }

    // ---- input (panel coordinates) ----

    boolean menuOpen() { return !menu.isEmpty(); }

    /** Closes the context menu; true when one was open (Esc). */
    boolean closeMenu() {
        if (menu.isEmpty()) return false;
        menu = List.of();
        return true;
    }

    /** A click while the context menu is open: runs the item under the mouse and closes it. */
    boolean clickMenu(double mx, double my) {
        if (menu.isEmpty()) return false;
        int index = menuIndex(mx, my);
        List<MenuItem> items = menu;
        menu = List.of();
        if (index >= 0) items.get(index).action().run();
        return true;
    }

    boolean keyPressed(int key, boolean typing) {
        if (key == GLFW.GLFW_KEY_ESCAPE && closeMenu()) return true;
        if (typing && dropdownShown()) {
            switch (key) {
                case GLFW.GLFW_KEY_DOWN -> {
                    dropIndex = (dropIndex + 1) % dropMatches.size();
                    return true;
                }
                case GLFW.GLFW_KEY_UP -> {
                    dropIndex = (dropIndex + dropMatches.size() - 1) % dropMatches.size();
                    return true;
                }
                case GLFW.GLFW_KEY_ENTER, GLFW.GLFW_KEY_KP_ENTER, GLFW.GLFW_KEY_TAB -> {
                    acceptDropdown(dropIndex);
                    return true;
                }
                case GLFW.GLFW_KEY_ESCAPE -> {
                    dropMatches = List.of();
                    return true;
                }
                default -> { }
            }
        }
        if (typing) {
            if (key == GLFW.GLFW_KEY_TAB) {
                for (Map.Entry<EditBox, List<String>> entry : suggestions.entrySet()) {
                    EditBox box = entry.getKey();
                    if (!box.isFocused()) continue;
                    String match = match(box);
                    if (match == null) return false;
                    box.setValue(match);
                    box.moveCursorToEnd(false);
                    return true;
                }
            }
            return false;
        }
        if (selected != null && key == GLFW.GLFW_KEY_DELETE) {
            delete(selected);
            return true;
        }
        if (key == GLFW.GLFW_KEY_F) {
            frameAll();
            return true;
        }
        return false;
    }

    /** A click in the canvas (widgets had their turn first). */
    boolean mouseClicked(double mx, double my, int button) {
        if (!inCanvas(mx, my)) return false;
        host.unfocus();
        double wx = worldX(mx), wy = worldY(my);
        Node node = nodeAt(wx, wy);
        if (node != null && node.linked()) {
            if (button == 0) host.openQuest(node.link.questId());
            return true;
        }
        if (button == 1) {
            if (node == null) openAddMenu((int) mx, (int) my, wx, wy);
            else {
                select(node);
                List<MenuItem> items = new ArrayList<>();
                if (node.hasOutput()) items.add(new MenuItem("Disconnect output", () -> {
                    node.target = null;
                    changed();
                }));
                if (node.kind != Kind.START && !node.plainEnd()) items.add(new MenuItem("Delete", () -> delete(node)));
                if (node.kind == Kind.STEP) items.add(new MenuItem("Duplicate", () -> {
                    Node copy = addStep(node.type(), node.x + 30, node.y + 30);
                    String id = text(copy.data, "id");
                    copy.data.clear();
                    copy.data.putAll(deepCopy(node.data));
                    copy.data.put("id", id);
                    changed();
                    select(copy);
                }));
                if (!items.isEmpty()) openMenu(items, (int) mx, (int) my);
            }
            return true;
        }
        if (button == 2) {
            panning = true;
            return true;
        }
        if (button != 0) return false;
        Node pin = outputPinAt(wx, wy);
        if (pin != null) {
            wireFrom = pin;
            wireX = wx;
            wireY = wy;
            return true;
        }
        if (node != null) {
            select(node);
            dragging = node;
            return true;
        }
        select(null);
        panning = true;
        return true;
    }

    boolean dragging() { return wireFrom != null || dragging != null || panning; }

    boolean mouseDragged(double mx, double my, double dragX, double dragY) {
        if (wireFrom != null) {
            wireX = worldX(mx);
            wireY = worldY(my);
            return true;
        }
        if (dragging != null) {
            dragging.x += dragX / zoom;
            dragging.y += dragY / zoom;
            if (dragging.kind == Kind.START || dragging.kind == Kind.END) placeLinks();
            return true;
        }
        if (panning) {
            camX -= dragX / zoom;
            camY -= dragY / zoom;
            return true;
        }
        return false;
    }

    boolean mouseReleased(double mx, double my) {
        if (wireFrom != null) {
            Node target = nodeAt(worldX(mx), worldY(my));
            if (target == null || target.hasInput() && target != wireFrom) {
                wireFrom.target = target;
                changed();
            }
            wireFrom = null;
            return true;
        }
        if (dragging != null) {
            dragging.x = Math.round(dragging.x / 8.0) * 8.0;
            dragging.y = Math.round(dragging.y / 8.0) * 8.0;
            dragging = null;
            placeLinks();
            changed();
            return true;
        }
        if (panning) {
            panning = false;
            return true;
        }
        return false;
    }

    boolean mouseScrolled(double mouseX, double mouseY, double amount) {
        if (!inCanvas(mouseX, mouseY) || amount == 0) return false;
        double beforeX = worldX(mouseX), beforeY = worldY(mouseY);
        zoom = Math.max(MIN_ZOOM, Math.min(MAX_ZOOM, zoom * (amount > 0 ? 1.1 : 1 / 1.1)));
        camX = beforeX - (mouseX - canvasLeft()) / zoom;
        camY = beforeY - (mouseY - canvasTop()) / zoom;
        return true;
    }

    /** Fits every node into the canvas (F). */
    private void frameAll() {
        double minX = Double.MAX_VALUE, minY = Double.MAX_VALUE, maxX = -Double.MAX_VALUE, maxY = -Double.MAX_VALUE;
        for (Node node : nodes) {
            minX = Math.min(minX, node.x);
            minY = Math.min(minY, node.y);
            maxX = Math.max(maxX, node.x + NODE_WIDTH);
            maxY = Math.max(maxY, node.y + height(node));
        }
        double w = canvasRight() - canvasLeft() - 40, h = canvasBottom() - canvasTop() - 40;
        if (w <= 0 || h <= 0) return;
        zoom = Math.max(MIN_ZOOM, Math.min(1.0, Math.min(w / Math.max(1, maxX - minX), h / Math.max(1, maxY - minY))));
        camX = minX - 20 / zoom;
        camY = minY - 20 / zoom;
    }

    private int menuIndex(double mx, double my) {
        if (mx < menuX || mx >= menuX + 150 || my < menuY) return -1;
        int index = (int) ((my - menuY - 2) / 14);
        return index >= 0 && index < menu.size() ? index : -1;
    }

    private Node nodeAt(double wx, double wy) {
        for (int i = nodes.size() - 1; i >= 0; i--) {
            Node node = nodes.get(i);
            if (wx >= node.x && wx < node.x + NODE_WIDTH && wy >= node.y && wy < node.y + height(node)) return node;
        }
        return null;
    }

    private Node outputPinAt(double wx, double wy) {
        double reach = Math.max(PIN + 3, 8 / zoom);
        for (Node node : nodes) {
            if (!node.hasOutput()) continue;
            double px = node.x + NODE_WIDTH, py = node.y + HEADER / 2.0;
            if (Math.abs(wx - px) <= reach && Math.abs(wy - py) <= reach) return node;
        }
        return null;
    }

    // ---- suggestions in side panel fields ----

    private String match(EditBox box) {
        String value = box.getValue().trim().toLowerCase(Locale.ROOT);
        if (value.isEmpty()) return null;
        for (String entry : suggestions.getOrDefault(box, List.of())) {
            String candidate = ekuzo.crazyworldprogression.config.Named.name(entry);
            if (candidate.toLowerCase(Locale.ROOT).startsWith(value) && !candidate.equalsIgnoreCase(value)) return candidate;
        }
        for (String entry : suggestions.getOrDefault(box, List.of())) {
            String candidate = ekuzo.crazyworldprogression.config.Named.id(entry);
            if (!ekuzo.crazyworldprogression.config.Named.named(entry) && candidate.contains(":") && candidate.substring(candidate.indexOf(':') + 1).startsWith(value))
                return candidate;
        }
        return null;
    }

    private void updateSuggestion(EditBox box) {
        if (!suggestions.containsKey(box)) return;
        String match = match(box);
        String value = box.getValue();
        box.setSuggestion(match == null || !match.startsWith(value) ? null : match.substring(value.length()));
        updateDropdown(box);
    }

    // ---- searchable suggestion list under a side panel field (opens downward, like the panel's) ----

    private static final int DROP_ROWS = 8, DROP_ROW = 14;
    private EditBox dropBox;
    private List<String> dropMatches = List.of();
    private int dropIndex;

    /** Matches of what is typed: names starting with it first (with or without the mod: part), then containing it. */
    private void updateDropdown(EditBox box) {
        String query = box.getValue().trim().toLowerCase(Locale.ROOT);
        List<String> values = suggestions.getOrDefault(box, List.of());
        dropBox = box;
        dropIndex = 0;
        if (query.isEmpty()) {
            dropMatches = values.stream().limit(DROP_ROWS).toList();
            return;
        }
        List<String> starts = new ArrayList<>(), contains = new ArrayList<>();
        for (String candidate : values) {
            String id = ekuzo.crazyworldprogression.config.Named.id(candidate).toLowerCase(Locale.ROOT), path = id.substring(id.indexOf(':') + 1);
            String name = ekuzo.crazyworldprogression.config.Named.name(candidate).toLowerCase(Locale.ROOT);
            if (id.equals(query) || name.equals(query)) continue;
            if (path.startsWith(query) || id.startsWith(query) || name.startsWith(query)) starts.add(candidate);
            else if (id.contains(query) || name.contains(query)) contains.add(candidate);
        }
        starts.sort(java.util.Comparator.comparingInt((String entry) -> ekuzo.crazyworldprogression.config.Named.name(entry).length()).thenComparing(String::compareTo));
        starts.addAll(contains);
        dropMatches = starts.stream().limit(DROP_ROWS).toList();
    }

    private boolean dropdownShown() {
        return dropBox != null && dropBox.isFocused() && !dropMatches.isEmpty() && suggestions.containsKey(dropBox);
    }

    private int dropX() { return Math.max(left, Math.min(dropBox.getX(), left + width - dropWidth())); }

    private int dropWidth() { return Math.max(dropBox.getWidth(), 150); }

    private int dropTop() { return dropBox.getY() + dropBox.getHeight() + 1; }

    private int dropRowAt(double mx, double my) {
        if (!dropdownShown()) return -1;
        int x = dropX(), y = dropTop();
        if (mx < x || mx >= x + dropWidth() || my < y) return -1;
        int row = (int) ((my - y) / DROP_ROW);
        return row < dropMatches.size() ? row : -1;
    }

    /** A click on a suggestion takes it; true when the click was on one. */
    boolean clickDropdown(double mx, double my) {
        int row = dropRowAt(mx, my);
        if (row < 0) return false;
        acceptDropdown(row);
        return true;
    }

    private void acceptDropdown(int row) {
        EditBox box = dropBox;
        String value = dropMatches.get(row);
        dropMatches = List.of();
        box.setValue(ekuzo.crazyworldprogression.config.Named.name(value));
        box.moveCursorToEnd(false);
        dropMatches = List.of();
    }

    private void drawDropdown(GuiGraphicsExtractor graphics, int mouseX, int mouseY, Font font) {
        if (!dropdownShown()) return;
        int x = dropX(), y = dropTop(), w = dropWidth(), h = dropMatches.size() * DROP_ROW;
        graphics.fill(x - 1, y - 1, x + w + 1, y + h + 1, AdminStyle.ACCENT);
        graphics.fill(x, y, x + w, y + h, 0xF0101318);
        int hovered = dropRowAt(mouseX, mouseY);
        for (int row = 0; row < dropMatches.size(); row++) {
            int rowY = y + row * DROP_ROW;
            if (row == dropIndex || row == hovered)
                graphics.fill(x, rowY, x + w, rowY + DROP_ROW, row == dropIndex ? 0xFF33294D : 0xFF242A35);
            graphics.text(font, Component.literal(trim(font, ekuzo.crazyworldprogression.config.Named.name(dropMatches.get(row)), w - 8)), x + 4, rowY + 3, 0xFFF0F1F3, false);
        }
    }

    // ---- drawing ----

    /** The canvas, nodes and side panel background; drawn before the panel's widgets. */
    void render(GuiGraphicsExtractor graphics, int mouseX, int mouseY) {
        Font font = host.font();
        graphics.fill(left, top, left + width, top + height, 0xFF111318);
        graphics.fill(left, top, left + width, top + TOOL_BAR, AdminStyle.SIDEBAR);
        graphics.fill(left, top + TOOL_BAR - 1, left + width, top + TOOL_BAR, AdminStyle.BORDER);
        drawGrid(graphics);
        graphics.enableScissor(canvasLeft(), canvasTop(), canvasRight(), canvasBottom());
        graphics.pose().pushMatrix();
        graphics.pose().translate((float) (canvasLeft() - camX * zoom), (float) (canvasTop() - camY * zoom));
        graphics.pose().scale((float) zoom, (float) zoom);
        drawWires(graphics);
        for (Node node : nodes) drawNode(graphics, node, font);
        if (wireFrom != null) bezier(graphics, wireFrom.x + NODE_WIDTH, wireFrom.y + HEADER / 2.0, wireX, wireY, 0xFFFFD27C);
        graphics.pose().popMatrix();
        graphics.disableScissor();
        if (selected != null) drawSidePanel(graphics, font);
        graphics.fill(left, top + height - STATUS_BAR, left + width, top + height, AdminStyle.FOOTER);
        boolean fresh = !status.isEmpty() && (statusError || net.minecraft.util.Util.getMillis() - statusAt < 8000);
        String bottom = fresh ? status
                : "Right-click: add node · drag a right pin onto a node: connect · drag empty space: move · scroll: zoom · "
                + "click a purple quest: open it · F: fit · Del: delete";
        graphics.text(font, Component.literal(trim(font, bottom, width - 12)), left + 6, top + height - STATUS_BAR + 3,
                fresh ? (statusError ? 0xFFFF7A7A : 0xFF8FE3A1) : AdminStyle.HINT, false);
        // Graph boundaries: a thin frame so the tab reads as one area.
        // (A frame only: card() fills the whole box with the border colour first, which covered the graph.)
        AdminStyle.frame(graphics, left - 1, top - 1, left + width + 1, top + height + 1, AdminStyle.BORDER);
    }

    /** Field labels and the context menu; drawn after the panel's widgets. */
    void renderOverlay(GuiGraphicsExtractor graphics, int mouseX, int mouseY) {
        Font font = host.font();
        for (Label label : labels) graphics.text(font, Component.literal(label.text()), label.x(), label.y() + 1, AdminStyle.LABEL, false);
        drawDropdown(graphics, mouseX, mouseY, font);
        if (!menu.isEmpty()) drawMenu(graphics, mouseX, mouseY, font);
        Node hovered = inCanvas(mouseX, mouseY) ? nodeAt(worldX(mouseX), worldY(mouseY)) : null;
        if (hovered != null && hovered.linked()) {
            String tip = "Click to open " + hovered.link.questId() + " · " + hovered.link.why();
            int w = font.width(tip) + 8;
            int x = Math.min(mouseX + 8, left + width - w), y = mouseY + 12;
            graphics.fill(x, y, x + w, y + 14, 0xF0101318);
            graphics.text(font, Component.literal(tip), x + 4, y + 3, 0xFFE6E6E6, false);
        }
    }

    private void drawGrid(GuiGraphicsExtractor graphics) {
        double step = GRID * zoom;
        if (step < 8) return;
        double offsetX = -((camX * zoom) % step), offsetY = -((camY * zoom) % step);
        for (double x = canvasLeft() + offsetX; x < canvasRight(); x += step)
            if (x >= canvasLeft()) graphics.fill((int) x, canvasTop(), (int) x + 1, canvasBottom(), 0xFF181B22);
        for (double y = canvasTop() + offsetY; y < canvasBottom(); y += step)
            if (y >= canvasTop()) graphics.fill(canvasLeft(), (int) y, canvasRight(), (int) y + 1, 0xFF181B22);
    }

    private void drawWires(GuiGraphicsExtractor graphics) {
        for (Node node : nodes) {
            if (node.target == null || node == wireFrom) continue;
            Node target = node.target;
            boolean active = node == selected || target == selected;
            int color = target.kind == Kind.END ? (target.outcome == null ? 0xFFB0B6C0 : 0xFFE0B050) : 0xFFE8E8E8;
            if (active) color = 0xFFB79CFF;
            bezier(graphics, node.x + NODE_WIDTH, node.y + HEADER / 2.0, target.x, target.y + HEADER / 2.0, color);
        }
        for (Node node : nodes) {
            if (node.kind != Kind.STEP) continue;
            Node reset = stepById(text(node.data, "reset_to"));
            if (reset == null) continue;
            dashed(graphics, node.x + NODE_WIDTH / 2.0, node.y + height(node), reset.x + NODE_WIDTH / 2.0,
                    reset.y + height(reset), 0xFFE05555);
        }
        // Quest links: needed quests lead into Start, the endings lead on to the following quests.
        Node start = start();
        for (Node node : nodes) {
            if (node.kind == Kind.BEFORE)
                dashedWire(graphics, node.x + NODE_WIDTH, node.y + HEADER / 2.0, start.x, start.y + HEADER / 2.0, LINK_COLOR);
            else if (node.kind == Kind.AFTER)
                for (Node end : nodes)
                    if (end.kind == Kind.END && (end.plainEnd() || after.size() == 1))
                        dashedWire(graphics, end.x + NODE_WIDTH, end.y + HEADER / 2.0, node.x, node.y + HEADER / 2.0, LINK_COLOR);
        }
    }

    /** An S-shaped wire like a blueprint's, drawn as small squares along a cubic curve. */
    private static void bezier(GuiGraphicsExtractor graphics, double x0, double y0, double x1, double y1, int color) {
        curve(graphics, x0, y0, x1, y1, color, false);
    }

    private static void dashedWire(GuiGraphicsExtractor graphics, double x0, double y0, double x1, double y1, int color) {
        curve(graphics, x0, y0, x1, y1, color, true);
    }

    private static void curve(GuiGraphicsExtractor graphics, double x0, double y0, double x1, double y1, int color, boolean dashed) {
        double bend = Math.max(40, Math.abs(x1 - x0) * 0.5);
        double cx0 = x0 + bend, cx1 = x1 - bend;
        int samples = (int) Math.max(16, Math.min(160, (Math.abs(x1 - x0) + Math.abs(y1 - y0)) / 3));
        for (int i = 0; i <= samples; i++) {
            if (dashed && (i / 3) % 2 == 1) continue;
            double t = i / (double) samples, u = 1 - t;
            double x = u * u * u * x0 + 3 * u * u * t * cx0 + 3 * u * t * t * cx1 + t * t * t * x1;
            double y = u * u * u * y0 + 3 * u * u * t * y0 + 3 * u * t * t * y1 + t * t * t * y1;
            graphics.fill((int) x - 1, (int) y - 1, (int) x + 1, (int) y + 1, color);
        }
    }

    /** reset_to: a dashed curve under the nodes. */
    private static void dashed(GuiGraphicsExtractor graphics, double x0, double y0, double x1, double y1, int color) {
        double drop = 40;
        int samples = 60;
        for (int i = 0; i <= samples; i++) {
            if ((i / 3) % 2 == 1) continue;
            double t = i / (double) samples, u = 1 - t;
            double x = u * u * u * x0 + 3 * u * u * t * x0 + 3 * u * t * t * x1 + t * t * t * x1;
            double y = u * u * u * y0 + 3 * u * u * t * (y0 + drop) + 3 * u * t * t * (y1 + drop) + t * t * t * y1;
            graphics.fill((int) x - 1, (int) y - 1, (int) x + 1, (int) y + 1, color);
        }
    }

    private int height(Node node) { return HEADER + bodyLines(node) * LINE + 8; }

    private List<String> details(Node node) {
        List<String> lines = new ArrayList<>();
        switch (node.kind) {
            case START -> {
                Map<String, Object> start = map(quest.get("start"));
                if (start.containsKey("npc")) lines.add("NPC " + text(start, "npc")
                        + (Boolean.TRUE.equals(start.get("by_dialog")) ? " (dialog starts it)" : " offers it"));
                else if (start.containsKey("location")) lines.add("At " + locationText(map(start.get("location"))));
                else if (start.containsKey("box")) lines.add("Entering a box (see file)");
                else if (start.containsKey("dungeon") || start.containsKey("pocket"))
                    lines.add("Entering " + text(start, start.containsKey("pocket") ? "pocket" : "dungeon"));
                else lines.add("Started by scripts, dialogs or admins");
                List<Object> requires = list(quest.get("requires"));
                if (!requires.isEmpty()) lines.add("Needs " + String.join(", ", requires.stream().map(String::valueOf).toList()));
            }
            case END -> {
                List<Object> rewards = list((node.outcome == null ? quest : node.data).get("rewards"));
                lines.add(rewards.isEmpty() ? "No rewards" : rewards.size() + " reward(s)");
                if (node.outcome != null && !text(node.data, "text").isEmpty()) lines.add(text(node.data, "text"));
            }
            case BEFORE, AFTER -> {
                lines.add(node.link.title());
                lines.add(node.link.why());
            }
            case STEP -> {
                String type = node.type();
                String npc = text(node.data, "npc");
                String target = text(node.data, switch (type) {
                    case "kill" -> targetKey(node);
                    case "deliver" -> "item";
                    case "harvest" -> "crop";
                    case "dungeon_phase" -> node.data.containsKey("pocket") ? "pocket" : "dungeon";
                    default -> "-";
                });
                StringBuilder detail = new StringBuilder();
                if (!npc.isEmpty()) detail.append("NPC ").append(npc);
                if (!target.isEmpty()) detail.append(detail.isEmpty() ? "" : " · ").append(target);
                if (!text(node.data, "count").isEmpty() && !text(node.data, "count").equals("1"))
                    detail.append(" ×").append(text(node.data, "count"));
                if (type.equals("dungeon_phase")) detail.append(" #").append(text(node.data, "encounter").isEmpty() ? "1" : text(node.data, "encounter"));
                if (type.equals("talk") && text(node.data, "complete").equals("action")) detail.append(" · by dialog action");
                if (!detail.isEmpty()) lines.add(detail.toString());
                if (node.data.get("location") != null) lines.add("⌖ " + locationText(map(node.data.get("location"))));
                List<Object> rewards = list(node.data.get("rewards"));
                if (!rewards.isEmpty()) lines.add("+ " + rewardsText(rewards));
            }
        }
        return lines;
    }

    private List<FormattedCharSequence> stepText(Node node) {
        String text = text(node.data, "text");
        List<FormattedCharSequence> wrapped = host.font().split(Component.literal(text.isEmpty() ? "(no text)" : text), NODE_WIDTH - 12);
        return wrapped.size() > 2 ? wrapped.subList(0, 2) : wrapped;
    }

    private int bodyLines(Node node) {
        return (node.kind == Kind.STEP ? stepText(node).size() : 0) + details(node).size();
    }

    private void drawNode(GuiGraphicsExtractor graphics, Node node, Font font) {
        int x = (int) node.x, y = (int) node.y, h = height(node);
        String problem = problem(node);
        int border = node == selected ? 0xFFB79CFF : problem != null ? 0xFFE05555 : node.linked() ? 0xFF5B4A8A : 0xFF2A2F3A;
        graphics.fill(x + 3, y + 3, x + NODE_WIDTH + 3, y + h + 3, 0x60000000);
        AdminStyle.card(graphics, x, y, x + NODE_WIDTH, y + h, node.linked() ? 0xF01A1726 : 0xF0181C24, border);
        graphics.fill(x + 1, y + 1, x + NODE_WIDTH - 1, y + HEADER, headerColor(node));
        graphics.text(font, Component.literal(trim(font, nodeTitle(node), NODE_WIDTH - 16)), x + 6, y + 4, 0xFFFFFFFF, true);
        int lineY = y + HEADER + 4;
        if (node.kind == Kind.STEP) {
            for (FormattedCharSequence line : stepText(node)) {
                graphics.text(font, line, x + 6, lineY, 0xFFE6E6E6, false);
                lineY += LINE;
            }
        }
        for (String detail : details(node)) {
            graphics.text(font, Component.literal(trim(font, detail, NODE_WIDTH - 12)), x + 6, lineY,
                    node.linked() && lineY == y + HEADER + 4 ? 0xFFE6E6E6 : AdminStyle.DETAIL, false);
            lineY += LINE;
        }
        if (node.hasInput()) pin(graphics, x, y + HEADER / 2, node.kind == Kind.END ? 0xFFE0B050 : 0xFFE8E8E8, true);
        if (node.hasOutput()) pin(graphics, x + NODE_WIDTH, y + HEADER / 2, node.target == null ? 0xFF707680 : 0xFFE8E8E8,
                node.target != null);
        if (node.kind == Kind.BEFORE) pin(graphics, x + NODE_WIDTH, y + HEADER / 2, LINK_COLOR, true);
        if (node.kind == Kind.AFTER) pin(graphics, x, y + HEADER / 2, LINK_COLOR, true);
    }

    private static void pin(GuiGraphicsExtractor graphics, int cx, int cy, int color, boolean filled) {
        graphics.fill(cx - PIN, cy - PIN, cx + PIN, cy + PIN, 0xFF0C0E13);
        graphics.fill(cx - PIN + 1, cy - PIN + 1, cx + PIN - 1, cy + PIN - 1, color);
        if (!filled) graphics.fill(cx - PIN + 2, cy - PIN + 2, cx + PIN - 2, cy + PIN - 2, 0xFF0C0E13);
    }

    private String nodeTitle(Node node) {
        return switch (node.kind) {
            case START -> "▶ Start";
            case END -> node.outcome == null ? "■ End · quest done" : "■ Ending · " + node.outcome;
            case STEP -> node.type().replace('_', ' ').toUpperCase(Locale.ROOT) + " · " + node.id();
            case BEFORE -> "◀ Needs quest · " + node.link.questId();
            case AFTER -> "▶ Leads to · " + node.link.questId();
        };
    }

    private int headerColor(Node node) {
        return switch (node.kind) {
            case START -> 0xFF2E7D4F;
            case END -> node.outcome == null ? 0xFF4A505C : 0xFF8A6A1E;
            case BEFORE, AFTER -> 0xFF4B3A7A;
            case STEP -> switch (node.type()) {
                case "talk" -> 0xFF2F5E9E;
                case "kill" -> 0xFF9E2F2F;
                case "reach" -> 0xFF2F8A5E;
                case "deliver" -> 0xFFB0702A;
                case "harvest" -> 0xFF6E8A2F;
                case "defend" -> 0xFF6A3FA0;
                case "escort" -> 0xFF2F8A8A;
                case "dungeon_phase" -> 0xFF7A2F4A;
                default -> 0xFF505866;
            };
        };
    }

    private void drawSidePanel(GuiGraphicsExtractor graphics, Font font) {
        int sideLeft = left + width - SIDE_WIDTH, bottom = canvasBottom();
        graphics.fill(sideLeft, canvasTop(), left + width, bottom, AdminStyle.PANEL);
        graphics.fill(sideLeft, canvasTop(), sideLeft + 1, bottom, AdminStyle.BORDER);
        graphics.text(font, Component.literal(trim(font, nodeTitle(selected), SIDE_WIDTH - 16)), sideLeft + 8, canvasTop() + 6,
                AdminStyle.HEADING, false);
        int y = sideTextY + 4;
        String problem = problem(selected);
        if (problem != null) {
            for (FormattedCharSequence line : font.split(Component.literal("⚠ " + problem), SIDE_WIDTH - 16)) {
                graphics.text(font, line, sideLeft + 8, y, 0xFFFF7A7A, false);
                y += LINE;
            }
        }
        if (rewardProblem != null) {
            for (FormattedCharSequence line : font.split(Component.literal("Rewards: " + rewardProblem), SIDE_WIDTH - 16)) {
                graphics.text(font, line, sideLeft + 8, y, 0xFFFF7A7A, false);
                y += LINE;
            }
        }
        String help = switch (selected.kind) {
            case START -> "The wire from Start leads to the first step.";
            case END -> selected.outcome == null ? "Steps wired here end the quest with its normal rewards."
                    : "Steps wired here end the quest with this outcome's rewards instead.";
            case STEP -> "Rewards: kind id amount, split by ; (item minecraft:bread 3; currency mod:coin 25; "
                    + "skill_xp fighting 200; reputation npc_id 10; loot_pool mod:pool; clan_xp 100).";
            default -> "";
        };
        y += 4;
        for (FormattedCharSequence line : font.split(Component.literal(help), SIDE_WIDTH - 16)) {
            if (y > bottom - LINE) break;
            graphics.text(font, line, sideLeft + 8, y, AdminStyle.HINT, false);
            y += LINE;
        }
    }

    private void drawMenu(GuiGraphicsExtractor graphics, int mouseX, int mouseY, Font font) {
        int h = menu.size() * 14 + 4;
        AdminStyle.card(graphics, menuX, menuY, menuX + 150, menuY + h, AdminStyle.CARD, AdminStyle.ACCENT);
        int hovered = menuIndex(mouseX, mouseY);
        for (int i = 0; i < menu.size(); i++) {
            int y = menuY + 2 + i * 14;
            if (i == hovered) graphics.fill(menuX + 1, y, menuX + 149, y + 14, 0xFF2C2540);
            graphics.text(font, Component.literal(menu.get(i).label()), menuX + 6, y + 3, 0xFFE6E6E6, false);
        }
    }

    private static String trim(Font font, String text, int room) {
        if (font.width(text) <= room) return text;
        return font.plainSubstrByWidth(text, Math.max(1, room - font.width("…"))) + "…";
    }

    // ---- values ----

    private Map<String, Object> playerLocation() {
        Map<String, Object> location = new LinkedHashMap<>();
        Minecraft client = Minecraft.getInstance();
        BlockPos pos = client.player == null ? BlockPos.ZERO : client.player.blockPosition();
        location.put("x", pos.getX());
        location.put("y", pos.getY());
        location.put("z", pos.getZ());
        if (client.player != null) {
            String dimension = client.player.level().dimension().identifier().toString();
            if (!dimension.equals("minecraft:overworld")) location.put("dimension", dimension);
        }
        location.put("radius", 5);
        return location;
    }

    private static String locationText(Map<String, Object> location) {
        if (location.isEmpty()) return "";
        StringBuilder text = new StringBuilder();
        for (String axis : List.of("x", "y", "z")) if (location.get(axis) != null) text.append(number(location.get(axis))).append(' ');
        if (location.get("radius") != null) text.append(number(location.get("radius")));
        return text.toString().trim();
    }

    /** "x y z [radius]" (y may be left out with "x ~ z"); null while the text is incomplete. */
    private static Map<String, Object> parseLocation(String text, Map<String, Object> old) {
        String[] parts = text.trim().split("[\\s,]+");
        if (parts.length < 3) return null;
        try {
            Map<String, Object> location = new LinkedHashMap<>();
            location.put("x", parseNumber(parts[0]));
            if (!parts[1].equals("~")) location.put("y", parseNumber(parts[1]));
            location.put("z", parseNumber(parts[2]));
            if (old.get("dimension") != null) location.put("dimension", old.get("dimension"));
            if (parts.length > 3) location.put("radius", parseNumber(parts[3]));
            return location;
        } catch (NumberFormatException exception) {
            return null;
        }
    }

    private static Object parseNumber(String text) {
        double value = Double.parseDouble(text);
        return value == Math.rint(value) ? (Object) (int) value : (Object) value;
    }

    private static String number(Object value) {
        if (value instanceof Number number && number.doubleValue() == Math.rint(number.doubleValue()))
            return Long.toString(number.longValue());
        return String.valueOf(value);
    }

    private static String rewardsText(List<Object> rewards) {
        List<String> parts = new ArrayList<>();
        for (Object raw : rewards) {
            Map<String, Object> reward = map(raw);
            if (reward.containsKey("clan_xp")) {
                parts.add("clan_xp " + number(reward.get("clan_xp")));
                continue;
            }
            for (String kind : List.of("currency", "item", "skill_xp", "loot_pool", "loot_table", "reputation")) {
                if (!reward.containsKey(kind)) continue;
                Object amount = reward.get(kind.equals("item") ? "count" : kind.startsWith("loot") ? "rolls" : "amount");
                if (amount == null) amount = reward.get("amount");
                parts.add(kind + " " + reward.get(kind) + (amount == null ? "" : " " + number(amount)));
                break;
            }
        }
        return String.join("; ", parts);
    }

    private static List<Object> parseRewards(String text) {
        List<Object> rewards = new ArrayList<>();
        for (String part : text.split(";")) {
            String[] words = part.trim().split("\\s+");
            if (words.length == 0 || words[0].isEmpty()) continue;
            String kind = words[0].toLowerCase(Locale.ROOT);
            Map<String, Object> reward = new LinkedHashMap<>();
            if (kind.equals("clan_xp")) {
                if (words.length < 2) throw new IllegalArgumentException("clan_xp needs an amount");
                reward.put("clan_xp", integer(words[1]));
                rewards.add(reward);
                continue;
            }
            if (!List.of("currency", "item", "skill_xp", "loot_pool", "loot_table", "reputation").contains(kind))
                throw new IllegalArgumentException("unknown kind " + kind);
            if (words.length < 2) throw new IllegalArgumentException(kind + " needs an id");
            reward.put(kind, words[1]);
            if (words.length > 2)
                reward.put(kind.equals("item") ? "count" : kind.startsWith("loot") ? "rolls" : "amount", integer(words[2]));
            else if (!kind.startsWith("loot") && !kind.equals("item"))
                throw new IllegalArgumentException(kind + " needs an amount");
            rewards.add(reward);
        }
        return rewards;
    }

    private static int integer(String text) {
        try {
            return Integer.parseInt(text);
        } catch (NumberFormatException exception) {
            throw new IllegalArgumentException(text + " is not a whole number");
        }
    }

    private static List<String> itemCache;

    private static List<String> items() {
        if (itemCache == null) {
            List<String> items = new ArrayList<>();
            BuiltInRegistries.ITEM.keySet().forEach(id -> items.add(id.toString()));
            items.sort(String::compareTo);
            itemCache = List.copyOf(items);
        }
        return itemCache;
    }

    private void set(Map<String, Object> data, String key, String value) {
        if (value == null || value.isBlank()) data.remove(key);
        else data.put(key, value.trim());
        changed();
    }

    private void setNumber(Map<String, Object> data, String key, String value) {
        if (value.isBlank()) {
            data.remove(key);
            changed();
            return;
        }
        try {
            data.put(key, Integer.parseInt(value.trim()));
            changed();
        } catch (NumberFormatException ignored) { }
    }

    private static String text(Map<String, Object> data, String key) {
        if (data == null) return "";
        Object value = data.get(key);
        return value == null ? "" : value instanceof Number ? number(value) : String.valueOf(value).trim();
    }

    private static Map<String, Object> map(Object value) {
        Map<String, Object> copy = new LinkedHashMap<>();
        if (value instanceof Map<?, ?> raw) raw.forEach((key, item) -> copy.put(String.valueOf(key), item));
        return copy;
    }

    private static List<Object> list(Object value) {
        return value instanceof List<?> raw ? new ArrayList<>(raw) : new ArrayList<>();
    }

    private static Map<String, Object> deepCopy(Map<String, Object> data) {
        Object copy = QuestFiles.fromJson(QuestFiles.toJson(data));
        return map(copy);
    }
}
