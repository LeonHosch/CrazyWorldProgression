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
 * started yet: to where it starts; quests never start in the journal). J and /quests open
 * it on the quests. Reputation lists the NPCs the player has reputation with. Titles (under Collectibles) lists the
 * player's unlocked achievement titles; the right page equips one (the server validates every choice).
 * <p>
 * The loot part: The left page first lists the categories in sections: Completions (dungeons, raids), Loot (fishing,
 * mobs, events) and Collectibles (mounts, pets), each with its symbol. Picking one lists its entries like a
 * legend, with a back arrow to the categories. For loot, the right page shows the selected entry's loot in groups:
 * items the player has got show as themselves, others as the category's grey symbol, and fish the player's fishing
 * level is too low for as a black one. For collectibles it shows the mount or pet (turning with the mouse), its rarity
 * and stats, and a button to select it. Everything shown comes from the server, which never names an item, entry,
 * mount or pet the player has not got.
 */
final class FishingJournalScreen extends MenuScreen {
    private static final String KEY = "screen.crazy-world-progression.fishing_journal.";
    private static final String TITLES_KEY = "screen.crazy-world-progression.titles.";
    /** The window (the menu's standard size) and the width of one page; set in init. */
    private int WIDTH = 300, HEIGHT = 196, PAGE = 142;
    private static final int SLOT = 22, HEAD_H = 14, ENTRY_H = 18;
    /** Loot slots per row on the right page; set in init. */
    private int COLUMNS = 6;
    /** Layout (set in init): top of the content below the sub-tabs, the list, the rule between the pages, the right page. */
    private int ctop, listX, listWidth, spine, rightX;
    /** True: the quest book (quests only). False: the collection (everything else, quests as progress). */
    private final boolean questBook;
    /** The collection's sub-tab: quests (progress), reputation, loot, collection or titles. */
    private String tab = "";
    /** Whether the quest list shows its completed quests. */
    private static boolean doneOpen;
    /** Which book the next quest list that opens the journal is for; the quest to select there (or ""). */
    private static boolean pendingQuestBook = true;
    private static String focusQuest = "";
    private static net.minecraft.client.KeyMapping collectionKey;
    private static final List<String> TABS = List.of("quests", "reputation", "loot", "collection", "titles");
    /** The colours of the current {@link ekuzo.crazyworldprogression.client.style.PanelStyle}, read every frame. */
    private static int PAPER_SHADE, INK, INK_SOFT, ACCENT, OUTLINE, SELECTION, HOVER, TRACK;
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
        int section() { return COMPLETIONS.contains(id) ? 0 : collectibles() || id.equals("titles") ? 2 : 1; }
        /** The order within the completions section. */
        int rank() { return COMPLETIONS.contains(id) ? COMPLETIONS.indexOf(id) : COMPLETIONS.size(); }
        int found() { return places.stream().mapToInt(Place::found).sum(); }
        int total() { return places.stream().mapToInt(Place::total).sum(); }
    }
    /** An entry: loot (items in groups), or a mount or pet ({@code collectible} set). */
    private record Place(Component name, List<Fish> items, List<Group> groups, Collectible collectible, Quest quest, Rep rep,
                         Title title, Progress progress) {
        Place(Component name, List<Fish> items, List<Group> groups, Collectible collectible, Quest quest) {
            this(name, items, groups, collectible, quest, null, null, null);
        }

        Place(Component name, List<Fish> items, List<Group> groups, Collectible collectible, Quest quest, Rep rep, Title title) {
            this(name, items, groups, collectible, quest, rep, title, null);
        }

        int found() {
            if (progress != null) return progress.done();
            if (rep != null || title != null) return 1;
            if (quest != null) return quest.status().equals("done") ? 1 : 0;
            if (collectible != null) return collectible.unlocked() ? 1 : 0;
            return (int) items.stream().filter(fish -> fish.state().equals("caught")).count();
        }
        int total() {
            if (progress != null) return progress.quests().size();
            return collectible != null || quest != null || rep != null || title != null ? 1 : items.size();
        }
    }
    /** Quest progress in the collection: a set of quests (all, or one quest line) and how many of them are done. */
    private record Progress(int done, List<Quest> quests) { }
    /** An unlocked title ({@code option} null: "no title"), and whether it is the equipped one. */
    private record Title(ekuzo.crazyworldprogression.titles.TitleNetworking.Option option, boolean equipped) { }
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

    private FishingJournalScreen(int level, boolean questBook) {
        super(Component.translatable(KEY + (questBook ? "book.title" : "title")), null);
        this.level = level;
        this.questBook = questBook;
        this.categories = categoriesFor(questBook);
    }

    /** The quest book: the quests. The collection: everything else, the quests as progress per quest line. */
    private static List<Category> categoriesFor(boolean questBook) {
        List<Category> all = combined();
        if (questBook) {
            List<Category> quests = all.stream().filter(Category::quests).toList();
            return quests.isEmpty() ? List.of(new Category("quests", Component.translatable(KEY + "category.quests"), null,
                    null, List.of())) : quests;
        }
        List<Category> out = new ArrayList<>();
        Category progress = questProgress(all);
        if (progress != null) out.add(progress);
        for (Category category : all) if (!category.quests()) out.add(category);
        return List.copyOf(out);
    }

    /** All quests, then one entry per quest line (quests without a line last), each with how many are done. */
    private static Category questProgress(List<Category> all) {
        List<Quest> quests = new ArrayList<>();
        for (Category category : all)
            if (category.quests()) for (Place place : category.places()) if (place.quest() != null) quests.add(place.quest());
        if (quests.isEmpty()) return null;
        List<Place> places = new ArrayList<>();
        places.add(progressPlace(Component.translatable(KEY + "progress.all"), quests));
        Map<String, List<Quest>> lines = new java.util.TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        List<Quest> single = new ArrayList<>();
        for (Quest quest : quests) {
            if (quest.chain().isEmpty()) single.add(quest);
            else lines.computeIfAbsent(quest.chain(), ignored -> new ArrayList<>()).add(quest);
        }
        lines.forEach((line, members) -> {
            members.sort(java.util.Comparator.comparingInt(Quest::order));
            places.add(progressPlace(Component.literal(line), members));
        });
        if (!single.isEmpty() && !lines.isEmpty()) places.add(progressPlace(Component.translatable(KEY + "progress.single"), single));
        return new Category("quest_progress", Component.translatable(KEY + "category.quest_progress"), null, null, List.copyOf(places));
    }

    private static Place progressPlace(Component name, List<Quest> quests) {
        int done = (int) quests.stream().filter(quest -> quest.status().equals("done")).count();
        return new Place(name, List.of(), List.of(), null, null, null, null, new Progress(done, List.copyOf(quests)));
    }

    /** Opens the collection (the quest book with J): asks the server, the journal opens when the answer comes. */
    static void requestOpenQuests(String quest) {
        pendingQuestBook = true;
        focusQuest = quest;
        questAction("open", "");
    }

    static void initialize() {
        net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> {
            cachedLoot = null;
            PREVIEWS.clear();
        });
        ClientPlayNetworking.registerGlobalReceiver(FishingJournal.Payload.TYPE, (payload, context) -> {
            if (payload.json().isEmpty()) {
                if (cachedLoot != null) show(new FishingJournalScreen(cachedLevel, false), null);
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
            show(new FishingJournalScreen(cachedLevel, false), null);
        });
    }

    /**
     * Completions (quests, reputation, dungeons, raids), then loot, then collectibles (loot when the server sent it), the
     * titles last once the server listed them.
     */
    private static List<Category> combined() {
        List<Category> all = new ArrayList<>(cachedQuests);
        if (cachedLoot != null) all.addAll(cachedLoot);
        Category titles = titles();
        if (titles != null) all.add(titles);
        all.sort(java.util.Comparator.comparingInt(Category::section).thenComparingInt(Category::rank));
        return List.copyOf(all);
    }

    /** The titles category: "no title", then the unlocked titles; null while titles are off or not listed yet. */
    private static Category titles() {
        if (!ekuzo.crazyworldprogression.config.CwpModule.TITLES.enabled() || !TitleClient.available()) return null;
        var options = TitleClient.options();
        if (options == null) return null;
        List<Place> places = new ArrayList<>();
        places.add(new Place(Component.translatable(TITLES_KEY + "none"), List.of(), List.of(), null, null, null,
                new Title(null, options.equipped().isEmpty())));
        for (var option : options.titles())
            places.add(new Place(Component.literal(option.name()), List.of(), List.of(), null, null, null,
                    new Title(option, option.id().equals(options.equipped()))));
        return new Category("titles", Component.translatable(KEY + "category.titles"), null, null, List.copyOf(places));
    }

    /** Titles: a new list from the server refreshes an open journal. Opening the journal asks for the list (show). */
    static void initializeTitles() {
        if (!ekuzo.crazyworldprogression.config.CwpModule.TITLES.enabled()) return;
        TitleClient.onOptionsChanged(() -> {
            if (Minecraft.getInstance().gui.screen() instanceof FishingJournalScreen open)
                show(new FishingJournalScreen(cachedLevel, open.questBook), null);
        });
    }

    /** The quest part: J and /quests open the journal on the quests, the list keeps it up to date, guides set the arrow. */
    static void initializeQuests() {
        net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> {
            cachedQuests = List.of();
            trackedQuest = "";
        });
        var keyCategory = net.minecraft.client.KeyMapping.Category.register(CrazyWorldProgression.id("quests"));
        openKey = net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper.registerKeyMapping(new net.minecraft.client.KeyMapping(
                "key.crazy-world-progression.journal", com.mojang.blaze3d.platform.InputConstants.Type.KEYSYM,
                org.lwjgl.glfw.GLFW.GLFW_KEY_J, keyCategory));
        collectionKey = net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper.registerKeyMapping(new net.minecraft.client.KeyMapping(
                "key.crazy-world-progression.collection", com.mojang.blaze3d.platform.InputConstants.Type.KEYSYM,
                org.lwjgl.glfw.GLFW.GLFW_KEY_Y, keyCategory));
        net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents.END_CLIENT_TICK.register(client -> {
            while (openKey.consumeClick())
                if (client.player != null && client.gui.screen() == null) requestOpenQuests("");
            while (collectionKey.consumeClick())
                if (client.player != null && client.gui.screen() == null) requestOpen();
        });
        ClientPlayNetworking.registerGlobalReceiver(QuestNetworking.ListPayload.TYPE, (payload, context) -> {
            readQuests(JsonParser.parseString(payload.json()).getAsJsonObject());
            Minecraft client = context.client();
            if (payload.open()) {
                boolean book = pendingQuestBook;
                pendingQuestBook = true;
                show(new FishingJournalScreen(cachedLevel, book), book ? "quests" : null);
            } else if (client.gui.screen() instanceof FishingJournalScreen open) {
                show(new FishingJournalScreen(cachedLevel, open.questBook), null);
            }
        });
        ClientPlayNetworking.registerGlobalReceiver(QuestNetworking.GuidePayload.TYPE, (payload, context) -> {
            Identifier dimension = Identifier.tryParse(payload.dimension());
            if (dimension == null) return;
            WaypointClient.set(dimension, payload.x(), payload.y(), payload.z());
            context.client().gui.hud.setOverlayMessage(Component.translatable(KEY + "quest.guiding", payload.label()), false);
        });
    }

    static net.minecraft.client.KeyMapping openKey() { return openKey; }

    static net.minecraft.client.KeyMapping collectionKey() { return collectionKey; }

    /** Asks the server for the collection (with loot while loot is on, else the quests); it opens when the answer comes. */
    static void requestOpen() {
        if (ekuzo.crazyworldprogression.config.CwpModule.FISHING.enabled())
            CwpClientPayloads.send(new FishingJournal.OpenPayload());
        else {
            pendingQuestBook = false;
            questAction("open", "");
        }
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
            reputation.add(new Place(Component.literal(rep.name()), List.of(), List.of(), null, null, rep, null));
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
                String wanted = focusQuest.isEmpty() ? trackedQuest : focusQuest;
                for (int row = 0; row < places.size(); row++)
                    if (places.get(row).quest() != null && places.get(row).quest().id().equals(wanted)) {
                        screen.selected = row;
                        if (places.get(row).quest().status().equals("done")) doneOpen = true;
                    }
                focusQuest = "";
            }
        } else if (client.gui.screen() instanceof FishingJournalScreen open && open.questBook == screen.questBook && open.category >= 0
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
        if (client.gui.screen() instanceof FishingJournalScreen previous) {
            if (previous.questBook == screen.questBook) {
                screen.lootScroll = previous.lootScroll;
                screen.tab = previous.tab;
            }
            screen.adoptParent(previous.parent);
        } else {
            screen.adoptParent(client.gui.screen());
            // Opened anew (not a refresh): ask for the titles; the answer refreshes the journal (initializeTitles).
            if (ekuzo.crazyworldprogression.config.CwpModule.TITLES.enabled()) TitleClient.requestOptions();
        }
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


    // ------------------------------------------------------------------------------------------------ layout

    @Override
    protected void init() {
        WIDTH = menuWidth();
        HEIGHT = menuHeight();
        left = menuLeft();
        top = menuTop();
        List<String> tabs = tabs();
        ctop = top + (tabs.size() > 1 ? 20 : 4);
        listX = left + 12;
        listWidth = Math.min(170, WIDTH * 36 / 100);
        spine = listX + listWidth + 8;
        rightX = spine + 14;
        PAGE = left + WIDTH - 14 - rightX + 20;
        COLUMNS = Math.max(4, (PAGE - 20) / SLOT);
        if (category >= categories.size()) category = -1;
        if (category >= 0) tab = tabOf(categories.get(category).id());
        else if (!tabs.contains(tab)) tab = tabs.isEmpty() ? "" : tabs.getFirst();
        if (category < 0) selectFirst();
        if (category >= 0 && selected >= places().size()) selected = 0;
    }

    @Override
    public boolean isPauseScreen() { return false; }

    @Override
    protected String tabId() { return questBook ? "quests" : "journal"; }

    private List<Place> places() { return category < 0 ? List.of() : categories.get(category).places(); }

    /** The sub-tab a category belongs to. */
    private static String tabOf(String categoryId) {
        return switch (categoryId) {
            case "quests", "quest_progress" -> "quests";
            case "reputation" -> "reputation";
            case "titles" -> "titles";
            case "collection", "mounts", "pets" -> "collection";
            default -> "loot";
        };
    }

    /** The sub-tabs that have something, in order (the quest book has none). */
    private List<String> tabs() {
        if (questBook) return List.of();
        List<String> tabs = new ArrayList<>();
        for (String id : TABS)
            if (categories.stream().anyMatch(category -> tabOf(category.id()).equals(id))) tabs.add(id);
        return tabs;
    }

    /** A row of the left list: a heading (kind 0), an entry (1) or the heading that folds completed quests (2). */
    private record Row(int kind, Component text, int category, int place) {
        int height() { return kind == 1 ? ENTRY_H : HEAD_H; }
    }

    private boolean inTab(Category category) { return questBook || tabOf(category.id()).equals(tab); }

    private List<Row> rows() {
        List<Row> rows = new ArrayList<>();
        long shown = categories.stream().filter(this::inTab).count();
        for (int index = 0; index < categories.size(); index++) {
            Category category = categories.get(index);
            if (!inTab(category)) continue;
            List<Place> places = category.places();
            if (category.quests()) {
                for (int group = 0; group < 3; group++) {
                    List<Integer> members = new ArrayList<>();
                    for (int place = 0; place < places.size(); place++)
                        if (places.get(place).quest() != null && places.get(place).quest().group() == group) members.add(place);
                    if (members.isEmpty()) continue;
                    if (group == 2) {
                        rows.add(new Row(2, Component.translatable(KEY + "quest.section.done", members.size())
                                .append(doneOpen ? "  ▾" : "  ▸"), index, -1));
                        if (!doneOpen) continue;
                    } else rows.add(new Row(0, Component.translatable(KEY + (group == 0 ? "quest.active" : "quest.available")), index, -1));
                    for (int place : members) rows.add(new Row(1, places.get(place).name(), index, place));
                }
                continue;
            }
            if (shown > 1) rows.add(new Row(0, category.name(), index, -1));
            for (int place = 0; place < places.size(); place++) rows.add(new Row(1, places.get(place).name(), index, place));
        }
        return rows;
    }

    private void selectFirst() {
        category = -1;
        selected = 0;
        for (Row row : rows())
            if (row.kind() == 1) {
                category = row.category();
                selected = row.place();
                return;
            }
    }

    private int listTop() { return ctop + 4; }

    private int listBottom() { return top + HEIGHT - 6; }

    private static int contentHeight(List<Row> rows) { return rows.stream().mapToInt(Row::height).sum(); }

    /** The sub-tabs' boxes, centered under the title. */
    private int[][] tabBoxes() {
        List<String> tabs = tabs();
        int[][] boxes = new int[tabs.size()][];
        int total = 0;
        for (String id : tabs) total += font.width(tabLabel(id)) + 18 + 3;
        int x = left + (WIDTH - total + 3) / 2;
        for (int index = 0; index < tabs.size(); index++) {
            int width = font.width(tabLabel(tabs.get(index))) + 18;
            boxes[index] = new int[] {x, top + 2, width, 14};
            x += width + 3;
        }
        return boxes;
    }

    private static Component tabLabel(String id) { return Component.translatable(KEY + "tab." + id); }

    /** Takes the colours of the current panel style. */
    private static void applyStyle() {
        var style = ekuzo.crazyworldprogression.client.style.PanelStyle.get();
        boolean dark = style.darkSurface();
        INK = style.text();
        INK_SOFT = style.muted();
        ACCENT = style.accent();
        PAPER_SHADE = dark ? 0x26FFFFFF : 0x30000000;
        OUTLINE = dark ? 0x50FFFFFF : 0x60000000;
        SELECTION = style.selection();
        HOVER = style.hover();
        TRACK = dark ? 0x30FFFFFF : 0x30000000;
    }

    // ------------------------------------------------------------------------------------------------ drawing

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        applyStyle();
        var style = ekuzo.crazyworldprogression.client.style.PanelStyle.get();
        mouseNowX = mouseX;
        mouseNowY = mouseY;
        shell(graphics, left, top, WIDTH, HEIGHT);
        List<String> tabs = tabs();
        int[][] boxes = tabBoxes();
        for (int index = 0; index < tabs.size(); index++) {
            int[] box = boxes[index];
            style.subTab(graphics, font, box[0], box[1], box[2], box[3], tabLabel(tabs.get(index)),
                    tabs.get(index).equals(tab), inside(box, mouseX, mouseY));
        }
        graphics.fill(spine, ctop + 2, spine + 1, top + HEIGHT - 6, (style.accent() & 0xFFFFFF) | 0x59000000);
        super.extractRenderState(graphics, mouseX, mouseY, delta);
        drawList(graphics, mouseX, mouseY);
        drawDetail(graphics, mouseX, mouseY);
        extractMenuBar(graphics, mouseX, mouseY);
    }

    private void drawList(GuiGraphicsExtractor graphics, int mouseX, int mouseY) {
        var style = ekuzo.crazyworldprogression.client.style.PanelStyle.get();
        List<Row> rows = rows();
        int y0 = listTop(), bottom = listBottom(), visible = bottom - y0, content = contentHeight(rows);
        listScroll = ekuzo.crazyworldprogression.client.style.UiText.clampScroll(listScroll, content, visible);
        if (rows.isEmpty()) {
            ekuzo.crazyworldprogression.client.style.UiText.paragraph(graphics, font, Component.translatable(KEY
                    + (questBook ? "quest.none" : "empty")), listX, y0 + 4, listWidth, 6, INK_SOFT);
            return;
        }
        boolean overList = mouseX >= listX - 2 && mouseX < listX + listWidth && mouseY >= y0 && mouseY < bottom;
        graphics.enableScissor(listX - 3, y0, listX + listWidth + 1, bottom);
        int y = y0 - listScroll;
        for (Row row : rows) {
            if (y + row.height() > y0 && y < bottom) {
                if (row.kind() == 1) drawEntry(graphics, row, y, overList, mouseX, mouseY);
                else {
                    boolean hovered = row.kind() == 2 && overList && mouseY >= y && mouseY < y + HEAD_H;
                    ekuzo.crazyworldprogression.client.style.UiText.line(graphics, font,
                            Component.literal(row.text().getString().toUpperCase(Locale.ROOT)), listX, y + 4, listWidth,
                            hovered ? style.title() : style.heading(), mouseX, mouseY);
                }
            }
            y += row.height();
        }
        graphics.disableScissor();
        style.scrollbar(graphics, listX + listWidth + 3, y0, visible, content, visible, listScroll);
    }

    private void drawEntry(GuiGraphicsExtractor graphics, Row row, int y, boolean overList, int mouseX, int mouseY) {
        var style = ekuzo.crazyworldprogression.client.style.PanelStyle.get();
        Category owner = categories.get(row.category());
        Place place = owner.places().get(row.place());
        boolean chosen = row.category() == category && row.place() == selected;
        boolean hovered = overList && mouseY >= y && mouseY < y + ENTRY_H;
        if (chosen) style.selectedRow(graphics, listX - 2, y, listWidth + 2, ENTRY_H);
        else if (hovered) graphics.fill(listX - 2, y, listX + listWidth, y + ENTRY_H, HOVER);
        int textX = listX + 6, color = INK;
        String right;
        Quest quest = place.quest();
        if (quest != null) {
            textX = listX + 20;
            if (quest.active()) {
                diamond(graphics, listX + 9, y + 9, 6, style.accent());
                String mark = quest.id().equals(trackedQuest) ? "»" : "!";
                graphics.text(font, mark, listX + 10 - font.width(mark) / 2, y + 5, style.title(), false);
                right = quest.count() > 1 ? quest.progress() + "/" + quest.count()
                        : quest.steps() > 0 ? quest.number() + "/" + quest.steps() : "";
            } else {
                String glyph = switch (quest.status()) {
                    case "done" -> "✔";
                    case "failed" -> "✖";
                    default -> quest.daily() ? "☀" : quest.clan() ? "⚑" : "?";
                };
                int glyphColor = quest.status().equals("done") ? INK_SOFT : quest.status().equals("failed") ? style.bad() : style.accent();
                graphics.text(font, glyph, listX + 10 - font.width(glyph) / 2, y + 5, glyphColor, false);
                color = INK_SOFT;
                right = "";
            }
        } else {
            right = place.progress() != null ? place.progress().done() + "/" + place.progress().quests().size()
                    : place.rep() != null ? String.valueOf(place.rep().value())
                    : place.title() != null ? place.title().equipped() ? "✔" : ""
                    : place.collectible() != null ? place.collectible().selected() ? "✔" : ""
                    : owner.id().equals("collection") ? String.valueOf(place.items().size())
                    : place.found() + "/" + place.items().size();
            color = place.collectible() != null && place.collectible().unlocked() ? 0xFF000000 | darker(place.collectible().color())
                    : place.title() != null && place.title().option() != null
                    ? 0xFF000000 | darker(TitleClient.color(place.title().option().color())) : INK;
        }
        int rightWidth = font.width(right);
        graphics.text(font, right, listX + listWidth - 5 - rightWidth, y + 5, INK_SOFT, false);
        ekuzo.crazyworldprogression.client.style.UiText.line(graphics, font, place.name(), textX, y + 5,
                listX + listWidth - 10 - rightWidth - textX, color, mouseX, mouseY);
    }

    /** A diamond outline around ({@code x}, {@code y}) reaching {@code radius} pixels out. */
    private static void diamond(GuiGraphicsExtractor graphics, int x, int y, int radius, int color) {
        for (int d = -radius; d <= radius; d++) {
            int w = radius - Math.abs(d);
            graphics.fill(x - w, y + d, x - w + 1, y + d + 1, color);
            graphics.fill(x + w, y + d, x + w + 1, y + d + 1, color);
        }
    }

    private void drawDetail(GuiGraphicsExtractor graphics, int mouseX, int mouseY) {
        List<Place> places = places();
        if (category < 0 || places.isEmpty() || selected >= places.size()) {
            graphics.text(font, Component.translatable(KEY + "choose_entry"), rightX, ctop + 8, INK_SOFT, false);
            return;
        }
        Category open = categories.get(category);
        Place place = places.get(selected);
        if (place.quest() != null) drawQuest(graphics, place.quest(), mouseX, mouseY);
        else if (place.progress() != null) drawProgress(graphics, place, mouseX, mouseY);
        else if (place.rep() != null) drawReputation(graphics, place.rep(), rightX);
        else if (place.title() != null) drawTitle(graphics, place.title(), rightX, mouseX, mouseY);
        else if (place.collectible() != null) drawCollectible(graphics, open, place, rightX, mouseX, mouseY);
        else drawLoot(graphics, open, place, mouseX, mouseY);
    }

    /** A page's heading as in the E2 journal: large, in capitals and gold. */
    private void bigTitle(GuiGraphicsExtractor graphics, String text, int x, int y, int width, int color) {
        graphics.pose().pushMatrix();
        graphics.pose().translate(x, y);
        graphics.pose().scale(1.5F, 1.5F);
        graphics.text(font, font.plainSubstrByWidth(text.toUpperCase(Locale.ROOT), (int) (width / 1.5F)), 0, 0, color, false);
        graphics.pose().popMatrix();
    }

    private void drawLoot(GuiGraphicsExtractor graphics, Category open, Place place, int mouseX, int mouseY) {
        var style = ekuzo.crazyworldprogression.client.style.PanelStyle.get();
        bigTitle(graphics, place.name().getString(), rightX, ctop + 4, PAGE - 20, style.title());
        Fish hovered = null;
        int areaTop = ctop + 22, areaBottom = top + HEIGHT - 18;
        int content = lootHeight(place);
        lootScroll = ekuzo.crazyworldprogression.client.style.UiText.clampScroll(lootScroll, content, areaBottom - areaTop);
        int y = areaTop - lootScroll;
        for (Group group : place.groups()) {
            if (y >= areaTop && y + HEADER <= areaBottom)
                ekuzo.crazyworldprogression.client.style.UiText.line(graphics, font,
                        Component.literal(group.label().getString().toUpperCase(Locale.ROOT)), rightX, y + 1, PAGE - 20,
                        style.heading(), mouseX, mouseY);
            y += HEADER;
            for (int index = 0; index < group.fish().size(); index++) {
                int x = rightX + (index % COLUMNS) * SLOT, slotY = y + (index / COLUMNS) * SLOT;
                if (slotY < areaTop || slotY + SLOT - 2 > areaBottom) continue;
                Fish fish = group.fish().get(index);
                rewardSlot(graphics, x, slotY, SLOT - 2);
                if (fish.state().equals("caught") && !fish.item().isEmpty()) graphics.item(fish.item(), x + 2, slotY + 2);
                else graphics.blit(RenderPipelines.GUI_TEXTURED, fish.state().equals("locked") ? open.locked() : open.unknown(),
                        x + 2, slotY + 2, 0, 0, 16, 16, 16, 16, 16, 16);
                if (mouseX >= x && mouseX < x + SLOT - 2 && mouseY >= slotY && mouseY < slotY + SLOT - 2) hovered = fish;
            }
            y += ((group.fish().size() + COLUMNS - 1) / COLUMNS) * SLOT + 2;
        }
        style.scrollbar(graphics, left + WIDTH - 9, areaTop, areaBottom - areaTop, content, areaBottom - areaTop, lootScroll);
        if (open.id().equals("fishing"))
            graphics.text(font, Component.translatable(KEY + "level", level), rightX, top + HEIGHT - 14, INK_SOFT, false);
        if (hovered != null) graphics.setComponentTooltipForNextFrame(font, tooltip(hovered, open), mouseX, mouseY);
    }

    /** A square slot as in the E2 design: a faint gold fill and a gold edge. */
    private static void rewardSlot(GuiGraphicsExtractor graphics, int x, int y, int size) {
        var style = ekuzo.crazyworldprogression.client.style.PanelStyle.get();
        graphics.fill(x, y, x + size, y + size, (style.accent() & 0xFFFFFF) | 0x1A000000);
        graphics.outline(x, y, size, size, style.heading());
    }

    /** An NPC's reputation: the value and a bar up to its maximum. */
    private void drawReputation(GuiGraphicsExtractor graphics, Rep rep, int rightX) {
        var style = ekuzo.crazyworldprogression.client.style.PanelStyle.get();
        bigTitle(graphics, rep.name(), rightX, ctop + 4, PAGE - 20, style.title());
        graphics.text(font, Component.translatable(KEY + "reputation.value", rep.value(), rep.max()), rightX, ctop + 26, INK, false);
        style.bar(graphics, rightX, ctop + 38, PAGE - 20, rep.value() / (double) Math.max(1, rep.max()), style.accent());
        ekuzo.crazyworldprogression.client.style.UiText.paragraph(graphics, font, Component.translatable(KEY + "reputation.hint"),
                rightX, ctop + 50, PAGE - 20, 6, INK_SOFT);
    }

    /** Quest progress: how many of a set of quests are done, a bar, and the quests themselves. */
    private void drawProgress(GuiGraphicsExtractor graphics, Place place, int mouseX, int mouseY) {
        var style = ekuzo.crazyworldprogression.client.style.PanelStyle.get();
        Progress progress = place.progress();
        int width = PAGE - 20;
        bigTitle(graphics, place.name().getString(), rightX, ctop + 4, width, style.title());
        graphics.text(font, Component.translatable(KEY + "progress.count", progress.done(), progress.quests().size()),
                rightX, ctop + 24, INK, false);
        style.bar(graphics, rightX, ctop + 36, width, progress.done() / (double) Math.max(1, progress.quests().size()), style.accent());
        int areaTop = ctop + 48, areaBottom = top + HEIGHT - 32, content = progress.quests().size() * 12;
        lootScroll = ekuzo.crazyworldprogression.client.style.UiText.clampScroll(lootScroll, content, areaBottom - areaTop);
        graphics.enableScissor(rightX - 2, areaTop, left + WIDTH - 11, areaBottom);
        int y = areaTop - lootScroll;
        for (Quest quest : progress.quests()) {
            boolean done = quest.status().equals("done");
            String glyph = done ? "✔" : quest.active() ? "➤" : "○";
            int color = done ? style.good() : quest.active() ? style.title() : INK_SOFT;
            graphics.text(font, glyph, rightX, y + 2, color, false);
            ekuzo.crazyworldprogression.client.style.UiText.line(graphics, font, Component.literal(quest.secret() ? "???" : quest.title()),
                    rightX + 12, y + 2, width - 12, color, mouseX, mouseY);
            y += 12;
        }
        graphics.disableScissor();
        style.scrollbar(graphics, left + WIDTH - 9, areaTop, areaBottom - areaTop, content, areaBottom - areaTop, lootScroll);
        int[] button = progressButton();
        style.flatButton(graphics, font, button[0], button[1], button[2], button[3],
                Component.literal(Component.translatable(KEY + "progress.open").getString().toUpperCase(Locale.ROOT)), true,
                inside(button, mouseX, mouseY));
    }

    private int[] progressButton() {
        int width = font.width(Component.translatable(KEY + "progress.open").getString().toUpperCase(Locale.ROOT)) + 26;
        return new int[] {rightX, top + HEIGHT - 26, width, 18};
    }

    /** A title: its name in its colour, what unlocked it, and the button to equip it. */
    private void drawTitle(GuiGraphicsExtractor graphics, Title title, int rightX, int mouseX, int mouseY) {
        Component name = title.option() == null ? Component.translatable(TITLES_KEY + "none")
                : Component.literal(title.option().name());
        int color = title.option() == null ? ekuzo.crazyworldprogression.client.style.PanelStyle.get().title()
                : 0xFF000000 | darker(TitleClient.color(title.option().color()));
        bigTitle(graphics, name.getString(), rightX, ctop + 4, PAGE - 20, color);
        Component detail;
        if (title.option() == null) detail = Component.translatable(TITLES_KEY + "none.description");
        else {
            Component achievement = achievementName(title.option().achievementId());
            detail = achievement == null ? Component.literal(title.option().id())
                    : Component.translatable(TITLES_KEY + "unlocked_by", achievement);
        }
        int y = ctop + 26;
        for (var line : font.split(detail, PAGE - 22)) {
            graphics.text(font, line, rightX, y, INK, false);
            y += 10;
        }
        y += 4;
        for (var line : font.split(Component.translatable(KEY + "titles.hint"), PAGE - 22)) {
            graphics.text(font, line, rightX, y, INK_SOFT, false);
            y += 10;
        }
        int[] button = selectButton();
        boolean hovered = inside(button, mouseX, mouseY);
        boolean active = !title.equipped();
        ekuzo.crazyworldprogression.client.style.PanelStyle.get().flatButton(graphics, font, button[0], button[1], button[2],
                button[3], Component.translatable(TITLES_KEY + (title.equipped() ? "equipped" : "equip")), active, hovered);
    }

    /** The name of the achievement that unlocks a title, or null when the client does not know it. */
    private Component achievementName(String achievementId) {
        if (minecraft == null || minecraft.player == null || achievementId == null) return null;
        try {
            var holder = minecraft.player.connection.getAdvancements().get(Identifier.parse(achievementId));
            return holder == null ? null : holder.value().display().map(display -> display.getTitle()).orElse(null);
        } catch (RuntimeException exception) {
            return null;
        }
    }

    /** Rarity colours are made for dark backgrounds; on paper they are drawn a little darker. */
    private static int darker(int rgb) {
        if (ekuzo.crazyworldprogression.client.style.PanelStyle.get().darkSurface()) return rgb;
        int r = (rgb >> 16 & 0xFF) * 7 / 10, g = (rgb >> 8 & 0xFF) * 7 / 10, b = (rgb & 0xFF) * 7 / 10;
        return r << 16 | g << 8 | b;
    }

    /** The button on a title or collectible page: x, y, width and height. */
    private int[] selectButton() { return new int[] {rightX, top + HEIGHT - 26, Math.min(160, PAGE - 20), 18}; }

    private void drawCollectible(GuiGraphicsExtractor graphics, Category open, Place place, int rightX, int mouseX, int mouseY) {
        Collectible collectible = place.collectible();
        boolean mount = open.id().equals("mounts");
        int width = PAGE - 20;
        if (!collectible.unlocked()) {
            bigTitle(graphics, "???", rightX, ctop + 4, width, ekuzo.crazyworldprogression.client.style.PanelStyle.get().title());
            graphics.pose().pushMatrix();
            graphics.pose().translate(rightX + width / 2.0F - 24, ctop + 40);
            graphics.pose().scale(3.0F, 3.0F);
            graphics.blit(RenderPipelines.GUI_TEXTURED, open.unknown(), 0, 0, 0, 0, 16, 16, 16, 16, 16, 16);
            graphics.pose().popMatrix();
            graphics.centeredText(font, Component.translatable(KEY + "not_unlocked"), rightX + width / 2, ctop + 100, INK_SOFT);
            return;
        }
        bigTitle(graphics, place.name().getString(), rightX, ctop + 4, width, 0xFF000000 | darker(collectible.color()));
        graphics.text(font, Component.literal(collectible.rarity()).withColor(darker(collectible.color())), rightX, ctop + 22, INK, false);
        // The mount or pet itself, turning towards the mouse; a little lower, as models such as antlers reach above the hitbox.
        int boxTop = ctop + 34, boxBottom = ctop + 34 + 80;
        graphics.fill(rightX, boxTop, rightX + width, boxBottom, PAPER_SHADE);
        LivingEntity preview = preview(collectible.entity());
        if (preview != null) {
            float size = Math.max(preview.getBbHeight(), preview.getBbWidth());
            int scale = (int) Math.max(8, Math.min(60, 40 / Math.max(0.4F, size)));
            InventoryScreen.extractEntityInInventoryFollowsMouse(graphics, rightX, boxTop, rightX + width, boxBottom,
                    scale, 0.15F * preview.getBbHeight(), mouseX, mouseY, preview);
        }
        int y = boxBottom + 5;
        for (String stat : collectible.stats()) {
            String[] parts = stat.split("\\|", 2);
            graphics.text(font, Component.literal(parts[0]), rightX, y, INK_SOFT, false);
            String value = parts.length > 1 ? parts[1] : "";
            graphics.text(font, Component.literal(value), rightX + width - font.width(value), y, INK, false);
            y += 10;
        }
        int[] button = selectButton();
        boolean hovered = inside(button, mouseX, mouseY);
        boolean active = !(mount && collectible.selected());
        String label = collectible.selected() ? mount ? "selected" : "put_away" : "select";
        ekuzo.crazyworldprogression.client.style.PanelStyle.get().flatButton(graphics, font, button[0], button[1], button[2],
                button[3], Component.translatable(KEY + label), active, hovered);
        if (mount && collectible.selected())
            graphics.text(font, Component.translatable(KEY + "ride_hint", CollectiblesClient.keyName()), rightX + button[2] + 8,
                    button[1] + 5, INK_SOFT, false);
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

    // ------------------------------------------------------------------------------------------------ quest page

    /** One part of a quest page: its height and how to draw it at a given y. */
    private record Part(int height, java.util.function.BiConsumer<GuiGraphicsExtractor, Integer> draw) { }

    /** Collected quest items as drawn this frame (x, y, index), for clicks. */
    private final List<int[]> collectedSlots = new ArrayList<>();

    private void textParts(List<Part> parts, Component text, int color, int indent) {
        for (var line : font.split(text, PAGE - 20 - indent))
            parts.add(new Part(10, (graphics, y) -> graphics.text(font, line, rightX + indent, y, color, false)));
    }

    /** "Questreihe „X“ · Teil 3 von 5" for a quest in a line, else its status. */
    private Component questHeadline(Quest quest) {
        if (!quest.chain().isEmpty()) {
            List<Quest> line = new ArrayList<>();
            for (Category category : combined())
                if (category.quests()) for (Place place : category.places())
                    if (place.quest() != null && place.quest().chain().equals(quest.chain())) line.add(place.quest());
            line.sort(java.util.Comparator.comparingInt(Quest::order));
            int part = 1;
            for (int index = 0; index < line.size(); index++) if (line.get(index).id().equals(quest.id())) part = index + 1;
            return Component.translatable(KEY + "quest.series", quest.chain(), part, line.size());
        }
        return Component.translatable(KEY + switch (quest.status()) {
            case "active" -> "quest.status.active";
            case "available" -> "quest.status.available";
            case "failed" -> "quest.status.failed";
            case "done" -> "quest.status.done";
            default -> "quest.status.locked";
        });
    }

    /** The symbol and colour of a reward by what it gives: experience, reputation, money, or anything else. */
    private static String[] rewardGlyph(String reward) {
        String text = reward.toLowerCase(Locale.ROOT);
        if (text.contains("xp") || text.contains("erfahrung") || text.contains("experience")) return new String[] {"✦", "FF7FD0E0"};
        if (text.contains("ruf") || text.contains("reputation")) return new String[] {"♥", "FFD0604C"};
        if (text.contains("gold") || text.contains("münz") || text.contains("coin") || text.contains("$")) return new String[] {"◆", "FFE2BD62"};
        return new String[] {"❖", "FFEFE2C0"};
    }

    private List<Part> questParts(Quest quest) {
        var style = ekuzo.crazyworldprogression.client.style.PanelStyle.get();
        int width = PAGE - 20;
        List<Part> parts = new ArrayList<>();
        Component headline = questHeadline(quest);
        parts.add(new Part(11, (graphics, y) -> ekuzo.crazyworldprogression.client.style.UiText.line(graphics, font, headline,
                rightX, y, width, style.heading(), mouseNowX, mouseNowY)));
        String title = quest.secret() ? "???" : quest.title();
        parts.add(new Part(18, (graphics, y) -> bigTitle(graphics, title, rightX, y + 1, width, style.title())));
        if (quest.daily()) textParts(parts, Component.translatable(KEY + "quest.daily"), INK_SOFT, 0);
        if (quest.clan()) textParts(parts, Component.translatable(KEY + "quest.clan"), INK_SOFT, 0);
        if (quest.secret()) textParts(parts, Component.translatable(KEY + "quest.secret"), INK_SOFT, 0);
        if (!quest.description().isBlank()) textParts(parts, Component.literal(quest.description()), INK, 0);
        parts.add(new Part(6, (graphics, y) -> { }));
        // The steps: done ones green, the current one gold with its progress, then how many are left.
        if (quest.active() || quest.status().equals("done"))
            for (String done : quest.doneSteps()) {
                parts.add(new Part(12, (graphics, y) -> {
                    graphics.text(font, "✔", rightX, y + 1, style.good(), false);
                    ekuzo.crazyworldprogression.client.style.UiText.line(graphics, font, Component.literal(done), rightX + 12, y + 1,
                            width - 12, style.good(), mouseNowX, mouseNowY);
                }));
            }
        if (quest.active()) {
            String count = quest.count() > 1 ? quest.progress() + " / " + quest.count() : "";
            parts.add(new Part(12, (graphics, y) -> {
                graphics.text(font, "➤", rightX, y + 1, style.title(), false);
                int countWidth = font.width(count);
                graphics.text(font, count, rightX + width - countWidth, y + 1, INK_SOFT, false);
                ekuzo.crazyworldprogression.client.style.UiText.line(graphics, font, Component.literal(quest.step()), rightX + 12,
                        y + 1, width - 18 - countWidth, style.title(), mouseNowX, mouseNowY);
            }));
            if (quest.count() > 1) parts.add(new Part(9, (graphics, y) -> style.bar(graphics, rightX + 12, y + 1, width - 12,
                    quest.progress() / (double) quest.count(), style.accent())));
            for (Find find : quest.finds())
                textParts(parts, Component.literal((find.found() ? "✔ " : "· ") + find.name()), find.found() ? style.good() : INK, 12);
            int remaining = quest.steps() - quest.number();
            if (remaining > 0) parts.add(new Part(12, (graphics, y) -> {
                graphics.text(font, "○", rightX, y + 1, INK_SOFT, false);
                graphics.text(font, Component.translatable(KEY + "quest.more_steps", remaining), rightX + 12, y + 1, INK_SOFT, false);
            }));
        }
        if (!quest.outcome().isBlank())
            textParts(parts, Component.literal(quest.outcome()).withStyle(net.minecraft.ChatFormatting.ITALIC), INK, 0);
        String where = quest.start().isBlank() ? quest.giver() : quest.start();
        if (!quest.active() && !where.isBlank() && !quest.status().equals("done"))
            textParts(parts, Component.translatable(KEY + "quest.giver", where), INK, 0);
        if (quest.status().equals("done") && quest.repeatable() && !quest.daily())
            textParts(parts, Component.translatable(KEY + "quest.repeatable", quest.completions()), INK_SOFT, 0);
        if (!quest.rewards().isEmpty()) {
            parts.add(new Part(8, (graphics, y) -> { }));
            parts.add(new Part(13, (graphics, y) -> graphics.text(font,
                    Component.translatable(KEY + "quest.reward").getString().toUpperCase(Locale.ROOT), rightX, y + 1, style.heading(), false)));
            parts.add(new Part(24, (graphics, y) -> {
                int slots = Math.min(4, quest.rewards().size());
                for (int index = 0; index < slots; index++) {
                    int x = rightX + index * 24;
                    rewardSlot(graphics, x, y, 20);
                    String[] glyph = rewardGlyph(quest.rewards().get(index));
                    graphics.text(font, glyph[0], x + 10 - font.width(glyph[0]) / 2, y + 6, (int) Long.parseLong(glyph[1], 16), false);
                    if (mouseNowX >= x && mouseNowX < x + 20 && mouseNowY >= y && mouseNowY < y + 20)
                        graphics.setTooltipForNextFrame(Component.literal(quest.rewards().get(index)), mouseNowX, mouseNowY);
                }
                int textX = rightX + slots * 24 + 4;
                ekuzo.crazyworldprogression.client.style.UiText.line(graphics, font,
                        Component.literal(String.join(" · ", quest.rewards())), textX, y + 6, rightX + width - textX, INK_SOFT,
                        mouseNowX, mouseNowY);
            }));
        }
        if (quest.status().equals("done") && !quest.collected().isEmpty()) {
            parts.add(new Part(8, (graphics, y) -> { }));
            parts.add(new Part(13, (graphics, y) -> graphics.text(font,
                    Component.translatable(KEY + "collected").getString().toUpperCase(Locale.ROOT), rightX, y + 1, style.heading(), false)));
            for (int start = 0; start < quest.collected().size(); start += COLUMNS) {
                int from = start;
                parts.add(new Part(SLOT, (graphics, y) -> {
                    for (int index = from; index < Math.min(from + COLUMNS, quest.collected().size()); index++) {
                        int x = rightX + (index - from) * SLOT;
                        rewardSlot(graphics, x, y, SLOT - 2);
                        graphics.item(quest.collected().get(index), x + 2, y + 2);
                        collectedSlots.add(new int[] {x, y, index});
                        if (mouseNowX >= x && mouseNowX < x + SLOT - 2 && mouseNowY >= y && mouseNowY < y + SLOT - 2)
                            graphics.setComponentTooltipForNextFrame(font,
                                    Screen.getTooltipFromItem(Minecraft.getInstance(), quest.collected().get(index)), mouseNowX, mouseNowY);
                    }
                }));
            }
        }
        return parts;
    }

    private int questAreaTop() { return ctop + 4; }

    private int questAreaBottom() { return top + HEIGHT - 32; }

    private void drawQuest(GuiGraphicsExtractor graphics, Quest quest, int mouseX, int mouseY) {
        var style = ekuzo.crazyworldprogression.client.style.PanelStyle.get();
        int areaTop = questAreaTop(), areaBottom = questAreaBottom(), visible = areaBottom - areaTop;
        List<Part> parts = questParts(quest);
        int content = parts.stream().mapToInt(Part::height).sum();
        lootScroll = ekuzo.crazyworldprogression.client.style.UiText.clampScroll(lootScroll, content, visible);
        collectedSlots.clear();
        // Tooltips only for what is visible: outside the area the mouse counts as nowhere.
        if (mouseY < areaTop || mouseY >= areaBottom) {
            mouseNowX = -1000;
            mouseNowY = -1000;
        }
        graphics.enableScissor(rightX - 2, areaTop, left + WIDTH - 11, areaBottom);
        int y = areaTop - lootScroll;
        for (Part part : parts) {
            if (y + part.height() > areaTop && y < areaBottom) part.draw().accept(graphics, y);
            y += part.height();
        }
        graphics.disableScissor();
        mouseNowX = mouseX;
        mouseNowY = mouseY;
        collectedSlots.removeIf(slot -> slot[1] < areaTop || slot[1] + SLOT - 2 > areaBottom);
        style.scrollbar(graphics, left + WIDTH - 9, areaTop, visible, content, visible, lootScroll);
        int[][] buttons = questButtons(quest);
        boolean tracked = quest.id().equals(trackedQuest);
        if (buttons[1] != null) style.flatButton(graphics, font, buttons[1][0], buttons[1][1], buttons[1][2], buttons[1][3],
                guideLabel(quest), quest.guide(), inside(buttons[1], mouseX, mouseY));
        if (buttons[0] != null) style.outlineButton(graphics, font, buttons[0][0], buttons[0][1], buttons[0][2], buttons[0][3],
                trackLabel(tracked), true, !tracked && inside(buttons[0], mouseX, mouseY));
        int[] auto = buttons[2];
        graphics.text(font, Component.translatable(KEY + (autoGuide ? "quest.auto_on" : "quest.auto_off")), auto[0], auto[1],
                inside(auto, mouseX, mouseY) ? style.title() : INK_SOFT, false);
    }

    private Component guideLabel(Quest quest) {
        return Component.literal(Component.translatable(KEY + (quest.active() ? "quest.lead" : "quest.guide_start")).getString()
                .toUpperCase(Locale.ROOT));
    }

    private Component trackLabel(boolean tracked) {
        String text = Component.translatable(KEY + (tracked ? "quest.tracked" : "quest.track")).getString().toUpperCase(Locale.ROOT);
        return Component.literal(tracked ? text + " ✔" : text);
    }

    /**
     * The quest page's buttons as in the E2 journal: the guide (filled, the main action), track (outlined) while active,
     * and the auto guide switch at the right. Quests start at NPCs, places and dungeons, never in the journal.
     */
    private int[][] questButtons(Quest quest) {
        int x = rightX, y = top + HEIGHT - 26;
        int[] guide = null, track = null;
        if (quest.active() || (quest.guide() && !quest.status().equals("done"))) {
            int width = font.width(guideLabel(quest)) + 26;
            guide = new int[] {x, y, width, 18};
            x += width + 6;
        }
        if (quest.active()) {
            int width = font.width(trackLabel(quest.id().equals(trackedQuest))) + 26;
            track = new int[] {x, y, width, 18};
            x += width + 6;
        }
        Component autoText = Component.translatable(KEY + (autoGuide ? "quest.auto_on" : "quest.auto_off"));
        int autoWidth = font.width(autoText), autoX = left + WIDTH - 14 - autoWidth;
        int[] auto = autoX >= x ? new int[] {autoX, y + 5, autoWidth, 10} : new int[] {rightX, y - 12, autoWidth, 10};
        return new int[][] {track, guide, auto};
    }

    // ------------------------------------------------------------------------------------------------ helpers

    private static boolean inside(int[] box, double x, double y) {
        return box != null && x >= box[0] && x < box[0] + box[2] && y >= box[1] && y < box[1] + box[3];
    }

    private static final int HEADER = 13;

    private int lootHeight(Place place) {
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
        int areaTop = ctop + 22, areaBottom = top + HEIGHT - 18;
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

    private static void click() {
        Minecraft.getInstance().getSoundManager().play(net.minecraft.client.resources.sounds.SimpleSoundInstance
                .forUI(net.minecraft.sounds.SoundEvents.UI_BUTTON_CLICK, 1.0F));
    }

    // ------------------------------------------------------------------------------------------------ input

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        if (event.button() != 0) return super.mouseClicked(event, doubleClick);
        double mouseX = event.x(), mouseY = event.y();
        List<String> tabs = tabs();
        int[][] boxes = tabBoxes();
        for (int index = 0; index < tabs.size(); index++)
            if (inside(boxes[index], mouseX, mouseY)) {
                if (!tabs.get(index).equals(tab)) {
                    tab = tabs.get(index);
                    listScroll = 0;
                    lootScroll = 0;
                    selectFirst();
                    click();
                }
                return true;
            }
        // The list.
        if (mouseX >= listX - 2 && mouseX < listX + listWidth && mouseY >= listTop() && mouseY < listBottom()) {
            int y = listTop() - listScroll;
            for (Row row : rows()) {
                if (mouseY >= y && mouseY < y + row.height()) {
                    if (row.kind() == 2) {
                        doneOpen = !doneOpen;
                        click();
                    } else if (row.kind() == 1) {
                        category = row.category();
                        selected = row.place();
                        lootScroll = 0;
                        Quest quest = places().get(selected).quest();
                        // Picking an active quest makes it the tracked one (the tracker and the guide follow it).
                        if (quest != null && quest.active() && !quest.id().equals(trackedQuest)) questAction("track", quest.id());
                    }
                    return true;
                }
                y += row.height();
            }
            return true;
        }
        if (category >= 0 && selected < places().size()) {
            Place open = places().get(selected);
            if (categories.get(category).id().equals("collection")) {
                Fish fish = lootAt(open, mouseX, mouseY);
                if (fish != null && read(fish.item())) return true;
            }
            if (open.quest() != null) {
                Quest quest = open.quest();
                for (int[] slot : collectedSlots)
                    if (mouseX >= slot[0] && mouseX < slot[0] + SLOT - 2 && mouseY >= slot[1] && mouseY < slot[1] + SLOT - 2
                            && read(quest.collected().get(slot[2]))) return true;
                int[][] buttons = questButtons(quest);
                String action = null;
                if (inside(buttons[0], mouseX, mouseY) && !quest.id().equals(trackedQuest)) action = "track";
                else if (inside(buttons[1], mouseX, mouseY) && quest.guide()) action = "guide";
                else if (inside(buttons[2], mouseX, mouseY)) {
                    questAction("autoguide", autoGuide ? "off" : "on");
                    click();
                    return true;
                }
                if (action != null) {
                    questAction(action, quest.id());
                    click();
                    return true;
                }
            }
            if (open.progress() != null && inside(progressButton(), mouseX, mouseY)) {
                Quest first = open.progress().quests().stream().filter(quest -> !quest.status().equals("done")).findFirst()
                        .orElse(open.progress().quests().getFirst());
                click();
                requestOpenQuests(first.id());
                return true;
            }
            if (open.title() != null && inside(selectButton(), mouseX, mouseY) && !open.title().equipped()) {
                if (open.title().option() == null) TitleClient.clear();
                else TitleClient.equip(open.title().option().id());
                click();
                return true;
            }
            if (open.collectible() != null && open.collectible().unlocked() && inside(selectButton(), mouseX, mouseY)) {
                Collectible collectible = open.collectible();
                boolean mount = categories.get(category).id().equals("mounts");
                if (!(mount && collectible.selected())) {
                    CollectiblesClient.send(mount ? "select_mount" : "select_pet", collectible.selected() ? "" : collectible.id());
                    click();
                    return true;
                }
            }
        }
        return super.mouseClicked(event, doubleClick);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double horizontalAmount, double verticalAmount) {
        int step = (int) Math.signum(verticalAmount);
        if (mouseX < spine) {
            listScroll = ekuzo.crazyworldprogression.client.style.UiText.clampScroll(listScroll - step * ENTRY_H,
                    contentHeight(rows()), listBottom() - listTop());
            return true;
        }
        if (category >= 0 && selected < places().size()) {
            Place place = places().get(selected);
            // Clamped to the content when drawn.
            lootScroll = Math.max(0, lootScroll - step * (place.quest() != null || place.progress() != null ? 12 : SLOT));
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, horizontalAmount, verticalAmount);
    }
}
