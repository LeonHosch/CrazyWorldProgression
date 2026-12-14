package ekuzo.crazyworldprogression.client;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import ekuzo.crazyworldprogression.CrazyWorldProgression;
import ekuzo.crazyworldprogression.loot.FishingJournal;
import ekuzo.crazyworldprogression.quest.QuestNetworking;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * The journal: a two-page book. Its first section, Completions, holds the quests, reputation, dungeons and raids. The
 * quest list (QuestNetworking's) shows accepted quests first, then the ones the player could start as "???" (with
 * who gives them), then completed ones greyed out; quests whose requirements are not met are not listed. Clicking an
 * active quest tracks it, and its page can guide the player to the goal with the coordinate guide (for a quest not
 * started yet: to where it starts; quests never start in the journal). K and /quests open
 * it on the quests. Reputation lists the NPCs the player has reputation with.
 * <p>
 * The loot part: The left page first lists the categories in sections: Completions (dungeons, raids), Loot (fishing,
 * mobs, events) and Collectibles (mounts, pets), each with its symbol. Picking one lists its entries like a
 * legend, with a back arrow to the categories. For loot, the right page shows the selected entry's loot in groups:
 * items the player has got show as themselves, others as the category's grey symbol, and fish the player's fishing
 * level is too low for as a black one. For collectibles it shows the mount or pet (turning with the mouse), its rarity
 * and stats, and a button to select it. Everything shown comes from the server, which never names an item, entry,
 * mount or pet the player has not got.
 */
final class FishingJournalScreen extends Screen {
    private static final String KEY = "screen.crazy-world-progression.fishing_journal.";
    private static final int WIDTH = 300, HEIGHT = 196, PAGE = 142, ROW = 13, CATEGORY_ROW = 18, SECTION_ROW = 14,
            SLOT = 22, COLUMNS = 6;
    private static final int PAPER = 0xFFEFE4C8, PAPER_SHADE = 0xFFE2D4B0, INK = 0xFF3B2A1A, INK_SOFT = 0xFF7A6448;
    private static final int COVER = 0xFF1F5C63, COVER_DARK = 0xFF123A3F, ACCENT = 0xFF2C7F89;
    private static final int HEADER = 11;
    private static final List<String> COLLECTIBLES = List.of("mounts", "pets");
    private final int level;
    private final List<Category> categories;
    /** The open category, or -1 while the categories are listed. */
    private int category = -1;
    private int selected;
    private int listScroll;
    private int left, top;
    /** Scroll offset of the loot page, in pixels. */
    private int lootScroll;

    /** The last loot journal the server sent; an empty message means "open this again". Cleared on disconnect. */
    private static int cachedLevel;
    private static List<Category> cachedLoot;
    /** The quest categories from the last quest list, the tracked quest and whether auto guide is on. */
    private static List<Category> cachedQuests = List.of();
    private static String trackedQuest = "";
    private static boolean autoGuide = true;
    private static net.minecraft.client.KeyMapping openKey;
    /** Entities shown on the collectible page, by entity type ID. */
    private static final Map<String, LivingEntity> PREVIEWS = new HashMap<>();

    private static final List<String> COMPLETIONS = List.of("quests", "collection", "reputation", "dungeons", "raids");

    private record Category(String id, Component name, Identifier unknown, Identifier locked, List<Place> places) {
        boolean collectibles() { return COLLECTIBLES.contains(id); }
        boolean quests() { return id.equals("quests"); }
        /** 0 completions (quests, reputation, dungeons, raids), 1 loot, 2 collectibles: the order of the sections. */
        int section() { return COMPLETIONS.contains(id) ? 0 : collectibles() ? 2 : 1; }
        /** The order within the completions section. */
        int rank() { return COMPLETIONS.contains(id) ? COMPLETIONS.indexOf(id) : COMPLETIONS.size(); }
        int found() { return places.stream().mapToInt(Place::found).sum(); }
        int total() { return places.stream().mapToInt(Place::total).sum(); }
    }
    /** An entry: loot (items in groups), or a mount or pet ({@code collectible} set). */
    private record Place(Component name, List<Fish> items, List<Group> groups, Collectible collectible, Quest quest, Rep rep) {
        Place(Component name, List<Fish> items, List<Group> groups, Collectible collectible, Quest quest) {
            this(name, items, groups, collectible, quest, null);
        }

        int found() {
            if (rep != null) return 1;
            if (quest != null) return quest.status().equals("done") ? 1 : 0;
            if (collectible != null) return collectible.unlocked() ? 1 : 0;
            return (int) items.stream().filter(fish -> fish.state().equals("caught")).count();
        }
        int total() { return collectible != null || quest != null || rep != null ? 1 : items.size(); }
    }
    /** Reputation with one NPC. */
    private record Rep(String name, long value, long max) { }
    /** A quest as the server lists it; step, progress and the rest only matter while it is active. */
    private record Quest(String id, String title, String description, String status, String chain, int order, String giver,
                         String start, boolean repeatable, boolean daily, boolean clan, int completions, List<String> doneSteps,
                         String step, int progress, int count, int number, int steps, boolean guide, String outcome,
                         List<String> rewards, List<Find> finds, List<ItemStack> collected) {
        boolean active() { return status.equals("active"); }
        /** Not started yet: shown as "???". */
        boolean secret() { return title.isEmpty(); }
        /** 0 active, 1 available or failed, 2 done: the order of the list. */
        int group() { return active() ? 0 : status.equals("done") ? 2 : 1; }
    }
    /** One find of an active search step. */
    private record Find(String name, boolean found) { }
    private record Collectible(boolean unlocked, String id, String rarity, int color, String entity, boolean selected,
                               List<String> stats) { }
    private record Fish(String state, ItemStack item, int level, List<String> when) { }
    /** Items under one heading (for fish: those that bite under the same conditions). */
    private record Group(Component label, int restrictions, List<Fish> fish) { }

    private FishingJournalScreen(int level, List<Category> categories) {
        super(Component.translatable(KEY + "title"));
        this.level = level;
        this.categories = categories;
    }

