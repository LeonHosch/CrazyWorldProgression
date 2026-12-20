package ekuzo.crazyworldprogression.client;

import com.google.gson.Gson;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import ekuzo.crazyworldprogression.CrazyWorldProgression;
import ekuzo.crazyworldprogression.admin.AdminPanelNetworking;
import ekuzo.crazyworldprogression.quest.QuestEditorNetworking;
import ekuzo.crazyworldprogression.quest.QuestFiles;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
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
 * The visual quest editor (opened from the quest's Graph tab in the admin panel): a blueprint-like canvas where the
 * quest's start, every step and every ending is a node. A wire from a node's right pin to another node sets what comes
 * next (a step's {@code next}, or its ending and outcome); a dashed red line shows {@code reset_to}. Clicking a node
 * opens its fields on the right. Save sends the quest's fields back to the server, which checks and writes the file;
 * node positions are kept in the file under {@code editor}.
 */
final class QuestGraphScreen extends Screen {
    private static final Gson GSON = new Gson();
    private static final List<String> TYPES = List.of("talk", "kill", "reach", "deliver", "harvest", "defend", "escort",
            "dungeon_phase", "script");
    private static final List<String> QUALITIES = List.of("", "miserable", "normal", "fine", "superior", "perfect");
    private static final List<String> START_KINDS = List.of("none", "npc", "location", "dungeon");
    private static final String START_KEY = "@start", END_KEY = "@end", OUTCOME_PREFIX = "@end:";
    private static final int TOP_BAR = 26, STATUS_BAR = 14, SIDE_WIDTH = 230;
    private static final int NODE_WIDTH = 176, HEADER = 16, LINE = 10, PIN = 5;
    private static final int GRID = 32;
    private static final double MIN_ZOOM = 0.35, MAX_ZOOM = 2.0;
    private static final int COLUMN_GAP = 240, ROW_GAP = 130;

    private enum Kind { START, STEP, END }

    /** One node: the start, a step (its YAML map) or an ending (the plain end, or an outcome with its map). */
    private static final class Node {
        final Kind kind;
        final Map<String, Object> data;
        String outcome;
        double x, y;
        Node target;

        Node(Kind kind, Map<String, Object> data) {
            this.kind = kind;
            this.data = data;
        }

        boolean plainEnd() { return kind == Kind.END && outcome == null; }

        boolean hasOutput() { return kind != Kind.END; }

        boolean hasInput() { return kind != Kind.START; }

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
            };
        }
    }

    private record MenuItem(String label, Runnable action) { }

    private final String questId;
    private final Map<String, Object> quest;
    private final Map<String, List<String>> lists = new LinkedHashMap<>();
    private final List<Node> nodes = new ArrayList<>();
    private Node selected;
    private double camX = -40, camY = -40, zoom = 1.0;
    private boolean dirty, closeWarned;
    private String status = "";
    private boolean statusError;
    private long statusAt;

    // Mouse gestures.
    private Node dragging, wireFrom;
    private boolean panning;
    private double wireX, wireY;
    private List<MenuItem> menu = List.of();
    private int menuX, menuY;
    private double menuWorldX, menuWorldY;

    // Side panel inputs and their suggestion lists.
    private final Map<EditBox, List<String>> suggestions = new LinkedHashMap<>();
    private String rewardProblem;
    private int sideTextY;

    private QuestGraphScreen(String questId, JsonObject root) {
        super(Component.literal("Quest graph"));
        this.questId = questId;
        Object parsed = QuestFiles.fromJson(root.get("quest"));
        this.quest = parsed instanceof Map<?, ?> ? map(parsed) : new LinkedHashMap<>();
        JsonObject listJson = root.has("lists") && root.get("lists").isJsonObject() ? root.getAsJsonObject("lists") : new JsonObject();
        for (Map.Entry<String, JsonElement> entry : listJson.entrySet()) {
            List<String> values = new ArrayList<>();
            if (entry.getValue().isJsonArray()) entry.getValue().getAsJsonArray().forEach(item -> values.add(item.getAsString()));
            lists.put(entry.getKey(), values);
        }
        load();
    }

    static void initialize() {
        ClientPlayNetworking.registerGlobalReceiver(QuestEditorNetworking.OpenPayload.TYPE, (payload, context) -> {
            JsonElement root = JsonParser.parseString(payload.json());
            if (!root.isJsonObject()) return;
            context.client().gui.setScreen(new QuestGraphScreen(payload.questId(), root.getAsJsonObject()));
        });
        ClientPlayNetworking.registerGlobalReceiver(QuestEditorNetworking.ResultPayload.TYPE, (payload, context) -> {
            if (context.client().gui.screen() instanceof QuestGraphScreen screen) screen.saved(payload.message(), payload.error());
            else context.client().gui.hud.setOverlayMessage(Component.literal(payload.message()), false);
        });
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> {
            if (client.gui.screen() instanceof QuestGraphScreen) client.execute(() -> client.gui.setScreen(null));
        });
    }

    // ---- model: YAML fields <-> nodes ----

    private void load() {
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
        dirty = true;
        closeWarned = false;
    }

    // ---- screen ----

    @Override
    protected void init() {
        suggestions.clear();
        labels.clear();
        int right = width - 6;
        addRenderableWidget(AdminStyle.button("Save", AdminStyle.Kind.PRIMARY, ignored -> save(), right - 60, 4, 60, 18));
        addRenderableWidget(AdminStyle.button("Back to panel", AdminStyle.Kind.SECONDARY, ignored -> backToPanel(),
                right - 160, 4, 96, 18));
        addRenderableWidget(AdminStyle.button("Auto layout", AdminStyle.Kind.SECONDARY, ignored -> {
            autoLayout();
            changed();
        }, right - 244, 4, 80, 18));
        addRenderableWidget(AdminStyle.button("+ Step", AdminStyle.Kind.SECONDARY, ignored -> {
            double cx = camX + (canvasRight() - canvasLeft()) / 2.0 / zoom, cy = camY + (canvasBottom() - canvasTop()) / 2.0 / zoom;
            openAddMenu(canvasLeft() + 40, TOP_BAR + 4, cx, cy);
        }, right - 300, 4, 52, 18));
        if (selected != null) buildSidePanel();
    }

    private int canvasLeft() { return 0; }

    private int canvasTop() { return TOP_BAR; }

    private int canvasRight() { return selected == null ? width : width - SIDE_WIDTH; }

    private int canvasBottom() { return height - STATUS_BAR; }

    private boolean inCanvas(double x, double y) {
        return x >= canvasLeft() && x < canvasRight() && y >= canvasTop() && y < canvasBottom();
    }

    private double worldX(double screenX) { return camX + (screenX - canvasLeft()) / zoom; }

    private double worldY(double screenY) { return camY + (screenY - canvasTop()) / zoom; }

    private void select(Node node) {
        if (selected == node) return;
        selected = node;
        rewardProblem = null;
        rebuildWidgets();
    }

    // ---- side panel ----

    private void buildSidePanel() {
        int x = width - SIDE_WIDTH + 8, w = SIDE_WIDTH - 16;
        int y = TOP_BAR + 22;
        Node node = selected;
        switch (node.kind) {
            case START -> y = buildStartPanel(x, y, w);
            case END -> y = buildEndPanel(node, x, y, w);
            case STEP -> y = buildStepPanel(node, x, y, w);
        }
        sideTextY = y;
    }

    private int buildStepPanel(Node node, int x, int y, int w) {
        y = textField(x, y, w, "Id", node.id(), 64, List.of(), value -> {
            String old = node.id();
            String id = value.trim().toLowerCase(Locale.ROOT);
            node.data.put("id", id);
            for (Node other : nodes)
                if (other.kind == Kind.STEP && !old.isEmpty() && old.equals(text(other.data, "reset_to"))) other.data.put("reset_to", id);
            changed();
        });
        y = textField(x, y, w, "Text (journal)", text(node.data, "text"), 300, List.of(), value -> set(node.data, "text", value));
        String type = node.type();
        addRenderableWidget(AdminStyle.button("Type: " + type + "  ▸", AdminStyle.Kind.SELECT, ignored -> {
            String next = TYPES.get((TYPES.indexOf(node.type()) + 1) % TYPES.size());
            changeType(node, next);
        }, x, y + 10, w, 16));
        y += 30;
        switch (type) {
            case "talk" -> {
                y = textField(x, y, w, "NPC", text(node.data, "npc"), 64, lists.getOrDefault("npcs", List.of()),
                        value -> set(node.data, "npc", value));
                boolean action = text(node.data, "complete").equals("action");
                addRenderableWidget(AdminStyle.button(action ? "Completes: by a dialog action" : "Completes: when the dialog opens",
                        AdminStyle.Kind.SELECT, ignored -> {
                            if (action) node.data.remove("complete");
                            else node.data.put("complete", "action");
                            changed();
                            rebuildWidgets();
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
                addRenderableWidget(AdminStyle.button("Min quality: " + (quality.isEmpty() ? "any" : quality) + "  ▸",
                        AdminStyle.Kind.SELECT, ignored -> {
                            String next = QUALITIES.get((Math.max(0, QUALITIES.indexOf(text(node.data, "min_quality"))) + 1) % QUALITIES.size());
                            set(node.data, "min_quality", next);
                            rebuildWidgets();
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
        addRenderableWidget(AdminStyle.button("Delete step", AdminStyle.Kind.DANGER, ignored -> delete(node), x, y + 6, w, 16));
        return y + 28;
    }

    private int buildStartPanel(int x, int y, int w) {
        Map<String, Object> start = map(quest.get("start"));
        String kind = start.containsKey("npc") ? "npc" : start.containsKey("location") ? "location"
                : start.containsKey("dungeon") || start.containsKey("pocket") ? "dungeon" : "none";
        y = textField(x, y, w, "Quest title", text(quest, "title"), 120, List.of(), value -> set(quest, "title", value));
        addRenderableWidget(AdminStyle.button("Starts by: " + kind + "  ▸", AdminStyle.Kind.SELECT, ignored -> {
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
            rebuildWidgets();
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
                addRenderableWidget(AdminStyle.button(byDialog ? "Its dialog starts the quest itself" : "Its dialog offers the quest",
                        AdminStyle.Kind.SELECT, ignored -> {
                            if (byDialog) start.remove("by_dialog");
                            else start.put("by_dialog", true);
                            quest.put("start", start);
                            changed();
                            rebuildWidgets();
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
                addRenderableWidget(AdminStyle.button("Use my position", AdminStyle.Kind.SECONDARY, ignored -> {
                    start.put("location", playerLocation());
                    quest.put("start", start);
                    changed();
                    rebuildWidgets();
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
        addRenderableWidget(AdminStyle.button("Delete ending", AdminStyle.Kind.DANGER, ignored -> delete(node), x, y + 6, w, 16));
        return y + 28;
    }

    /** A labelled text field (label drawn in extractRenderState); returns the y below it. */
    private int textField(int x, int y, int w, String label, String value, int max, List<String> values, Consumer<String> onChange) {
        AdminStyle.FlatEditBox box = new AdminStyle.FlatEditBox(font, x, y + 10, w, 16, Component.literal(label));
        box.setMaxLength(max);
        box.setValue(value);
        box.moveCursorToStart(false);
        box.setResponder(text -> {
            onChange.accept(text);
            updateSuggestion(box);
        });
        addRenderableWidget(box);
        if (!values.isEmpty()) suggestions.put(box, values);
        labels.add(new Label(label, x, y));
        return y + 30;
    }

    private record Label(String text, int x, int y) { }

    private final List<Label> labels = new ArrayList<>();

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
        addRenderableWidget(AdminStyle.button("Use my position", AdminStyle.Kind.SECONDARY, ignored -> {
            data.put("location", playerLocation());
            changed();
            rebuildWidgets();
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
        rebuildWidgets();
    }

    private void delete(Node node) {
        if (node.kind == Kind.START || node.plainEnd()) return;
        for (Node other : nodes) if (other.target == node) other.target = node.kind == Kind.STEP ? node.target : plainEnd();
        if (node.kind == Kind.STEP)
            for (Node other : nodes) if (other.kind == Kind.STEP && node.id().equals(text(other.data, "reset_to"))) other.data.remove("reset_to");
        nodes.remove(node);
        if (selected == node) selected = null;
        changed();
        rebuildWidgets();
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
        openMenu(items, screenX, screenY, worldX, worldY);
    }

    private void openMenu(List<MenuItem> items, int screenX, int screenY, double worldX, double worldY) {
        menu = items;
        menuX = Math.min(screenX, width - 150);
        menuY = Math.min(screenY, height - items.size() * 14 - 4);
        menuWorldX = worldX;
        menuWorldY = worldY;
    }

    // ---- saving and leaving ----

    private void save() {
        for (Node node : nodes) {
            String problem = problem(node);
            if (problem != null) {
                select(node);
                setStatus(nodeTitle(node) + ": " + problem, true);
                return;
            }
        }
        if (nodes.stream().noneMatch(node -> node.kind == Kind.STEP)) {
            setStatus("A quest needs at least one step", true);
            return;
        }
        setStatus("Saving…", false);
        CwpClientPayloads.send(new QuestEditorNetworking.SavePayload(questId, GSON.toJson(QuestFiles.toJson(fields()))));
    }

    private void saved(String message, boolean error) {
        if (!error) dirty = false;
        setStatus(message, error);
    }

    private void setStatus(String message, boolean error) {
        status = message;
        statusError = error;
        statusAt = net.minecraft.util.Util.getMillis();
    }

    private void backToPanel() {
        if (dirty && !closeWarned) {
            closeWarned = true;
            setStatus("Unsaved changes: press again to leave without saving", true);
            return;
        }
        minecraft.gui.setScreen(null);
        CwpClientPayloads.send(new AdminPanelNetworking.RequestPanelPayload(CrazyWorldProgression.id("admin").toString(),
                "quests/edit/" + questId));
    }

    @Override
    public void onClose() {
        if (!menu.isEmpty()) {
            menu = List.of();
            return;
        }
        if (dirty && !closeWarned) {
            closeWarned = true;
            setStatus("Unsaved changes: press Esc again to close without saving (Ctrl+S saves)", true);
            return;
        }
        minecraft.gui.setScreen(null);
    }

    @Override
    public boolean isPauseScreen() { return false; }

    // ---- input ----

    private boolean typing() { return getFocused() instanceof EditBox; }

    @Override
    public boolean keyPressed(KeyEvent event) {
        int key = event.key();
        if (key == GLFW.GLFW_KEY_S && event.hasControlDownWithQuirk()) {
            save();
            return true;
        }
        if (key == GLFW.GLFW_KEY_TAB && getFocused() instanceof EditBox box && suggestions.containsKey(box)) {
            String match = match(box);
            if (match != null) {
                box.setValue(match);
                box.moveCursorToEnd(false);
                return true;
            }
        }
        if (!typing() && selected != null && key == GLFW.GLFW_KEY_DELETE) {
            delete(selected);
            return true;
        }
        if (!typing() && key == GLFW.GLFW_KEY_F) {
            frameAll();
            return true;
        }
        return super.keyPressed(event);
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        double mx = event.x(), my = event.y();
        if (!menu.isEmpty()) {
            int index = menuIndex(mx, my);
            List<MenuItem> items = menu;
            menu = List.of();
            if (index >= 0) items.get(index).action().run();
            return true;
        }
        if (super.mouseClicked(event, doubleClick)) return true;
        if (!inCanvas(mx, my)) return false;
        setFocused(null);
        double wx = worldX(mx), wy = worldY(my);
        if (event.button() == 1) {
            Node node = nodeAt(wx, wy);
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
                    select(copy);
                }));
                if (!items.isEmpty()) openMenu(items, (int) mx, (int) my, wx, wy);
            }
            return true;
        }
        if (event.button() == 2) {
            panning = true;
            return true;
        }
        if (event.button() != 0) return false;
        Node pin = outputPinAt(wx, wy);
        if (pin != null) {
            wireFrom = pin;
            wireX = wx;
            wireY = wy;
            return true;
        }
        Node node = nodeAt(wx, wy);
        if (node != null) {
            select(node);
            dragging = node;
            return true;
        }
        select(null);
        panning = true;
        return true;
    }

    @Override
    public boolean mouseDragged(MouseButtonEvent event, double dragX, double dragY) {
        if (wireFrom != null) {
            wireX = worldX(event.x());
            wireY = worldY(event.y());
            return true;
        }
        if (dragging != null) {
            dragging.x += dragX / zoom;
            dragging.y += dragY / zoom;
            changed();
            return true;
        }
        if (panning) {
            camX -= dragX / zoom;
            camY -= dragY / zoom;
            return true;
        }
        return super.mouseDragged(event, dragX, dragY);
    }

    @Override
    public boolean mouseReleased(MouseButtonEvent event) {
        if (wireFrom != null) {
            Node target = nodeAt(worldX(event.x()), worldY(event.y()));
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
            return true;
        }
        if (panning) {
            panning = false;
            return true;
        }
        return super.mouseReleased(event);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double horizontalAmount, double verticalAmount) {
        if (inCanvas(mouseX, mouseY) && verticalAmount != 0) {
            double beforeX = worldX(mouseX), beforeY = worldY(mouseY);
            zoom = Math.max(MIN_ZOOM, Math.min(MAX_ZOOM, zoom * (verticalAmount > 0 ? 1.1 : 1 / 1.1)));
            camX = beforeX - (mouseX - canvasLeft()) / zoom;
            camY = beforeY - (mouseY - canvasTop()) / zoom;
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, horizontalAmount, verticalAmount);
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
        for (String candidate : suggestions.getOrDefault(box, List.of()))
            if (candidate.startsWith(value) && !candidate.equals(value)) return candidate;
        for (String candidate : suggestions.getOrDefault(box, List.of()))
            if (candidate.contains(":") && candidate.substring(candidate.indexOf(':') + 1).startsWith(value)) return candidate;
        return null;
    }

    private void updateSuggestion(EditBox box) {
        if (!suggestions.containsKey(box)) return;
        String match = match(box);
        String value = box.getValue();
        box.setSuggestion(match == null || !match.startsWith(value) ? null : match.substring(value.length()));
    }

    // ---- drawing ----

    @Override
    public void extractBackground(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        // The canvas fills the whole screen.
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        graphics.fill(0, 0, width, height, 0xFF111318);
        drawGrid(graphics);
        graphics.enableScissor(canvasLeft(), canvasTop(), canvasRight(), canvasBottom());
        graphics.pose().pushMatrix();
        graphics.pose().translate((float) (canvasLeft() - camX * zoom), (float) (canvasTop() - camY * zoom));
        graphics.pose().scale((float) zoom, (float) zoom);
        drawWires(graphics);
        for (Node node : nodes) drawNode(graphics, node);
        if (wireFrom != null) bezier(graphics, wireFrom.x + NODE_WIDTH, wireFrom.y + HEADER / 2.0, wireX, wireY, 0xFFFFD27C);
        graphics.pose().popMatrix();
        graphics.disableScissor();
        // Top bar.
        graphics.fill(0, 0, width, TOP_BAR, AdminStyle.SIDEBAR);
        graphics.fill(0, TOP_BAR - 1, width, TOP_BAR, AdminStyle.BORDER);
        String title = "Quest graph · " + text(quest, "title") + " (" + questId + ")" + (dirty ? "  ● unsaved" : "");
        graphics.text(font, Component.literal(title), 8, 9, dirty ? AdminStyle.CHANGED : AdminStyle.HEADING, false);
        // Side panel.
        if (selected != null) drawSidePanel(graphics);
        // Status bar.
        graphics.fill(0, height - STATUS_BAR, width, height, AdminStyle.FOOTER);
        boolean fresh = !status.isEmpty() && (statusError || net.minecraft.util.Util.getMillis() - statusAt < 8000);
        String bottom = fresh ? status
                : "Right-click: add node · drag a right pin onto a node: connect · drag empty space: move · scroll: zoom · "
                + "F: fit · Del: delete · Ctrl+S: save";
        graphics.text(font, Component.literal(trim(bottom, width - 12)), 6, height - STATUS_BAR + 3,
                fresh ? (statusError ? 0xFFFF7A7A : 0xFF8FE3A1) : AdminStyle.HINT, false);
        super.extractRenderState(graphics, mouseX, mouseY, delta);
        for (Label label : labels) graphics.text(font, Component.literal(label.text()), label.x(), label.y() + 1, AdminStyle.LABEL, false);
        if (!menu.isEmpty()) drawMenu(graphics, mouseX, mouseY);
    }

    private void drawGrid(GuiGraphicsExtractor graphics) {
        double step = GRID * zoom;
        if (step < 8) return;
        double offsetX = -((camX * zoom) % step), offsetY = -((camY * zoom) % step);
        for (double x = canvasLeft() + offsetX; x < canvasRight(); x += step)
            graphics.fill((int) x, canvasTop(), (int) x + 1, canvasBottom(), 0xFF181B22);
        for (double y = canvasTop() + offsetY; y < canvasBottom(); y += step)
            graphics.fill(canvasLeft(), (int) y, canvasRight(), (int) y + 1, 0xFF181B22);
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
    }

    /** An S-shaped wire like a blueprint's, drawn as small squares along a cubic curve. */
    private static void bezier(GuiGraphicsExtractor graphics, double x0, double y0, double x1, double y1, int color) {
        double bend = Math.max(40, Math.abs(x1 - x0) * 0.5);
        double cx0 = x0 + bend, cx1 = x1 - bend;
        int samples = (int) Math.max(16, Math.min(120, (Math.abs(x1 - x0) + Math.abs(y1 - y0)) / 3));
        for (int i = 0; i <= samples; i++) {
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

    private int height(Node node) { return HEADER + bodyLines(node).size() * LINE + 8; }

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

    private List<String> bodyLines(Node node) {
        List<String> lines = new ArrayList<>();
        if (node.kind == Kind.STEP) {
            String text = text(node.data, "text");
            List<FormattedCharSequence> wrapped = font.split(Component.literal(text.isEmpty() ? "(no text)" : text), NODE_WIDTH - 12);
            for (int i = 0; i < Math.min(2, wrapped.size()); i++) lines.add("\u0000" + i);
        }
        for (String detail : details(node)) lines.add(detail);
        return lines;
    }

    private void drawNode(GuiGraphicsExtractor graphics, Node node) {
        int x = (int) node.x, y = (int) node.y, h = height(node);
        String problem = problem(node);
        int border = node == selected ? 0xFFB79CFF : problem != null ? 0xFFE05555 : 0xFF2A2F3A;
        graphics.fill(x + 3, y + 3, x + NODE_WIDTH + 3, y + h + 3, 0x60000000);
        AdminStyle.card(graphics, x, y, x + NODE_WIDTH, y + h, 0xF0181C24, border);
        int header = headerColor(node);
        graphics.fill(x + 1, y + 1, x + NODE_WIDTH - 1, y + HEADER, header);
        graphics.text(font, Component.literal(trim(nodeTitle(node), NODE_WIDTH - 16)), x + 6, y + 4, 0xFFFFFFFF, true);
        int lineY = y + HEADER + 4;
        if (node.kind == Kind.STEP) {
            String text = text(node.data, "text");
            List<FormattedCharSequence> wrapped = font.split(Component.literal(text.isEmpty() ? "(no text)" : text), NODE_WIDTH - 12);
            for (int i = 0; i < Math.min(2, wrapped.size()); i++) {
                graphics.text(font, wrapped.get(i), x + 6, lineY, 0xFFE6E6E6, false);
                lineY += LINE;
            }
        }
        for (String detail : details(node)) {
            graphics.text(font, Component.literal(trim(detail, NODE_WIDTH - 12)), x + 6, lineY, AdminStyle.DETAIL, false);
            lineY += LINE;
        }
        if (node.hasInput()) pin(graphics, x, y + HEADER / 2, node.kind == Kind.END ? 0xFFE0B050 : 0xFFE8E8E8, true);
        if (node.hasOutput()) pin(graphics, x + NODE_WIDTH, y + HEADER / 2, node.target == null ? 0xFF707680 : 0xFFE8E8E8,
                node.target != null);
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
        };
    }

    private int headerColor(Node node) {
        return switch (node.kind) {
            case START -> 0xFF2E7D4F;
            case END -> node.outcome == null ? 0xFF4A505C : 0xFF8A6A1E;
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

    private void drawSidePanel(GuiGraphicsExtractor graphics) {
        int left = width - SIDE_WIDTH;
        graphics.fill(left, TOP_BAR, width, height - STATUS_BAR, AdminStyle.PANEL);
        graphics.fill(left, TOP_BAR, left + 1, height - STATUS_BAR, AdminStyle.BORDER);
        graphics.text(font, Component.literal(trim(nodeTitle(selected), SIDE_WIDTH - 16)), left + 8, TOP_BAR + 8,
                AdminStyle.HEADING, false);
        int y = sideTextY + 4;
        String problem = problem(selected);
        if (problem != null) {
            for (FormattedCharSequence line : font.split(Component.literal("⚠ " + problem), SIDE_WIDTH - 16)) {
                graphics.text(font, line, left + 8, y, 0xFFFF7A7A, false);
                y += LINE;
            }
        }
        if (rewardProblem != null) {
            for (FormattedCharSequence line : font.split(Component.literal("Rewards: " + rewardProblem), SIDE_WIDTH - 16)) {
                graphics.text(font, line, left + 8, y, 0xFFFF7A7A, false);
                y += LINE;
            }
        }
        String help = switch (selected.kind) {
            case START -> "The wire from Start leads to the first step.";
            case END -> selected.outcome == null ? "Steps wired here end the quest with its normal rewards."
                    : "Steps wired here end the quest with this outcome's rewards instead.";
            case STEP -> "Rewards: kind id amount, split by ; (item minecraft:bread 3; currency mod:coin 25; "
                    + "skill_xp fighting 200; reputation npc_id 10; loot_pool mod:pool; clan_xp 100).";
        };
        y += 4;
        for (FormattedCharSequence line : font.split(Component.literal(help), SIDE_WIDTH - 16)) {
            if (y > height - STATUS_BAR - LINE) break;
            graphics.text(font, line, left + 8, y, AdminStyle.HINT, false);
            y += LINE;
        }
    }

    private void drawMenu(GuiGraphicsExtractor graphics, int mouseX, int mouseY) {
        int h = menu.size() * 14 + 4;
        AdminStyle.card(graphics, menuX, menuY, menuX + 150, menuY + h, AdminStyle.CARD, AdminStyle.ACCENT);
        int hovered = menuIndex(mouseX, mouseY);
        for (int i = 0; i < menu.size(); i++) {
            int y = menuY + 2 + i * 14;
            if (i == hovered) graphics.fill(menuX + 1, y, menuX + 149, y + 14, 0xFF2C2540);
            graphics.text(font, Component.literal(menu.get(i).label()), menuX + 6, y + 3, 0xFFE6E6E6, false);
        }
    }

    private String trim(String text, int room) {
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

    private List<String> items() {
        List<String> items = new ArrayList<>();
        BuiltInRegistries.ITEM.keySet().forEach(id -> items.add(id.toString()));
        items.sort(String::compareTo);
        return items;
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