    static void initialize() {
        net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> {
            cachedLoot = null;
            PREVIEWS.clear();
        });
        ClientPlayNetworking.registerGlobalReceiver(FishingJournal.Payload.TYPE, (payload, context) -> {
            if (payload.json().isEmpty()) {
                if (cachedLoot != null) show(new FishingJournalScreen(cachedLevel, combined()), null);
                return;
            }
            JsonObject root = JsonParser.parseString(payload.json()).getAsJsonObject();
            List<Category> categories = new ArrayList<>();
            for (JsonElement element : root.getAsJsonArray("categories")) {
                JsonObject category = element.getAsJsonObject();
                String id = category.get("id").getAsString();
                List<Place> places = new ArrayList<>();
                for (JsonElement entry : category.getAsJsonArray("entries")) {
                    JsonObject object = entry.getAsJsonObject();
                    places.add(id.equals("fishing") ? fishingPlace(object)
                            : COLLECTIBLES.contains(id) ? collectible(object) : place(object));
                }
                // Known entries by name, then the ones still "???".
                places.sort(java.util.Comparator.comparing((Place place) -> place.found() == 0)
                        .thenComparing(place -> place.name().getString(), String.CASE_INSENSITIVE_ORDER));
                String icon = switch (id) {
                    case "fishing" -> "fish";
                    case "mobs" -> "mob";
                    case "dungeons" -> "dungeon";
                    case "raids" -> "raid";
                    case "mounts" -> "mount";
                    case "pets" -> "pet";
                    default -> "event";
                };
                categories.add(new Category(id, Component.translatable(KEY + "category." + id),
                        CrazyWorldProgression.id("textures/gui/" + icon + "_unknown.png"),
                        CrazyWorldProgression.id("textures/gui/" + icon + "_locked.png"), List.copyOf(places)));
            }
            // Loot first, then collectibles.
            categories.sort(java.util.Comparator.comparing(Category::collectibles));
            cachedLevel = root.get("level").getAsInt();
            cachedLoot = List.copyOf(categories);
            show(new FishingJournalScreen(cachedLevel, combined()), null);
        });
    }

    /** Completions (quests, reputation, dungeons, raids), then loot, then collectibles (loot when the server sent it). */
    private static List<Category> combined() {
        List<Category> all = new ArrayList<>(cachedQuests);
        if (cachedLoot != null) all.addAll(cachedLoot);
        all.sort(java.util.Comparator.comparingInt(Category::section).thenComparingInt(Category::rank));
        return List.copyOf(all);
    }

    /** The quest part: K and /quests open the journal on the quests, the list keeps it up to date, guides set the arrow. */
    static void initializeQuests() {
        net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> {
            cachedQuests = List.of();
            trackedQuest = "";
        });
        openKey = net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper.registerKeyMapping(new net.minecraft.client.KeyMapping(
                "key.crazy-world-progression.quests", com.mojang.blaze3d.platform.InputConstants.Type.KEYSYM,
                org.lwjgl.glfw.GLFW.GLFW_KEY_K, net.minecraft.client.KeyMapping.Category.register(CrazyWorldProgression.id("quests"))));
        net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents.END_CLIENT_TICK.register(client -> {
            while (openKey.consumeClick())
                if (client.player != null && client.gui.screen() == null) questAction("open", "");
        });
        ClientPlayNetworking.registerGlobalReceiver(QuestNetworking.ListPayload.TYPE, (payload, context) -> {
            readQuests(JsonParser.parseString(payload.json()).getAsJsonObject());
            Minecraft client = context.client();
            if (payload.open()) {
                FishingJournalScreen screen = new FishingJournalScreen(cachedLevel, combined());
                show(screen, "quests");
            } else if (client.gui.screen() instanceof FishingJournalScreen) {
                show(new FishingJournalScreen(cachedLevel, combined()), null);
            }
        });
        ClientPlayNetworking.registerGlobalReceiver(QuestNetworking.GuidePayload.TYPE, (payload, context) -> {
            Identifier dimension = Identifier.tryParse(payload.dimension());
            if (dimension == null) return;
            WaypointClient.set(dimension, payload.x(), payload.y(), payload.z());
            context.client().gui.hud.setOverlayMessage(Component.translatable(KEY + "quest.guiding", payload.label()), false);
        });
    }

    private static void questAction(String action, String quest) {
        CwpClientPayloads.send(new QuestNetworking.ActionPayload(action, quest));
    }

    /**
     * The quests as one category: accepted ones (the tracked one first), then the ones the player may start ("???"
     * unless they had started them before), then completed ones; within each by chain and order, then title. The
     * reputation category follows when the player has reputation with anyone.
     */
    private static void readQuests(JsonObject root) {
        ekuzo.crazyworldprogression.client.map.QuestMapData.read(root);
        trackedQuest = root.get("tracked").getAsString();
        autoGuide = root.get("autoguide").getAsBoolean();
        List<Quest> quests = new ArrayList<>();
        for (JsonElement element : root.getAsJsonArray("quests")) {
            JsonObject quest = element.getAsJsonObject();
            boolean active = quest.has("step");
            quests.add(new Quest(quest.get("id").getAsString(), quest.get("title").getAsString(),
                    quest.get("description").getAsString(), quest.get("status").getAsString(), quest.get("chain").getAsString(),
                    quest.get("order").getAsInt(), quest.get("giver").getAsString(), quest.get("start").getAsString(),
                    quest.get("repeatable").getAsBoolean(), quest.has("daily") && quest.get("daily").getAsBoolean(),
                    quest.has("clan") && quest.get("clan").getAsBoolean(), quest.get("completions").getAsInt(),
                    strings(quest, "done_steps"), active ? quest.get("step").getAsString() : "",
                    active ? quest.get("progress").getAsInt() : 0, active ? quest.get("count").getAsInt() : 0,
                    active ? quest.get("number").getAsInt() : 0, active ? quest.get("steps").getAsInt() : 0,
                    quest.has("guide") && quest.get("guide").getAsBoolean(),
                    quest.has("outcome") ? quest.get("outcome").getAsString() : "", strings(quest, "rewards"), finds(quest),
                    stacks(quest, "collected")));
        }
        quests.sort(java.util.Comparator.comparingInt(Quest::group)
                .thenComparing(quest -> !quest.id().equals(trackedQuest))
                .thenComparing(Quest::secret)
                .thenComparing(Quest::chain, String.CASE_INSENSITIVE_ORDER)
                .thenComparingInt(Quest::order)
                .thenComparing(Quest::title, String.CASE_INSENSITIVE_ORDER));
        List<Category> categories = new ArrayList<>();
        List<Place> places = new ArrayList<>();
        for (Quest quest : quests)
            places.add(new Place(Component.literal(quest.secret() ? "???" : quest.title()), List.of(), List.of(), null, quest));
        categories.add(new Category("quests", Component.translatable(KEY + "category.quests"), null, null, List.copyOf(places)));
        // The collection: per quest the quest items the player collected on it, as slots like loot.
        List<Place> collection = new ArrayList<>();
        for (Quest quest : quests) {
            if (quest.collected().isEmpty()) continue;
            List<Fish> items = quest.collected().stream().map(stack -> new Fish("caught", stack, 0, List.of())).toList();
            collection.add(new Place(Component.literal(quest.secret() ? "???" : quest.title()), items,
                    List.of(new Group(Component.translatable(KEY + "collected"), 0, items)), null, null));
        }
        if (!collection.isEmpty())
            categories.add(new Category("collection", Component.translatable(KEY + "category.collection"), null, null,
                    List.copyOf(collection)));
        List<Place> reputation = new ArrayList<>();
        if (root.has("reputation")) for (JsonElement element : root.getAsJsonArray("reputation")) {
            JsonObject entry = element.getAsJsonObject();
            Rep rep = new Rep(entry.get("name").getAsString(), entry.get("value").getAsLong(), entry.get("max").getAsLong());
            reputation.add(new Place(Component.literal(rep.name()), List.of(), List.of(), null, null, rep));
        }
        reputation.sort(java.util.Comparator.comparingLong((Place place) -> -place.rep().value()));
        if (!reputation.isEmpty())
            categories.add(new Category("reputation", Component.translatable(KEY + "category.reputation"), null, null,
                    List.copyOf(reputation)));
        cachedQuests = List.copyOf(categories);
    }

    /** The finds of an active search step (none for other steps). */
    private static List<Find> finds(JsonObject quest) {
        List<Find> finds = new ArrayList<>();
        if (quest.has("finds")) for (JsonElement element : quest.getAsJsonArray("finds")) {
            JsonObject find = element.getAsJsonObject();
            finds.add(new Find(find.get("name").getAsString(), find.get("found").getAsBoolean()));
        }
        return finds;
    }

    /** Item stacks the server sent as JSON (ItemStack's codec); ones that do not decode are left out. */
    private static List<ItemStack> stacks(JsonObject object, String key) {
        List<ItemStack> stacks = new ArrayList<>();
        Minecraft client = Minecraft.getInstance();
        if (!object.has(key) || client.level == null) return stacks;
        var ops = client.level.registryAccess().createSerializationContext(com.mojang.serialization.JsonOps.INSTANCE);
        for (JsonElement element : object.getAsJsonArray(key))
            ItemStack.CODEC.parse(ops, element).result().ifPresent(stacks::add);
        return stacks;
    }

    private static List<String> strings(JsonObject object, String key) {
        List<String> values = new ArrayList<>();
        if (object.has(key)) for (JsonElement element : object.getAsJsonArray(key)) values.add(element.getAsString());
        return values;
    }

    /**
     * Opens the journal; when it is already open (a refresh after selecting), it stays on the same page. {@code openCategory}
     * names a category to open instead (the tracked quest selected in it).
     */
    private static void show(FishingJournalScreen screen, String openCategory) {
        Minecraft client = Minecraft.getInstance();
        if (openCategory != null) {
            for (int index = 0; index < screen.categories.size(); index++) {
                if (!screen.categories.get(index).id().equals(openCategory)) continue;
                screen.category = index;
                List<Place> places = screen.places();
                for (int row = 0; row < places.size(); row++)
                    if (places.get(row).quest() != null && places.get(row).quest().id().equals(trackedQuest)) screen.selected = row;
            }
        } else if (client.gui.screen() instanceof FishingJournalScreen open && open.category >= 0
                && open.category < screen.categories.size()
                && screen.categories.get(open.category).id().equals(open.categories.get(open.category).id())) {
            screen.category = open.category;
            Place was = open.places().isEmpty() ? null : open.places().get(Math.min(open.selected, open.places().size() - 1));
            List<Place> places = screen.places();
            screen.selected = 0;
            for (int index = 0; index < places.size() && was != null; index++)
                if (places.get(index).name().getString().equals(was.name().getString())) screen.selected = index;
            screen.listScroll = Math.min(open.listScroll, Math.max(0, places.size() - 1));
        }
        if (client.gui.screen() instanceof FishingJournalScreen previous) screen.lootScroll = previous.lootScroll;
        client.gui.setScreen(screen);
    }

    private static Fish fish(JsonObject entry) {
        String state = entry.get("state").getAsString();
        ItemStack item = ItemStack.EMPTY;
        if (entry.has("item")) {
            Identifier itemId = Identifier.tryParse(entry.get("item").getAsString());
            if (itemId != null) item = new ItemStack(BuiltInRegistries.ITEM.getValue(itemId));
        }
        List<String> when = new ArrayList<>();
        if (entry.has("when")) for (JsonElement condition : entry.getAsJsonArray("when")) when.add(condition.getAsString());
        when.sort(null);
        return new Fish(state, item, entry.has("level") ? entry.get("level").getAsInt() : 0, when);
    }

    private static Place fishingPlace(JsonObject place) {
        List<Fish> fish = new ArrayList<>();
        for (JsonElement slot : place.getAsJsonArray("fish")) fish.add(fish(slot.getAsJsonObject()));
        Component name = place.has("hidden") && place.get("hidden").getAsBoolean() ? Component.literal("???")
                : placeName(place.get("id").getAsString(), place.get("biome").getAsBoolean());
        return new Place(name, fish, groups(fish), null, null);
    }

    /** Mobs, pockets and events: the server already grouped the loot. */
    private static Place place(JsonObject place) {
        List<Fish> all = new ArrayList<>();
        List<Group> groups = new ArrayList<>();
        for (JsonElement element : place.getAsJsonArray("groups")) {
            JsonObject group = element.getAsJsonObject();
            List<Fish> items = new ArrayList<>();
            for (JsonElement slot : group.getAsJsonArray("items")) items.add(fish(slot.getAsJsonObject()));
            all.addAll(items);
            String label = group.get("label").getAsString();
            groups.add(new Group(label.isEmpty() ? Component.translatable(KEY + "drops")
                    : label.equals("Rewards") ? Component.translatable(KEY + "rewards") : Component.literal(label), 0, items));
        }
        Component name = place.has("key") ? Component.translatableWithFallback(place.get("key").getAsString(),
                place.get("name").getAsString()) : Component.literal(place.get("name").getAsString());
        return new Place(name, all, groups, null, null);
    }

    /** A mount or pet. */
    private static Place collectible(JsonObject entry) {
        boolean unlocked = entry.get("unlocked").getAsBoolean();
        if (!unlocked) return new Place(Component.literal("???"), List.of(), List.of(),
                new Collectible(false, "", "", 0, "", false, List.of()), null);
        List<String> stats = new ArrayList<>();
        for (JsonElement stat : entry.getAsJsonArray("stats")) stats.add(stat.getAsString());
        int color = entry.get("color").getAsInt();
        return new Place(Component.literal(entry.get("name").getAsString()).withColor(color), List.of(), List.of(),
                new Collectible(true, entry.get("id").getAsString(), entry.get("rarity").getAsString(), color,
                        entry.get("entity").getAsString(), entry.get("selected").getAsBoolean(), stats), null);
    }

    /** Groups fish by their exact set of conditions; no conditions first, then fewer restrictions first. */
    private static List<Group> groups(List<Fish> fish) {
        Map<String, List<Fish>> byKey = new java.util.LinkedHashMap<>();
        for (Fish entry : fish) byKey.computeIfAbsent(String.join(";", entry.when()), ignored -> new ArrayList<>()).add(entry);
        List<Group> groups = new ArrayList<>();
        byKey.forEach((key, members) -> {
            List<Component> parts = new ArrayList<>();
            int restrictions = Integer.MAX_VALUE;
            for (String condition : key.isEmpty() ? List.of("any|any|") : List.of(key.split(";"))) {
                String[] split = (condition + "||").split("\\|", -1);
                List<String> words = new ArrayList<>();
                if (!split[1].equals("any") && !split[1].isEmpty()) words.add(split[1]);
                if (!split[0].equals("any") && !split[0].isEmpty()) words.add(split[0]);
                restrictions = Math.min(restrictions, words.size() + (split[2].isEmpty() ? 0 : 1));
                Component part = null;
                for (String word : words) {
                    Component piece = Component.translatable(KEY + "when." + word);
                    part = part == null ? piece : Component.empty().append(part).append(" · ").append(piece);
                }
                if (!split[2].isEmpty()) {
                    Identifier liquid = Identifier.tryParse(split[2]);
                    Component piece = Component.translatable(KEY + "when.in",
                            Component.literal(liquid == null ? split[2] : pretty(liquid.getPath())));
                    part = part == null ? piece : Component.empty().append(part).append(" · ").append(piece);
                }
                parts.add(part == null ? Component.translatable(KEY + "when.always") : part);
            }
            Component label = parts.getFirst();
            for (int index = 1; index < parts.size(); index++)
                label = Component.translatable(KEY + "when.or", label, parts.get(index));
            groups.add(new Group(label, restrictions, members));
        });
        groups.sort(java.util.Comparator.comparingInt(Group::restrictions));
        return groups;
    }

    /** Biomes use their game name; pockets get a readable version of their ID. */
    private static Component placeName(String id, boolean biome) {
        Identifier location = Identifier.tryParse(id);
        String readable = location == null ? id : pretty(location.getPath());
        if (location != null && biome)
            return Component.translatableWithFallback("biome." + location.getNamespace() + "." + location.getPath(), readable);
        return Component.literal(readable);
    }

    private static String pretty(String path) {
        StringBuilder out = new StringBuilder();
        for (String word : path.replace('/', ' ').replace('_', ' ').split(" ")) {
            if (word.isEmpty()) continue;
            if (!out.isEmpty()) out.append(' ');
            out.append(word.substring(0, 1).toUpperCase(Locale.ROOT)).append(word.substring(1));
        }
        return out.toString();
    }

    @Override
    protected void init() {
        left = (width - WIDTH) / 2;
        top = (height - HEIGHT) / 2;
    }

    @Override
    public boolean isPauseScreen() { return false; }

    private int visibleRows() { return (HEIGHT - 44) / ROW; }

    private List<Place> places() { return category < 0 ? List.of() : categories.get(category).places(); }

    /** The category list's rows: a section heading (-1 quests, -2 loot, -3 collectibles) or a category index, with its y offset. */
    private List<int[]> categoryRows() {
        List<int[]> rows = new ArrayList<>();
        int y = 0;
        int section = -1;
        for (int index = 0; index < categories.size(); index++) {
            int current = categories.get(index).section();
            if (section != current) {
                rows.add(new int[] {-1 - current, y});
                y += SECTION_ROW;
                section = current;
            }
            rows.add(new int[] {index, y});
            y += CATEGORY_ROW;
        }
        return rows;
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        super.extractRenderState(graphics, mouseX, mouseY, delta);
        // Cover, then two pages with a spine in the middle.
        graphics.fill(left - 6, top - 6, left + WIDTH + 6, top + HEIGHT + 6, COVER_DARK);
        graphics.fill(left - 4, top - 4, left + WIDTH + 4, top + HEIGHT + 4, COVER);
        int spine = left + WIDTH / 2;
        graphics.fill(left, top, spine - 2, top + HEIGHT, PAPER);
        graphics.fill(spine + 2, top, left + WIDTH, top + HEIGHT, PAPER);
        graphics.fill(spine - 2, top, spine + 2, top + HEIGHT, PAPER_SHADE);
        graphics.fill(spine - 1, top, spine, top + HEIGHT, 0x40000000);

        int pageX = left + 8, rightX = spine + 10;
        if (category < 0) {
            drawCategories(graphics, pageX, mouseX, mouseY);
            graphics.text(font, Component.translatable(KEY + "choose_category"), rightX, top + 8, INK_SOFT, false);
            return;
        }
        Category open = categories.get(category);
        boolean backHovered = mouseX >= pageX - 2 && mouseX < pageX + PAGE - 14 && mouseY >= top + 6 && mouseY < top + 18;
        graphics.text(font, Component.literal("< ").append(open.name()), pageX, top + 8, backHovered ? ACCENT : INK, false);
        graphics.fill(pageX, top + 19, pageX + PAGE - 16, top + 20, INK_SOFT);
        List<Place> places = open.places();
        int rows = visibleRows();
        for (int row = 0; row < rows && listScroll + row < places.size(); row++) {
            int index = listScroll + row;
            Place place = places.get(index);
            int y = top + 26 + row * ROW;
            boolean hovered = mouseX >= pageX - 2 && mouseX < pageX + PAGE - 14 && mouseY >= y - 2 && mouseY < y + ROW - 2;
            if (index == selected) graphics.fill(pageX - 2, y - 2, pageX + PAGE - 14, y + ROW - 2, 0x402C7F89);
            else if (hovered) graphics.fill(pageX - 2, y - 2, pageX + PAGE - 14, y + ROW - 2, 0x20000000);
            String count = place.quest() != null ? questMark(place.quest()) : place.rep() != null ? String.valueOf(place.rep().value())
                    : place.collectible() != null ? place.collectible().selected() ? "✔" : ""
                    : categories.get(category).id().equals("collection") ? String.valueOf(place.items().size())
                    : place.found() + "/" + place.items().size();
            int countWidth = font.width(count);
            String name = font.plainSubstrByWidth(place.name().getString(), PAGE - 26 - countWidth);
            int color = place.collectible() != null && place.collectible().unlocked() ? 0xFF000000 | darker(place.collectible().color())
                    : index == selected ? ACCENT : place.quest() != null ? questColor(place.quest()) : INK;
            graphics.text(font, Component.literal(name), pageX, y, color, false);
            graphics.text(font, Component.literal(count), pageX + PAGE - 18 - countWidth, y, INK_SOFT, false);
        }
        if (places.size() > rows) {
            int trackTop = top + 24, trackHeight = rows * ROW;
            int thumb = Math.max(10, trackHeight * rows / places.size());
            int thumbY = trackTop + (trackHeight - thumb) * listScroll / Math.max(1, places.size() - rows);
            graphics.fill(spine - 8, trackTop, spine - 6, trackTop + trackHeight, 0x30000000);
            graphics.fill(spine - 8, thumbY, spine - 6, thumbY + thumb, INK_SOFT);
        }

        if (open.id().equals("fishing"))
            graphics.text(font, Component.translatable(KEY + "level", level), rightX, top + HEIGHT - 14, INK_SOFT, false);
        if (places.isEmpty()) {
            if (open.quests()) graphics.text(font, Component.translatable(KEY + "quest.none"), pageX, top + 26, INK_SOFT, false);
            return;
        }
        Place place = places.get(selected);
        if (place.quest() != null) {
            drawQuest(graphics, place.quest(), rightX, mouseX, mouseY);
            return;
        }
        if (place.rep() != null) {
            drawReputation(graphics, place.rep(), rightX);
            return;
        }
        if (place.collectible() != null) {
            drawCollectible(graphics, open, place, rightX, mouseX, mouseY);
            return;
        }
        graphics.text(font, Component.literal(font.plainSubstrByWidth(place.name().getString(), PAGE - 20)), rightX,
                top + 8, INK, false);
        graphics.fill(rightX, top + 19, rightX + PAGE - 20, top + 20, INK_SOFT);
        Fish hovered = null;
        int areaTop = top + 24, areaBottom = top + HEIGHT - 18;
        int y = areaTop - lootScroll;
        for (Group group : place.groups()) {
            if (y >= areaTop && y + HEADER <= areaBottom)
                graphics.text(font, Component.literal(font.plainSubstrByWidth(group.label().getString(), PAGE - 20)),
                        rightX, y + 1, ACCENT, false);
            y += HEADER;
            for (int index = 0; index < group.fish().size(); index++) {
                int x = rightX + (index % COLUMNS) * SLOT, slotY = y + (index / COLUMNS) * SLOT;
                if (slotY < areaTop || slotY + SLOT - 2 > areaBottom) continue;
                Fish fish = group.fish().get(index);
                graphics.fill(x, slotY, x + SLOT - 2, slotY + SLOT - 2, PAPER_SHADE);
                graphics.outline(x, slotY, SLOT - 2, SLOT - 2, 0x60000000);
                if (fish.state().equals("caught") && !fish.item().isEmpty()) graphics.item(fish.item(), x + 2, slotY + 2);
                else graphics.blit(RenderPipelines.GUI_TEXTURED, fish.state().equals("locked") ? open.locked() : open.unknown(),
                        x + 2, slotY + 2, 0, 0, 16, 16, 16, 16, 16, 16);
                if (mouseX >= x && mouseX < x + SLOT - 2 && mouseY >= slotY && mouseY < slotY + SLOT - 2) hovered = fish;
            }
            y += ((group.fish().size() + COLUMNS - 1) / COLUMNS) * SLOT + 2;
        }
        if (lootHeight(place) > areaBottom - areaTop) {
            int trackHeight = areaBottom - areaTop, content = lootHeight(place);
            int thumb = Math.max(10, trackHeight * trackHeight / content);
            int thumbY = areaTop + (trackHeight - thumb) * lootScroll / Math.max(1, content - trackHeight);
            graphics.fill(left + WIDTH - 6, areaTop, left + WIDTH - 4, areaBottom, 0x30000000);
            graphics.fill(left + WIDTH - 6, thumbY, left + WIDTH - 4, thumbY + thumb, INK_SOFT);
        }
        if (hovered != null) graphics.setComponentTooltipForNextFrame(font, tooltip(hovered, open), mouseX, mouseY);
    }

    /** An NPC's reputation: the value and a bar up to its maximum. */
    private void drawReputation(GuiGraphicsExtractor graphics, Rep rep, int rightX) {
        graphics.text(font, Component.literal(font.plainSubstrByWidth(rep.name(), PAGE - 20)), rightX, top + 8, INK, false);
        graphics.fill(rightX, top + 19, rightX + PAGE - 20, top + 20, INK_SOFT);
        graphics.text(font, Component.translatable(KEY + "reputation.value", rep.value(), rep.max()), rightX, top + 26, INK, false);
        int barWidth = PAGE - 20, filled = (int) (barWidth * Math.max(0, Math.min(1, rep.value() / (double) Math.max(1, rep.max()))));
        graphics.fill(rightX, top + 40, rightX + barWidth, top + 46, PAPER_SHADE);
        graphics.fill(rightX, top + 40, rightX + filled, top + 46, ACCENT);
        graphics.outline(rightX, top + 40, barWidth, 6, 0x60000000);
        int y = top + 54;
        for (var line : font.split(Component.translatable(KEY + "reputation.hint"), PAGE - 22)) {
            graphics.text(font, line, rightX, y, INK_SOFT, false);
            y += 10;
        }
    }

    /** Rarity colours are made for dark backgrounds; on paper they are drawn a little darker. */
    private static int darker(int rgb) {
        int r = (rgb >> 16 & 0xFF) * 7 / 10, g = (rgb >> 8 & 0xFF) * 7 / 10, b = (rgb & 0xFF) * 7 / 10;
        return r << 16 | g << 8 | b;
    }

    /** The button on a collectible page: x, y, width and height. */
    private int[] selectButton() { return new int[] {left + WIDTH / 2 + 10, top + HEIGHT - 26, PAGE - 20, 16}; }

    private void drawCollectible(GuiGraphicsExtractor graphics, Category open, Place place, int rightX, int mouseX, int mouseY) {
        Collectible collectible = place.collectible();
        boolean mount = open.id().equals("mounts");
        if (!collectible.unlocked()) {
            graphics.text(font, Component.literal("???"), rightX, top + 8, INK, false);
            graphics.fill(rightX, top + 19, rightX + PAGE - 20, top + 20, INK_SOFT);
            graphics.pose().pushMatrix();
            graphics.pose().translate(rightX + (PAGE - 20) / 2.0F - 24, top + 50);
            graphics.pose().scale(3.0F, 3.0F);
            graphics.blit(RenderPipelines.GUI_TEXTURED, open.unknown(), 0, 0, 0, 0, 16, 16, 16, 16, 16, 16);
            graphics.pose().popMatrix();
            graphics.centeredText(font, Component.translatable(KEY + "not_unlocked"), rightX + (PAGE - 20) / 2, top + 110, INK_SOFT);
            return;
        }
        graphics.text(font, Component.literal(font.plainSubstrByWidth(place.name().getString(), PAGE - 20))
                .withColor(darker(collectible.color())), rightX, top + 8, INK, false);
        graphics.fill(rightX, top + 19, rightX + PAGE - 20, top + 20, INK_SOFT);
        graphics.text(font, Component.literal(collectible.rarity()).withColor(darker(collectible.color())), rightX, top + 23, INK, false);
        // The mount or pet itself, turning towards the mouse; a little lower, as models such as antlers reach above the hitbox.
        int boxTop = top + 34, boxBottom = top + 34 + 70;
        graphics.fill(rightX, boxTop, rightX + PAGE - 20, boxBottom, PAPER_SHADE);
        LivingEntity preview = preview(collectible.entity());
        if (preview != null) {
            float size = Math.max(preview.getBbHeight(), preview.getBbWidth());
            int scale = (int) Math.max(8, Math.min(60, 40 / Math.max(0.4F, size)));
            InventoryScreen.extractEntityInInventoryFollowsMouse(graphics, rightX, boxTop, rightX + PAGE - 20, boxBottom,
                    scale, 0.15F * preview.getBbHeight(), mouseX, mouseY, preview);
        }
        int y = boxBottom + 5;
        for (String stat : collectible.stats()) {
            String[] parts = stat.split("\\|", 2);
            graphics.text(font, Component.literal(parts[0]), rightX, y, INK_SOFT, false);
            String value = parts.length > 1 ? parts[1] : "";
            graphics.text(font, Component.literal(value), rightX + PAGE - 20 - font.width(value), y, INK, false);
            y += 10;
        }
        int[] button = selectButton();
        boolean hovered = mouseX >= button[0] && mouseX < button[0] + button[2] && mouseY >= button[1] && mouseY < button[1] + button[3];
        boolean active = !(mount && collectible.selected());
        graphics.fill(button[0], button[1], button[0] + button[2], button[1] + button[3],
                !active ? 0xFF9AA8A0 : hovered ? 0xFF3A97A2 : ACCENT);
        graphics.outline(button[0], button[1], button[2], button[3], COVER_DARK);
        String label = collectible.selected() ? mount ? "selected" : "put_away" : "select";
        graphics.centeredText(font, Component.translatable(KEY + label), button[0] + button[2] / 2, button[1] + 4, 0xFFFFFFFF);
        if (mount && collectible.selected())
            graphics.text(font, Component.translatable(KEY + "ride_hint", CollectiblesClient.keyName()), rightX,
                    button[1] - 11, INK_SOFT, false);
    }

    private static LivingEntity preview(String entity) {
        Minecraft client = Minecraft.getInstance();
        if (client.level == null) return null;
        return PREVIEWS.computeIfAbsent(entity, id -> {
            var type = BuiltInRegistries.ENTITY_TYPE.getOptional(Identifier.tryParse(id)).orElse(null);
            if (type == null || !(type.create(client.level, EntitySpawnReason.LOAD) instanceof LivingEntity living)) return null;
            // Rendering needs an entity ID; a negative one never clashes with real entities.
            living.setId(-2000 - PREVIEWS.size());
            return living;
        });
    }

    /** The category list: section headings, then each category's symbol, name and how much of it the player has. */
    private void drawCategories(GuiGraphicsExtractor graphics, int pageX, int mouseX, int mouseY) {
        graphics.text(font, Component.translatable(KEY + "categories"), pageX, top + 8, INK, false);
        graphics.fill(pageX, top + 19, pageX + PAGE - 16, top + 20, INK_SOFT);
        if (categories.isEmpty()) graphics.text(font, Component.translatable(KEY + "empty"), pageX, top + 26, INK_SOFT, false);
        for (int[] row : categoryRows()) {
            int y = top + 24 + row[1];
            if (row[0] < 0) {
                graphics.text(font, Component.translatable(KEY + (row[0] == -1 ? "section.completions"
                        : row[0] == -2 ? "section.loot" : "section.collectibles")), pageX, y + 3, ACCENT, false);
                continue;
            }
            Category entry = categories.get(row[0]);
            if (mouseX >= pageX - 2 && mouseX < pageX + PAGE - 14 && mouseY >= y && mouseY < y + CATEGORY_ROW)
                graphics.fill(pageX - 2, y, pageX + PAGE - 14, y + CATEGORY_ROW, 0x20000000);
            if (entry.unknown() != null)
                graphics.blit(RenderPipelines.GUI_TEXTURED, entry.unknown(), pageX + 4, y + 1, 0, 0, 16, 16, 16, 16, 16, 16);
            else graphics.centeredText(font, Component.literal(questGlyph(entry.id())), pageX + 12, y + 5, ACCENT);
            graphics.text(font, Component.literal(font.plainSubstrByWidth(entry.name().getString(), PAGE - 60)), pageX + 24, y + 5, INK, false);
            String count = entry.quests() ? entry.found() + "/" + entry.total()
                    : entry.id().equals("reputation") ? String.valueOf(entry.places().size())
                    : entry.id().equals("collection") ? String.valueOf(entry.found()) : entry.found() + "/" + entry.total();
            graphics.text(font, Component.literal(count), pageX + PAGE - 18 - font.width(count), y + 5, INK_SOFT, false);
        }
    }

    private static String questGlyph(String category) {
        return category.equals("reputation") ? "♥" : category.equals("collection") ? "❖" : "!";
    }

    private static String questMark(Quest quest) {
        return switch (quest.status()) {
            case "active" -> quest.id().equals(trackedQuest) ? "»»" : "»";
            case "available" -> quest.daily() ? "☀" : quest.clan() ? "⚑" : "!";
            case "failed" -> "✖";
            case "done" -> "✔";
            default -> "?";
        };
    }

    private static int questColor(Quest quest) {
        return switch (quest.status()) {
            case "active" -> INK;
            case "available" -> 0xFF2E6B2E;
            case "failed" -> 0xFF9A3030;
            default -> 0xFFA89878;
        };
    }

    /**
     * The quest page's buttons: track and guide while active, guide to where it starts while it is not started (quests
     * start at NPCs, places and dungeons, never in the journal), and the auto guide switch.
     */
    private int[][] questButtons(Quest quest) {
        int x = left + WIDTH / 2 + 10, width = PAGE - 20, half = (width - 4) / 2, y = top + HEIGHT - 24;
        int[] track = quest.active() ? new int[] {x, y, half, 16} : null;
        int[] guide = quest.active() ? new int[] {x + half + 4, y, half, 16}
                : quest.guide() && !quest.status().equals("done") ? new int[] {x, y, width, 16} : null;
        int[] auto = new int[] {x, y - 14, width, 11};
        return new int[][] {track, guide, auto};
    }

    /** The lines of a quest page (wrapped), each with its colour. */
    private List<Map.Entry<net.minecraft.util.FormattedCharSequence, Integer>> questLines(Quest quest) {
        List<Map.Entry<net.minecraft.util.FormattedCharSequence, Integer>> lines = new ArrayList<>();
        int width = PAGE - 22;
        java.util.function.BiConsumer<Component, Integer> add = (text, color) -> {
            for (var line : font.split(text, width)) lines.add(Map.entry(line, color));
        };
        String status = switch (quest.status()) {
            case "active" -> "quest.status.active";
            case "available" -> "quest.status.available";
            case "failed" -> "quest.status.failed";
            case "done" -> "quest.status.done";
            default -> "quest.status.locked";
        };
        add.accept(Component.translatable(KEY + status).append(quest.chain().isEmpty() ? Component.empty()
                : Component.literal(" · " + quest.chain())), ACCENT);
        if (quest.daily()) add.accept(Component.translatable(KEY + "quest.daily"), INK_SOFT);
        if (quest.clan()) add.accept(Component.translatable(KEY + "quest.clan"), INK_SOFT);
        if (quest.secret()) add.accept(Component.translatable(KEY + "quest.secret"), INK_SOFT);
        if (!quest.description().isBlank()) add.accept(Component.literal(quest.description()), INK_SOFT);
        // Only the steps of the path the player took.
        if (quest.active() || quest.status().equals("done"))
            for (String done : quest.doneSteps()) add.accept(Component.literal("✔ " + done), INK_SOFT);
        if (quest.active()) {
            String progress = quest.count() > 1 ? " (" + quest.progress() + "/" + quest.count() + ")" : "";
            add.accept(Component.literal("» " + quest.step() + progress), INK);
            // A search step: what to find, found ones ticked.
            for (Find find : quest.finds())
                add.accept(Component.literal((find.found() ? "   ✔ " : "   · ") + find.name()), find.found() ? INK_SOFT : INK);
            add.accept(Component.translatable(KEY + "quest.step", quest.number()), INK_SOFT);
        }
        if (!quest.outcome().isBlank()) add.accept(Component.literal(quest.outcome()).withStyle(net.minecraft.ChatFormatting.ITALIC), INK);
        String where = quest.start().isBlank() ? quest.giver() : quest.start();
        if (!quest.active() && !where.isBlank() && !quest.status().equals("done"))
            add.accept(Component.translatable(KEY + "quest.giver", where), INK);
        if (quest.status().equals("done") && quest.repeatable() && !quest.daily())
            add.accept(Component.translatable(KEY + "quest.repeatable", quest.completions()), INK_SOFT);
        if (!quest.rewards().isEmpty()) {
            add.accept(Component.translatable(KEY + "rewards"), ACCENT);
            for (String reward : quest.rewards()) add.accept(Component.literal("+ " + reward), INK);
        }
        return lines;
    }

    private void drawQuest(GuiGraphicsExtractor graphics, Quest quest, int rightX, int mouseX, int mouseY) {
        graphics.text(font, Component.literal(font.plainSubstrByWidth(quest.secret() ? "???" : quest.title(), PAGE - 20)), rightX,
                top + 8, INK, false);
        graphics.fill(rightX, top + 19, rightX + PAGE - 20, top + 20, INK_SOFT);
        int areaTop = top + 24, areaBottom = top + HEIGHT - 42;
        int y = areaTop - lootScroll;
        List<Map.Entry<net.minecraft.util.FormattedCharSequence, Integer>> lines = questLines(quest);
        for (var line : lines) {
            if (y >= areaTop && y + 9 <= areaBottom) graphics.text(font, line.getKey(), rightX, y, line.getValue(), false);
            y += 10;
        }
        if (showsCollected(quest)) {
            if (y + 2 >= areaTop && y + 11 <= areaBottom)
                graphics.text(font, Component.translatable(KEY + "collected"), rightX, y + 2, ACCENT, false);
            ItemStack hovered = null;
            for (int index = 0; index < quest.collected().size(); index++) {
                int[] slot = collectedSlot(quest, index);
                if (slot[1] < areaTop || slot[1] + SLOT - 2 > areaBottom) continue;
                graphics.fill(slot[0], slot[1], slot[0] + SLOT - 2, slot[1] + SLOT - 2, PAPER_SHADE);
                graphics.outline(slot[0], slot[1], SLOT - 2, SLOT - 2, 0x60000000);
                graphics.item(quest.collected().get(index), slot[0] + 2, slot[1] + 2);
                if (mouseX >= slot[0] && mouseX < slot[0] + SLOT - 2 && mouseY >= slot[1] && mouseY < slot[1] + SLOT - 2)
                    hovered = quest.collected().get(index);
            }
            if (hovered != null)
                graphics.setComponentTooltipForNextFrame(font, Screen.getTooltipFromItem(Minecraft.getInstance(), hovered), mouseX, mouseY);
        }
        int[][] buttons = questButtons(quest);
        boolean tracked = quest.id().equals(trackedQuest);
        if (buttons[0] != null) questButton(graphics, buttons[0], KEY + (tracked ? "quest.tracked" : "quest.track"), !tracked, mouseX, mouseY);
        if (buttons[1] != null) questButton(graphics, buttons[1], KEY + (quest.active() ? "quest.guide" : "quest.guide_start"),
                quest.guide(), mouseX, mouseY);
        int[] auto = buttons[2];
        boolean autoHovered = mouseX >= auto[0] && mouseX < auto[0] + auto[2] && mouseY >= auto[1] && mouseY < auto[1] + auto[3];
        graphics.text(font, Component.translatable(KEY + (autoGuide ? "quest.auto_on" : "quest.auto_off")), auto[0], auto[1] + 1,
                autoHovered ? ACCENT : INK_SOFT, false);
    }

    /** Completed quests show the quest items collected on them under their text. */
    private static boolean showsCollected(Quest quest) { return quest.status().equals("done") && !quest.collected().isEmpty(); }

    /** Height of the collected items under a quest's text: the heading and the rows of slots. */
    private static int collectedHeight(Quest quest) {
        return showsCollected(quest) ? 14 + ((quest.collected().size() + COLUMNS - 1) / COLUMNS) * SLOT : 0;
    }

    /** Where a collected item's slot is on a quest page (x, y), as drawn. */
    private int[] collectedSlot(Quest quest, int index) {
        int rightX = left + WIDTH / 2 + 10;
        int y = top + 24 - lootScroll + questLines(quest).size() * 10 + 14;
        return new int[] {rightX + (index % COLUMNS) * SLOT, y + (index / COLUMNS) * SLOT};
    }

    /** The collected item under the mouse on a quest page, or -1. */
    private int collectedAt(Quest quest, double mouseX, double mouseY) {
        if (!showsCollected(quest)) return -1;
        int areaTop = top + 24, areaBottom = top + HEIGHT - 42;
        for (int index = 0; index < quest.collected().size(); index++) {
            int[] slot = collectedSlot(quest, index);
            if (slot[1] < areaTop || slot[1] + SLOT - 2 > areaBottom) continue;
            if (mouseX >= slot[0] && mouseX < slot[0] + SLOT - 2 && mouseY >= slot[1] && mouseY < slot[1] + SLOT - 2) return index;
        }
        return -1;
    }

    private void questButton(GuiGraphicsExtractor graphics, int[] button, String key, boolean active, int mouseX, int mouseY) {
        boolean hovered = mouseX >= button[0] && mouseX < button[0] + button[2] && mouseY >= button[1] && mouseY < button[1] + button[3];
        graphics.fill(button[0], button[1], button[0] + button[2], button[1] + button[3],
                !active ? 0xFF9AA8A0 : hovered ? 0xFF3A97A2 : ACCENT);
        graphics.outline(button[0], button[1], button[2], button[3], COVER_DARK);
        graphics.centeredText(font, Component.translatable(key), button[0] + button[2] / 2, button[1] + 4, 0xFFFFFFFF);
    }

    private static boolean inside(int[] box, double x, double y) {
        return box != null && x >= box[0] && x < box[0] + box[2] && y >= box[1] && y < box[1] + box[3];
    }

    private static int lootHeight(Place place) {
        int height = 0;
        for (Group group : place.groups()) height += HEADER + ((group.fish().size() + COLUMNS - 1) / COLUMNS) * SLOT + 2;
        return height;
    }

    private List<Component> tooltip(Fish fish, Category open) {
        if (open.id().equals("collection")) return Screen.getTooltipFromItem(Minecraft.getInstance(), fish.item());
        return switch (fish.state()) {
            case "caught" -> List.of(fish.item().getHoverName());
            case "locked" -> List.of(Component.literal("???"),
                    Component.translatable(KEY + "locked", fish.level()).withColor(0xFFB04040));
            default -> List.of(Component.literal("???"), Component.translatable(open.id().equals("fishing")
                    ? KEY + "unknown" : KEY + "not_found").withColor(0xFF909090));
        };
    }

    /** The item of a loot page slot under the mouse (the same layout as drawn), or null. */
    private Fish lootAt(Place place, double mouseX, double mouseY) {
        int rightX = left + WIDTH / 2 + 10, areaTop = top + 24, areaBottom = top + HEIGHT - 18;
        int y = areaTop - lootScroll;
        for (Group group : place.groups()) {
            y += HEADER;
            for (int index = 0; index < group.fish().size(); index++) {
                int x = rightX + (index % COLUMNS) * SLOT, slotY = y + (index / COLUMNS) * SLOT;
                if (slotY < areaTop || slotY + SLOT - 2 > areaBottom) continue;
                if (mouseX >= x && mouseX < x + SLOT - 2 && mouseY >= slotY && mouseY < slotY + SLOT - 2) return group.fish().get(index);
            }
            y += ((group.fish().size() + COLUMNS - 1) / COLUMNS) * SLOT + 2;
        }
        return null;
    }

    /** Opens a written or writable book to read (back to the journal when closed); false for other items. */
    private boolean read(ItemStack stack) {
        if (stack == null || (!stack.has(net.minecraft.core.component.DataComponents.WRITTEN_BOOK_CONTENT)
                && !stack.has(net.minecraft.core.component.DataComponents.WRITABLE_BOOK_CONTENT))) return false;
        FishingJournalScreen journal = this;
        Minecraft client = Minecraft.getInstance();
        client.getSoundManager().play(net.minecraft.client.resources.sounds.SimpleSoundInstance
                .forUI(net.minecraft.sounds.SoundEvents.BOOK_PAGE_TURN, 1.0F));
        client.gui.setScreen(new net.minecraft.client.gui.screens.inventory.BookViewScreen(
                net.minecraft.client.gui.screens.inventory.BookViewScreen.BookAccess.fromItem(stack)) {
            @Override
            public void onClose() { Minecraft.getInstance().gui.setScreen(journal); }
        });
        return true;
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        if (event.button() == 0 && category >= 0 && !places().isEmpty()) {
            Place open = places().get(selected);
            if (categories.get(category).id().equals("collection")) {
                Fish fish = lootAt(open, event.x(), event.y());
                if (fish != null && read(fish.item())) return true;
            } else if (open.quest() != null) {
                int index = collectedAt(open.quest(), event.x(), event.y());
                if (index >= 0 && read(open.quest().collected().get(index))) return true;
            }
        }
        if (event.button() == 0) {
            int pageX = left + 8;
            boolean onList = event.x() >= pageX - 2 && event.x() < pageX + PAGE - 14;
            if (category < 0) {
                for (int[] row : categoryRows()) {
                    int y = top + 24 + row[1];
                    if (row[0] >= 0 && onList && event.y() >= y && event.y() < y + CATEGORY_ROW) {
                        category = row[0];
                        selected = 0;
                        listScroll = 0;
                        lootScroll = 0;
                        return true;
                    }
                }
            } else {
                if (onList && event.y() >= top + 6 && event.y() < top + 18) {
                    category = -1;
                    return true;
                }
                int rows = visibleRows();
                List<Place> places = places();
                for (int row = 0; row < rows && listScroll + row < places.size() && onList; row++) {
                    int y = top + 26 + row * ROW;
                    if (event.y() >= y - 2 && event.y() < y + ROW - 2) {
                        selected = listScroll + row;
                        lootScroll = 0;
                        Quest quest = places.get(selected).quest();
                        // Picking an active quest makes it the tracked one (the tracker and the guide follow it).
                        if (quest != null && quest.active() && !quest.id().equals(trackedQuest)) questAction("track", quest.id());
                        return true;
                    }
                }
                if (!places.isEmpty() && places.get(selected).quest() != null) {
                    Quest quest = places.get(selected).quest();
                    int[][] buttons = questButtons(quest);
                    String action = null;
                    if (inside(buttons[0], event.x(), event.y()) && !quest.id().equals(trackedQuest)) action = "track";
                    else if (inside(buttons[1], event.x(), event.y()) && quest.guide()) action = "guide";
                    else if (inside(buttons[2], event.x(), event.y())) {
                        questAction("autoguide", autoGuide ? "off" : "on");
                        return true;
                    }
                    if (action != null) {
                        questAction(action, quest.id());
                        Minecraft.getInstance().getSoundManager().play(net.minecraft.client.resources.sounds.SimpleSoundInstance
                                .forUI(net.minecraft.sounds.SoundEvents.UI_BUTTON_CLICK, 1.0F));
                        return true;
                    }
                }
                if (!places.isEmpty() && places.get(selected).collectible() != null && places.get(selected).collectible().unlocked()) {
                    Collectible collectible = places.get(selected).collectible();
                    boolean mount = categories.get(category).id().equals("mounts");
                    int[] button = selectButton();
                    if (event.x() >= button[0] && event.x() < button[0] + button[2] && event.y() >= button[1]
                            && event.y() < button[1] + button[3] && !(mount && collectible.selected())) {
                        CollectiblesClient.send(mount ? "select_mount" : "select_pet", collectible.selected() ? "" : collectible.id());
                        Minecraft.getInstance().getSoundManager().play(net.minecraft.client.resources.sounds.SimpleSoundInstance
                                .forUI(net.minecraft.sounds.SoundEvents.UI_BUTTON_CLICK, 1.0F));
                        return true;
                    }
                }
            }
        }
        return super.mouseClicked(event, doubleClick);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double horizontalAmount, double verticalAmount) {
        List<Place> places = places();
        if (mouseX < left + WIDTH / 2.0) {
            listScroll = Math.max(0, Math.min(places.size() - visibleRows(), listScroll - (int) Math.signum(verticalAmount)));
            return true;
        }
        if (!places.isEmpty() && places.get(selected).quest() != null) {
            int visible = HEIGHT - 66;
            Quest quest = places.get(selected).quest();
            int max = Math.max(0, questLines(quest).size() * 10 + collectedHeight(quest) - visible);
            lootScroll = Math.max(0, Math.min(max, lootScroll - (int) Math.signum(verticalAmount) * 10));
            return true;
        }
        if (!places.isEmpty()) {
            int visible = HEIGHT - 42;
            int max = Math.max(0, lootHeight(places.get(selected)) - visible);
            lootScroll = Math.max(0, Math.min(max, lootScroll - (int) Math.signum(verticalAmount) * SLOT));
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, horizontalAmount, verticalAmount);
    }
}
