package ekuzo.crazyworldprogression.admin;

import ekuzo.crazyworldprogression.currency.CurrencyDefinition;
import ekuzo.crazyworldprogression.currency.CurrencyRegistry;
import ekuzo.crazyworldprogression.loot.LootPoolData;
import ekuzo.crazyworldprogression.loot.LootPoolService;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

import static ekuzo.crazyworldprogression.admin.AdminPanelRegistry.Tone.GOOD;
import static ekuzo.crazyworldprogression.admin.AdminPanelRegistry.Tone.NORMAL;
import static ekuzo.crazyworldprogression.admin.AdminPanelRegistry.card;
import static ekuzo.crazyworldprogression.admin.AdminPanelRegistry.tab;

/**
 * Loot pool editor following the Pockets/Portals pattern: a card list, a separate create page, then an editor.
 * Top-level pools roll every entry on its own chance; nested pools pick exactly one entry by share.
 */
final class AdminLootPoolEditor {
    static final String ROOT = "loot_pools";
    private static final String NEW = ROOT + "/new";
    /** Which loot pool each mob drops (MobLoot). */
    static final String MOBS = ROOT + "/mobs";
    private static final String EDIT = ROOT + "/edit/";
    private static final String ENTRY = ROOT + "/entry/";

    private AdminLootPoolEditor() { }

    static boolean owns(String pageId) { return pageId.equals(ROOT) || pageId.startsWith(ROOT + "/"); }

    static AdminPanelRegistry.AdminPage page(ServerPlayer player, String pageId,
                                              List<AdminPanelRegistry.AdminTab> tabs) {
        MinecraftServer server = player.level().getServer();
        if (pageId.equals(NEW)) return create(tabs);
        if (pageId.equals(MOBS)) return mobs(server, tabs);
        if (pageId.startsWith(EDIT)) {
            Identifier id = Identifier.tryParse(pageId.substring(EDIT.length()));
            if (id != null && LootPoolService.get(server, id) != null) return edit(player, server, id, tabs);
        }
        if (pageId.startsWith(ENTRY)) {
            String suffix = pageId.substring(ENTRY.length());
            int separator = suffix.lastIndexOf('/');
            Identifier id = separator < 0 ? null : Identifier.tryParse(suffix.substring(0, separator));
            LootPoolData.Pool pool = id == null ? null : LootPoolService.get(server, id);
            Integer index = separator < 0 ? null : parseIndex(suffix.substring(separator + 1));
            if (pool != null && index != null && index < pool.entries().size()) return entry(server, pool, index, tabs, ENTRY);
            if (pool != null) return edit(player, server, id, tabs);
        }
        return list(server, tabs);
    }

    private static AdminPanelRegistry.AdminPage list(MinecraftServer server, List<AdminPanelRegistry.AdminTab> tabs) {
        Map<String, LootPoolData.Pool> pools = LootPoolService.all(server);
        List<AdminPanelRegistry.AdminEntry> rows = new ArrayList<>();
        rows.add(CwpAdminModule.in("Create", new AdminPanelRegistry.AdminEntry("Create loot pool",
                "Create a pool first, then add items and nested pools in its editor.", GOOD, List.of(),
                List.of(AdminPanelRegistry.AdminAction.navigate("Create", NEW)), null)));
        List<LootPoolData.Pool> topLevel = pools.values().stream()
                .filter(pool -> !LootPoolService.nested(pools, pool.id()) && !ekuzo.crazyworldprogression.loot.MobLoot.isMobPool(pool.id())
                        && !ekuzo.crazyworldprogression.loot.FishingLootService.isFishingPool(server, pool.id()))
                .sorted(Comparator.comparing(pool -> pool.id().toString())).toList();
        Map<String, AdminPanelRegistry.AdminEntry> all = new java.util.LinkedHashMap<>();
        for (LootPoolData.Pool pool : topLevel) {
            var firstItem = pool.entries().stream().filter(entry -> entry.kind().equals("item")).findFirst();
            all.put(pool.id().toString(), (new AdminPanelRegistry.AdminEntry(pool.name(),
                    AdminIds.display(pool.id()) + " · " + countLabel(pool.entries().size()), GOOD, List.of(),
                    List.of(AdminPanelRegistry.AdminAction.navigate("Edit", EDIT + pool.id()),
                            new AdminPanelRegistry.AdminAction("loot.delete|" + pool.id(), "Delete", true)),
                    new AdminPanelRegistry.EntryPreview("item",
                            firstItem.map(entry -> entry.target().toString()).orElse("minecraft:chest"), 0))));
        }
        rows.addAll(AdminCategories.sectioned(server, "loot_pool", "All loot pools", all, ROOT));
        return new AdminPanelRegistry.AdminPage(ROOT, "Loot pools",
                topLevel.size() + " loot pool(s) · use loot(lootpool_id=\"…\") in a pocket script", tabs, rows,
                AdminPanelRegistry.PageLayout.PREVIEW_CARDS);
    }

    /** Every mob and the pool it drops, with a way to attach another pool or reset one to the vanilla drops. */
    private static AdminPanelRegistry.AdminPage mobs(MinecraftServer server, List<AdminPanelRegistry.AdminTab> tabs) {
        Map<String, LootPoolData.Pool> pools = LootPoolService.all(server);
        Map<String, String> attached = ekuzo.crazyworldprogression.loot.MobLoot.attached(server);
        List<AdminPanelRegistry.AdminEntry> rows = new ArrayList<>();
        rows.add(AdminPanelRegistry.AdminEntry.editor("Attach", "Give a mob another pool",
                "The mob's killer gets one roll of this pool. Leave the pool empty to make the mob drop nothing. "
                        + "\"Reset to vanilla\" leaves only the mob's vanilla drops entry.",
                List.of(field("mob", "Mob", "minecraft:zombie", "", List.copyOf(attached.keySet())),
                        field("pool", "Loot pool", "crazy-world-progression:my_pool", "",
                                pools.values().stream().filter(pool -> !LootPoolService.nested(pools, pool.id()))
                                        .map(pool -> pool.id().toString()).sorted().toList())),
                List.of(new AdminPanelRegistry.AdminAction("loot.mob_attach", "Attach", false))));
        attached.entrySet().stream().sorted(Map.Entry.comparingByKey()).forEach(entry -> {
            Identifier type = Identifier.parse(entry.getKey());
            Identifier poolId = Identifier.parse(entry.getValue());
            LootPoolData.Pool pool = pools.get(poolId.toString());
            String name = net.minecraft.core.registries.BuiltInRegistries.ENTITY_TYPE.getOptional(type)
                    .map(value -> value.getDescription().getString()).orElse(type.toString());
            var firstItem = pool == null ? java.util.Optional.<LootPoolData.Entry>empty()
                    : pool.entries().stream().filter(value -> value.kind().equals("item")).findFirst();
            List<AdminPanelRegistry.AdminAction> actions = new ArrayList<>();
            if (pool != null) actions.add(AdminPanelRegistry.AdminAction.navigate("Edit pool", EDIT + poolId));
            actions.add(new AdminPanelRegistry.AdminAction("loot.mob_reset|" + type, "Reset to vanilla", true));
            rows.add(new AdminPanelRegistry.AdminEntry(name, type + " · "
                    + (pool == null ? "missing pool " + poolId : AdminIds.display(poolId) + " · " + countLabel(pool.entries().size())),
                    pool == null ? AdminPanelRegistry.Tone.WARNING : GOOD, List.of(), actions,
                    new AdminPanelRegistry.EntryPreview("item",
                            firstItem.map(value -> value.target().toString()).orElse("minecraft:bone"), 0)));
        });
        return new AdminPanelRegistry.AdminPage(MOBS, "Mob drops", attached.size()
                + " mob(s) · mobs drop nothing on the ground; their killer gets a roll of the pool", tabs, rows,
                AdminPanelRegistry.PageLayout.PREVIEW_CARDS);
    }

    private static AdminPanelRegistry.AdminPage create(List<AdminPanelRegistry.AdminTab> tabs) {
        return new AdminPanelRegistry.AdminPage(NEW, "Create loot pool",
                "Choose a permanent name. You can add items and nested pools after creating it.", tabs,
                List.of(AdminPanelRegistry.AdminEntry.editor("Loot pool", "Identity",
                        "The name is stored under CWP's namespace; external mods use mod:name.",
                        List.of(field("id", "Pool name", "raid_rewards", "", List.of()),
                                field("name", "Display name", "Raid rewards", "", List.of())),
                        List.of(new AdminPanelRegistry.AdminAction("loot.create", "Create", false),
                                AdminPanelRegistry.AdminAction.navigate("Back", ROOT)))),
                AdminPanelRegistry.PageLayout.EDITOR);
    }

    /**
     * Where a pool tree is shown: the page that shows it, the prefix of its entries' editor pages, and whether it
     * is a fishing pool (one catch by weight, with conditions and ranks on its entries).
     */
    record Tree(String page, String entryPage, boolean fishing, boolean hideLava) {
        Tree(String page, String entryPage, boolean fishing) { this(page, entryPage, fishing, false); }
    }

    /** The entry that makes a location's lava tab: kept out of the water list and its odds. */
    private static boolean lavaTab(LootPoolData.Entry entry) {
        return entry.kind().equals("pool") && entry.liquid().equals("lava");
    }

    /** Nested pools each player has opened (▾) in a pool tree. Server-side, so every tree page can use it. */
    private static final Map<java.util.UUID, java.util.Set<String>> EXPANDED = new java.util.concurrent.ConcurrentHashMap<>();

    private static boolean expanded(ServerPlayer player, Identifier pool) {
        return EXPANDED.getOrDefault(player.getUUID(), java.util.Set.of()).contains(pool.toString());
    }

    private static void setExpanded(ServerPlayer player, Identifier pool, boolean open) {
        java.util.Set<String> set = EXPANDED.computeIfAbsent(player.getUUID(),
                ignored -> java.util.concurrent.ConcurrentHashMap.newKeySet());
        if (open) set.add(pool.toString());
        else set.remove(pool.toString());
    }

    private static AdminPanelRegistry.AdminPage edit(ServerPlayer player, MinecraftServer server, Identifier id,
                                                      List<AdminPanelRegistry.AdminTab> tabs) {
        Map<String, LootPoolData.Pool> pools = LootPoolService.all(server);
        LootPoolData.Pool pool = pools.get(id.toString());
        boolean pickOne = pool.mode().equals("one");
        List<AdminPanelRegistry.AdminEntry> rows = new ArrayList<>();
        rows.add(AdminPanelRegistry.AdminEntry.editor("Pool", "Name", pool.id().toString(),
                List.of(field("name", "Display name", "", pool.name(), List.of())),
                List.of(new AdminPanelRegistry.AdminAction("loot.save|" + id, "Save", false),
                        AdminPanelRegistry.AdminAction.navigate("Back", backPage(pools, id)))));
        rows.add(AdminPanelRegistry.AdminEntry.editor("Rolls", pickOne ? "Picks exactly one entry" : "Every entry rolls on its own",
                pickOne ? "Odds: an entry's weight divided by the sum of all weights."
                        : "A 25% entry drops in about 1 of 4 rolls. A nested pool rolls its chance, then picks one of its entries.",
                List.of(), List.of()));
        rows.addAll(treeRows(player, pools, pool, new Tree(EDIT + id, ENTRY, false), "Entries"));
        return new AdminPanelRegistry.AdminPage(EDIT + id, pool.name(), AdminIds.display(pool.id()), tabs, rows,
                AdminPanelRegistry.PageLayout.EDITOR).withEditorTabs(
                tab("general", "General", card("Pool", 0, 0, 3, 5), card("Rolls", 3, 0, 3, 5),
                        card("Entries", 0, 5, 6, 15)));
    }

    /**
     * A pool's entries as a list: nested pools open and close in place (▸/▾) and show their entries indented, and
     * the pool and every open nested pool end with a row to add an entry directly.
     */
    static List<AdminPanelRegistry.AdminEntry> treeRows(ServerPlayer player, Map<String, LootPoolData.Pool> pools,
                                                         LootPoolData.Pool root, Tree tree, String section) {
        List<AdminPanelRegistry.AdminEntry> rows = new ArrayList<>();
        addTree(player, pools, root, tree, section, 0, rows, new java.util.HashSet<>());
        return rows;
    }

    private static void addTree(ServerPlayer player, Map<String, LootPoolData.Pool> pools, LootPoolData.Pool pool,
                                Tree tree, String section, int depth, List<AdminPanelRegistry.AdminEntry> rows,
                                java.util.Set<String> seen) {
        if (!seen.add(pool.id().toString()) || depth > LootPoolService.MAX_DEPTH) return;
        boolean hide = tree.hideLava() && depth == 0;
        long total = pool.entries().stream().filter(entry -> !hide || !lavaTab(entry))
                .mapToLong(LootPoolData.Entry::chance).sum();
        if (pool.entries().stream().allMatch(entry -> hide && lavaTab(entry))) rows.add(AdminPanelRegistry.AdminEntry.editor(section,
                indent(depth) + (depth == 0 ? "No entries yet" : "Empty"),
                tree.fishing() && depth == 0 ? "Add the first catch below." : "Add an entry below.", List.of(), List.of()));
        for (int index = 0; index < pool.entries().size(); index++) {
            LootPoolData.Entry entry = pool.entries().get(index);
            if (hide && lavaTab(entry)) continue;
            rows.add(entryRow(player, pools, pool, index, total, tree, section, depth));
            if (entry.kind().equals("pool") && expanded(player, entry.target())) {
                LootPoolData.Pool nested = pools.get(entry.target().toString());
                if (nested != null) addTree(player, pools, nested, tree, section, depth + 1, rows, seen);
            }
        }
        addRows(pool, tree, section, depth, rows);
        seen.remove(pool.id().toString());
    }

    private static String indent(int depth) {
        return "    ".repeat(depth) + (depth > 0 ? "↳ " : "");
    }

    /** The row(s) that add an entry to {@code pool}: what, weight or chance, amount (fishing: conditions, rank). */
    private static void addRows(LootPoolData.Pool pool, Tree tree, String section, int depth,
                                List<AdminPanelRegistry.AdminEntry> rows) {
        boolean pickOne = pool.mode().equals("one");
        String key = "@" + pool.id();
        List<AdminPanelRegistry.AdminAction> actions = List.of(
                new AdminPanelRegistry.AdminAction("loot.quick|" + pool.id(), "Add", false),
                new AdminPanelRegistry.AdminAction("loot.quick_nested|" + pool.id(), "+ Nested pool", false));
        String title = indent(depth) + (depth == 0 ? (tree.fishing() ? "Add a catch" : "Add an entry")
                : "Add to " + pool.name());
        List<AdminPanelRegistry.AdminField> fields = List.of(
                field("what" + key, "Item, currency:…, mount:…, pet:…", tree.fishing() ? "cod" : "diamond", "",
                        whatSuggestions(!tree.fishing())),
                field("roll" + key, rollLabel(pickOne), rollPlaceholder(pickOne), "", List.of()),
                field("amount" + key, "Amount", "1 or 1-3", "", List.of()));
        if (!tree.fishing()) {
            rows.add(AdminPanelRegistry.AdminEntry.editor(section, title, "", fields, actions));
            return;
        }
        rows.add(AdminPanelRegistry.AdminEntry.editor(section, title, "", fields, List.of()));
        List<AdminPanelRegistry.AdminField> options = new ArrayList<>();
        // Fishing conditions belong to nested pools only, one each: it applies to a "+ Nested pool" added here.
        options.add(AdminPanelRegistry.AdminField.select("condition" + key, "Nested pool bites when",
                CONDITION_LABELS.getFirst(), CONDITION_LABELS));
        options.add(AdminPanelRegistry.AdminField.select("rank" + key, "Rank (items)",
                ekuzo.crazyworldprogression.skills.Proficiency.name(ekuzo.crazyworldprogression.skills.Proficiency.NOVICE),
                ekuzo.crazyworldprogression.skills.Proficiency.names()));
        rows.add(AdminPanelRegistry.AdminEntry.editor(section, indent(depth) + "Condition · rank",
                "", options, actions));
    }

    /** Labels of the fishing condition dropdowns, in the order of LootPoolData.Entry's option lists. */
    static final List<String> LIQUID_LABELS = List.of("Any liquid", "Lava");
    static final List<String> TIME_LABELS = List.of("Any time", "Day", "Night");
    static final List<String> WEATHER_LABELS = List.of("Any weather", "Clear", "Rain");

    /** The one condition a nested pool can carry; more are made by nesting a pool in a pool. */
    static final List<String> CONDITION_LABELS = conditionLabels();

    private static List<String> conditionLabels() {
        List<String> labels = new ArrayList<>(List.of("No condition"));
        labels.addAll(TIME_LABELS.subList(1, TIME_LABELS.size()));
        labels.addAll(WEATHER_LABELS.subList(1, WEATHER_LABELS.size()));
        return List.copyOf(labels);
    }

    private static String conditionLabel(LootPoolData.Entry entry) {
        if (!entry.liquid().equals(LootPoolData.Entry.ANY)) return label(LIQUID_LABELS, LootPoolData.Entry.LIQUIDS, entry.liquid());
        if (!entry.time().equals(LootPoolData.Entry.ANY)) return label(TIME_LABELS, LootPoolData.Entry.TIMES, entry.time());
        if (!entry.weather().equals(LootPoolData.Entry.ANY)) return label(WEATHER_LABELS, LootPoolData.Entry.WEATHERS, entry.weather());
        return CONDITION_LABELS.getFirst();
    }

    /** The entry with the condition the label names (no label or "No condition": none). */
    private static LootPoolData.Entry withCondition(LootPoolData.Entry entry, String label) {
        String liquid = LootPoolData.Entry.ANY, time = LootPoolData.Entry.ANY, weather = LootPoolData.Entry.ANY;
        int index = label == null ? -1 : LIQUID_LABELS.indexOf(label);
        if (index > 0) liquid = LootPoolData.Entry.LIQUIDS.get(index);
        index = label == null ? -1 : TIME_LABELS.indexOf(label);
        if (index > 0) time = LootPoolData.Entry.TIMES.get(index);
        index = label == null ? -1 : WEATHER_LABELS.indexOf(label);
        if (index > 0) weather = LootPoolData.Entry.WEATHERS.get(index);
        return entry.when(liquid, time, weather);
    }

    private static String option(List<String> labels, List<String> values, String label) {
        int index = labels.indexOf(label);
        return index < 0 ? LootPoolData.Entry.ANY : values.get(index);
    }

    private static String label(List<String> labels, List<String> values, String value) {
        int index = values.indexOf(value);
        return labels.get(Math.max(0, index));
    }

    /** "lava · night · rain" for a fishing entry; empty without conditions. */
    static String conditions(LootPoolData.Entry entry) {
        List<String> parts = new ArrayList<>();
        if (!entry.liquid().equals(LootPoolData.Entry.ANY))
            parts.add(label(LIQUID_LABELS, LootPoolData.Entry.LIQUIDS, entry.liquid()).toLowerCase(java.util.Locale.ROOT));
        if (!entry.time().equals(LootPoolData.Entry.ANY)) parts.add(entry.time());
        if (!entry.weather().equals(LootPoolData.Entry.ANY)) parts.add(entry.weather());
        return String.join(" · ", parts);
    }

    private static List<String> whatSuggestions(boolean vanilla) {
        List<String> values = new ArrayList<>(itemIds());
        playerCurrencies().forEach(currency -> values.add("currency:" + currency));
        values.addAll(collectibleIds());
        if (vanilla) mobIds().forEach(mob -> values.add("vanilla:" + mob));
        return values;
    }

    private static AdminPanelRegistry.AdminEntry entryRow(ServerPlayer player, Map<String, LootPoolData.Pool> pools,
                                                          LootPoolData.Pool pool, int index, long total, Tree tree,
                                                          String section, int depth) {
        LootPoolData.Entry entry = pool.entries().get(index);
        boolean pickOne = pool.mode().equals("one");
        String odds = pickOne ? "weight " + percentValue(entry.chance()) + " · "
                + (total == 0 ? "0%" : percent(scaledShare(entry.chance(), total)))
                : percent(entry.chance()) + " chance";
        String title;
        String detail;
        List<AdminPanelRegistry.AdminAction> actions = new ArrayList<>();
        String base = pool.id() + "|" + index;
        switch (entry.kind()) {
            case "pool" -> {
                LootPoolData.Pool nested = pools.get(entry.target().toString());
                boolean open = expanded(player, entry.target());
                title = (open ? "▾ " : "▸ ") + (nested == null ? entry.target().toString() : nested.name());
                detail = odds + " · picks 1 of " + (nested == null ? 0 : nested.entries().size());
                actions.add(new AdminPanelRegistry.AdminAction("loot.toggle|" + entry.target(),
                        open ? "Close" : "Open", false));
            }
            case "currency" -> {
                title = "Currency " + AdminIds.display(entry.target());
                detail = odds + " · " + amountLabel(entry);
            }
            case "mount", "pet" -> {
                title = (entry.kind().equals("mount") ? "Mount " : "Pet ") + entry.target();
                detail = odds + " · unlocks it";
            }
            case ekuzo.crazyworldprogression.loot.MobLoot.VANILLA -> {
                title = "Vanilla drops: " + entry.target();
                detail = odds + " · the mob's loot table, rolled with the kill";
            }
            default -> {
                title = entry.target().toString();
                detail = odds + " · " + amountLabel(entry)
                        + (entry.level() > ekuzo.crazyworldprogression.skills.Proficiency.NOVICE ? " · " + ekuzo.crazyworldprogression.skills.Proficiency.name(entry.level()) : "");
            }
        }
        if (tree.fishing() && entry.kind().equals("pool")) {
            String when = conditions(entry);
            detail += when.isEmpty() ? " · no condition" : " · only " + when;
        }
        actions.add(AdminPanelRegistry.AdminAction.navigate("Edit", tree.entryPage() + pool.id() + "/" + index));
        actions.add(new AdminPanelRegistry.AdminAction("loot.up|" + base, "↑", false));
        actions.add(new AdminPanelRegistry.AdminAction("loot.down|" + base, "↓", false));
        actions.add(new AdminPanelRegistry.AdminAction("loot.remove|" + base, "Remove", true));
        return new AdminPanelRegistry.AdminEntry(indent(depth) + title, detail, NORMAL, List.of(), actions, section,
                entry.kind().equals("item") ? new AdminPanelRegistry.EntryPreview("item", entry.target().toString(), 0)
                        : entry.kind().equals("pool") ? new AdminPanelRegistry.EntryPreview("item", "minecraft:chest", 0)
                        : null);
    }

    /** The page a pool's tree is shown on: the fishing location of its fishing pool, or its top pool's editor. */
    static String home(MinecraftServer server, Identifier id) {
        Map<String, LootPoolData.Pool> pools = LootPoolService.all(server);
        Identifier current = id;
        for (int depth = 0; depth <= LootPoolService.MAX_DEPTH; depth++) {
            String fishing = AdminFishingEditor.pageOfPool(server, current);
            if (fishing != null) return fishing;
            var parent = LootPoolService.parents(pools, current).stream().findFirst();
            if (parent.isEmpty()) break;
            current = parent.get().id();
        }
        return EDIT + current;
    }

    /** True when the pool is a fishing pool or nested inside one. */
    static boolean inFishing(MinecraftServer server, Identifier id) {
        return home(server, id).startsWith(AdminFishingEditor.ROOT);
    }

    static AdminPanelRegistry.AdminPage entry(MinecraftServer server, LootPoolData.Pool pool, int index,
                                              List<AdminPanelRegistry.AdminTab> tabs, String pagePrefix) {
        LootPoolData.Entry reward = pool.entries().get(index);
        boolean pickOne = pool.mode().equals("one");
        boolean fishing = inFishing(server, pool.id());
        Map<String, LootPoolData.Pool> pools = LootPoolService.all(server);
        List<AdminPanelRegistry.AdminEntry> rows = new ArrayList<>();
        if (reward.kind().equals("item")) rows.add(new AdminPanelRegistry.AdminEntry("Item preview",
                reward.target().toString(), NORMAL, List.of(), List.of(), "Entry",
                new AdminPanelRegistry.EntryPreview("item", reward.target().toString(), 0)));
        if (reward.kind().equals("item")) rows.add(AdminPanelRegistry.AdminEntry.editor("Entry", "Item",
                "Type to search", List.of(field("target", "Item (type to search)", "minecraft:diamond",
                        reward.target().toString(), itemIds())), List.of()));
        if (reward.kind().equals("currency")) rows.add(AdminPanelRegistry.AdminEntry.editor("Entry", "Currency",
                "Player currency", List.of(field("target", "Currency", "name or mod:name",
                        AdminIds.display(reward.target()), playerCurrencies())), List.of()));
        if (reward.kind().equals("pool")) {
            LootPoolData.Pool nested = pools.get(reward.target().toString());
            if (nested != null) rows.add(AdminPanelRegistry.AdminEntry.editor("Entry", "Nested pool",
                    "Picks one of its own entries. Open it in the list to add entries.",
                    List.of(field("nested_name", "Name", "Rare fish", nested.name(), List.of())), List.of()));
        }
        boolean topPool = fishing && AdminFishingEditor.pageOfPool(server, pool.id()) != null;
        long total = pool.entries().stream().filter(entry -> !topPool || !lavaTab(entry))
                .mapToLong(LootPoolData.Entry::chance).sum();
        rows.add(AdminPanelRegistry.AdminEntry.editor("Roll", pickOne ? "Weight" : "Chance",
                pickOne ? "Odds: weight ÷ total weight (" + percentValue((int) Math.min(Integer.MAX_VALUE, total))
                        + "), now " + (total == 0 ? "0%" : percent(scaledShare(reward.chance(), total))) + "."
                        : "100% always drops. Each entry rolls on its own.",
                List.of(field("chance", rollLabel(pickOne), pickOne ? "1" : "25", percentValue(reward.chance()),
                        List.of())), List.of()));
        if (fishing && reward.kind().equals("pool")) rows.add(AdminPanelRegistry.AdminEntry.editor("Bites when",
                "Condition", "This nested pool and everything in it only bites when this is true. For a second "
                + "condition, nest another pool inside it.",
                List.of(AdminPanelRegistry.AdminField.select("condition", "Bites when",
                        conditionLabel(reward), CONDITION_LABELS)), List.of()));
        if (!reward.kind().equals("pool") && !reward.kind().equals("mount") && !reward.kind().equals("pet")
                && !reward.kind().equals(ekuzo.crazyworldprogression.loot.MobLoot.VANILLA))
            rows.add(AdminPanelRegistry.AdminEntry.editor("Amount", "Amount",
                "A whole number between Min and Max, both included.",
                List.of(field("min", "Min", "1", Integer.toString(reward.min()), List.of()),
                        field("max", "Max", "1", Integer.toString(reward.max()), List.of())), List.of()));
        if (reward.kind().equals("item") && fishing) rows.add(AdminPanelRegistry.AdminEntry.editor("Proficiency",
                "Rank", "The fishing proficiency needed to catch it (1 Novice to 5 Master); it also sets the fishing XP.",
                List.of(AdminPanelRegistry.AdminField.select("level", "Rank", ekuzo.crazyworldprogression.skills.Proficiency.name(reward.level()), ekuzo.crazyworldprogression.skills.Proficiency.names())),
                List.of()));
        if (reward.kind().equals("item")) rows.add(AdminPanelRegistry.AdminEntry.editor("Announcement",
                "Show in chat", "Off by default. When on, chat shows \"<player> just got <item>\" to everyone.",
                List.of(AdminPanelRegistry.AdminField.select("show_in_chat", "Show in chat",
                        reward.showInChat() ? "Yes" : "No", List.of("No", "Yes"))), List.of()));
        rows.add(AdminPanelRegistry.AdminEntry.editor("Actions", "Save entry", "Changes are saved to this world.",
                List.of(), List.of(new AdminPanelRegistry.AdminAction("loot.entry.save|" + pool.id() + "|" + index,
                                "Save", false),
                        AdminPanelRegistry.AdminAction.navigate("Back", home(server, pool.id())))));
        String name = reward.kind().equals("pool") ? "nested pool"
                : reward.kind().equals(ekuzo.crazyworldprogression.loot.MobLoot.VANILLA) ? "vanilla drops" : reward.kind();
        return new AdminPanelRegistry.AdminPage(pagePrefix + pool.id() + "/" + index, "Edit " + name,
                pool.name() + " · entry " + (index + 1), tabs, rows, AdminPanelRegistry.PageLayout.EDITOR).withEditorTabs(
                tab("general", "General", card("Entry", 0, 0, 3, 7), card("Roll", 3, 0, 3, 5),
                        card("Amount", 3, 5, 3, 5), card("Bites when", 0, 10, 6, 5), card("Proficiency", 0, 15, 3, 5),
                        card("Announcement", 3, 15, 3, 5)));
    }

    /** Parses an add row's "what": an item, currency:<id>, mount:<id>, pet:<id> or vanilla:<mob>. */
    private static LootPoolData.Entry parseWhat(String raw, int roll, String amountText, int rank, boolean fishing) {
        String value = raw == null ? "" : raw.trim();
        if (value.isEmpty()) throw new IllegalArgumentException("Enter what to add, such as diamond");
        String lower = value.toLowerCase(java.util.Locale.ROOT);
        int colon = lower.indexOf(':');
        String prefix = colon < 0 ? "" : lower.substring(0, colon);
        String rest = colon < 0 ? "" : value.substring(colon + 1).trim();
        switch (prefix) {
            case "currency" -> {
                int[] amount = amount(amountText);
                return new LootPoolData.Entry("currency", AdminIds.reference(rest, playerCurrencyIds()), roll, 1,
                        amount[0], amount[1]);
            }
            case "mount", "pet" -> {
                Identifier target = Identifier.tryParse(rest.toLowerCase(java.util.Locale.ROOT));
                if (target == null || !ekuzo.crazyworldprogression.collectibles.Collectibles.exists(prefix, target))
                    throw new IllegalArgumentException("Unknown " + prefix + ": " + rest);
                return new LootPoolData.Entry(prefix, target, roll, 1, 1, 1);
            }
            case "vanilla", "mob" -> {
                if (fishing) throw new IllegalArgumentException("Vanilla mob drops can't be caught by fishing");
                Identifier mob = Identifier.tryParse(rest.toLowerCase(java.util.Locale.ROOT));
                if (mob == null || BuiltInRegistries.ENTITY_TYPE.getOptional(mob).isEmpty())
                    throw new IllegalArgumentException("Unknown mob: " + rest);
                return new LootPoolData.Entry(ekuzo.crazyworldprogression.loot.MobLoot.VANILLA,
                        ekuzo.crazyworldprogression.loot.MobLoot.lootTable(mob), roll, 1, 1, 1);
            }
            default -> {
                Identifier item = itemId(value);
                int[] amount = amount(amountText);
                return new LootPoolData.Entry("item", item, roll, 1, amount[0], amount[1], false, 0,
                        fishing ? rank : 0);
            }
        }
    }

    /** The new-entry actions of a tree's add rows; they refresh the page they came from. */
    private static AdminPanelRegistry.ActionResult quickAction(ServerPlayer player, String action, Identifier id,
                                                               Map<String, String> values) {
        MinecraftServer server = player.level().getServer();
        LootPoolData.Pool pool = require(server, id);
        List<LootPoolData.Entry> entries = new ArrayList<>(pool.entries());
        requireRoom(entries);
        String key = "@" + id;
        boolean fishing = inFishing(server, id);
        int roll = roll(values.get("roll" + key), pool);
        if (action.equals("loot.quick_nested")) {
            Map<String, LootPoolData.Pool> pools = LootPoolService.all(server);
            if (depth(pools, id) >= LootPoolService.MAX_DEPTH)
                throw new IllegalArgumentException("Pools can nest at most " + LootPoolService.MAX_DEPTH + " levels");
            Identifier nestedId = LootPoolService.nestedId(pools, id);
            LootPoolService.save(server, new LootPoolData.Pool(nestedId,
                    "Nested pool " + nestedId.getPath().substring(nestedId.getPath().lastIndexOf('_') + 1), "one",
                    List.of()));
            entries.add(fishing ? withCondition(new LootPoolData.Entry("pool", nestedId, roll, 1, 1, 1),
                    values.get("condition" + key)) : new LootPoolData.Entry("pool", nestedId, roll, 1, 1, 1));
            try {
                saveEntries(server, pool, entries);
            } catch (IllegalArgumentException exception) {
                LootPoolService.deleteIfUnused(server, nestedId);
                throw exception;
            }
            setExpanded(player, nestedId, true);
            return AdminPanelRegistry.ActionResult.success("Added a nested pool; add its entries in its row");
        }
        int rank = fishing && values.containsKey("rank" + key) ? level(values.get("rank" + key)) : 0;
        LootPoolData.Entry entry = parseWhat(values.get("what" + key), roll, values.get("amount" + key), rank, fishing);
        entries.add(entry);
        saveEntries(server, pool, entries);
        return AdminPanelRegistry.ActionResult.success("Added " + entry.target());
    }

    static AdminPanelRegistry.ActionResult action(ServerPlayer player, String actionId, Map<String, String> values) {
        MinecraftServer server = player.level().getServer();
        if (actionId.equals("loot.mob_attach")) {
            Identifier mob = Identifier.tryParse(values.getOrDefault("mob", "").trim());
            String poolText = values.getOrDefault("pool", "").trim();
            if (mob == null) throw new IllegalArgumentException("Enter a mob, such as minecraft:zombie");
            Identifier pool = poolText.isEmpty() ? null : AdminIds.reference(poolText,
                    LootPoolService.all(server).values().stream().map(LootPoolData.Pool::id).toList());
            ekuzo.crazyworldprogression.loot.MobLoot.attach(server, mob, pool);
            return AdminPanelRegistry.ActionResult.success(pool == null ? mob + " drops nothing now"
                    : mob + " now drops " + pool, MOBS);
        }
        if (actionId.startsWith("loot.mob_reset|")) {
            Identifier mob = Identifier.parse(actionId.substring("loot.mob_reset|".length()));
            Identifier pool = ekuzo.crazyworldprogression.loot.MobLoot.reset(server, mob);
            return AdminPanelRegistry.ActionResult.success("Reset " + mob + " to its vanilla drops", EDIT + pool);
        }
        if (actionId.equals("loot.create")) {
            Identifier id = AdminIds.createAvailable(values.get("id"),
                    LootPoolService.all(server).values().stream().map(LootPoolData.Pool::id).toList());
            if (LootPoolService.get(server, id) != null) throw new IllegalArgumentException("Loot pool already exists: " + id);
            String name = values.getOrDefault("name", "").trim();
            LootPoolService.save(server, new LootPoolData.Pool(id, name.isEmpty() ? id.getPath() : name, "all", List.of()));
            return AdminPanelRegistry.ActionResult.success("Created loot pool " + id, EDIT + id);
        }
        String[] parts = actionId.split("\\|");
        if (parts.length < 2) throw new IllegalArgumentException("Unknown loot action");
        Identifier id = parse(parts[1]);
        if (parts[0].equals("loot.toggle")) {
            setExpanded(player, id, !expanded(player, id));
            return new AdminPanelRegistry.ActionResult("", false, "", true);
        }
        if (parts[0].equals("loot.quick") || parts[0].equals("loot.quick_nested"))
            return quickAction(player, parts[0], id, values);
        LootPoolData.Pool pool = require(server, id);
        List<LootPoolData.Entry> entries = new ArrayList<>(pool.entries());
        switch (parts[0]) {
            case "loot.delete" -> {
                LootPoolService.delete(server, id);
                return AdminPanelRegistry.ActionResult.success("Deleted loot pool " + id, ROOT);
            }
            case "loot.save" -> {
                String name = values.getOrDefault("name", pool.name()).trim();
                LootPoolService.save(server, new LootPoolData.Pool(id, name, pool.mode(), pool.entries()));
                return AdminPanelRegistry.ActionResult.success("Saved " + name, EDIT + id);
            }
            case "loot.add_item" -> {
                Identifier item = itemId(values.get("add_item"));
                int[] amount = amount(values.get("add_amount"));
                entries.add(new LootPoolData.Entry("item", item, roll(values.get("add_chance"), pool), 1,
                        amount[0], amount[1], false, 0, level(values.get("add_level"))));
                saveEntries(server, pool, entries);
                return AdminPanelRegistry.ActionResult.success("Added " + item, EDIT + id);
            }
            case "loot.add_collectible" -> {
                String value = values.getOrDefault("add_collectible", "").trim();
                int colon = value.indexOf(':');
                String kind = colon < 0 ? "" : value.substring(0, colon);
                Identifier target = colon < 0 ? null : Identifier.tryParse(value.substring(colon + 1));
                if (target == null || !ekuzo.crazyworldprogression.collectibles.Collectibles.exists(kind, target))
                    throw new IllegalArgumentException("Pick a mount or pet, such as " + collectibleIds().getFirst());
                entries.add(new LootPoolData.Entry(kind, target, roll(values.get("collectible_chance"), pool), 1, 1, 1));
                saveEntries(server, pool, entries);
                return AdminPanelRegistry.ActionResult.success("Added " + kind + " " + target, EDIT + id);
            }
            case "loot.add_vanilla" -> {
                requireRoom(entries);
                Identifier mob = Identifier.tryParse(values.getOrDefault("vanilla_mob", "").trim().toLowerCase(java.util.Locale.ROOT));
                if (mob == null || BuiltInRegistries.ENTITY_TYPE.getOptional(mob).isEmpty())
                    throw new IllegalArgumentException("Enter a mob, such as minecraft:zombie");
                Identifier table = ekuzo.crazyworldprogression.loot.MobLoot.lootTable(mob);
                entries.add(new LootPoolData.Entry(ekuzo.crazyworldprogression.loot.MobLoot.VANILLA, table,
                        roll(values.get("vanilla_chance"), pool), 1, 1, 1));
                saveEntries(server, pool, entries);
                return AdminPanelRegistry.ActionResult.success("Added the vanilla drops of " + mob, EDIT + id);
            }
            case "loot.add_currency" -> {
                Identifier currency = AdminIds.reference(values.get("add_currency"), playerCurrencyIds());
                int[] amount = amount(values.get("currency_amount"));
                entries.add(new LootPoolData.Entry("currency", currency, roll(values.get("currency_chance"), pool), 1,
                        amount[0], amount[1]));
                saveEntries(server, pool, entries);
                return AdminPanelRegistry.ActionResult.success("Added currency " + currency, EDIT + id);
            }
            case "loot.add_nested" -> {
                requireRoom(entries);
                Map<String, LootPoolData.Pool> pools = LootPoolService.all(server);
                if (depth(pools, id) >= LootPoolService.MAX_DEPTH)
                    throw new IllegalArgumentException("Pools can nest at most " + LootPoolService.MAX_DEPTH + " levels");
                Identifier nestedId = LootPoolService.nestedId(pools, id);
                int chance = roll(values.get("nested_chance"), pool);
                LootPoolService.save(server, new LootPoolData.Pool(nestedId,
                        "Nested pool " + nestedId.getPath().substring(nestedId.getPath().lastIndexOf('_') + 1), "one",
                        List.of()));
                entries.add(new LootPoolData.Entry("pool", nestedId, chance, 1, 1, 1));
                try {
                    saveEntries(server, pool, entries);
                } catch (IllegalArgumentException exception) {
                    LootPoolService.deleteIfUnused(server, nestedId);
                    throw exception;
                }
                return AdminPanelRegistry.ActionResult.success("Added a nested pool. Add the entries it picks from.",
                        EDIT + nestedId);
            }
            default -> { }
        }
        if (parts.length != 3) throw new IllegalArgumentException("Invalid entry action");
        Integer parsedIndex = parseIndex(parts[2]);
        if (parsedIndex == null || parsedIndex >= entries.size()) throw new IllegalArgumentException("Entry no longer exists");
        int index = parsedIndex;
        LootPoolData.Entry old = entries.get(index);
        switch (parts[0]) {
            case "loot.remove" -> {
                entries.remove(index);
                saveEntries(server, pool, entries);
                if (old.kind().equals("pool")) LootPoolService.deleteIfUnused(server, old.target());
                return AdminPanelRegistry.ActionResult.success("Removed entry");
            }
            case "loot.chat" -> {
                if (!old.kind().equals("item")) throw new IllegalArgumentException("Only items can be announced in chat");
                entries.set(index, new LootPoolData.Entry(old.kind(), old.target(), old.chance(), old.weight(),
                        old.min(), old.max(), !old.showInChat(), old.xpPerItem(), old.level())
                        .when(old.liquid(), old.time(), old.weather()));
                saveEntries(server, pool, entries);
                return AdminPanelRegistry.ActionResult.success(old.showInChat()
                        ? "Chat announcement off for " + old.target() : "Chat announcement on for " + old.target());
            }
            case "loot.up" -> { if (index > 0) Collections.swap(entries, index, index - 1); }
            case "loot.down" -> { if (index < entries.size() - 1) Collections.swap(entries, index, index + 1); }
            case "loot.entry.save" -> {
                Identifier target = switch (old.kind()) {
                    case "item" -> itemId(values.getOrDefault("target", old.target().toString()));
                    case "currency" -> AdminIds.reference(values.getOrDefault("target", old.target().toString()),
                            playerCurrencyIds());
                    default -> old.target();
                };
                int chance = values.containsKey("chance") ? roll(values.get("chance"), pool) : old.chance();
                int min = values.containsKey("min") ? number(values.get("min"), "Min") : old.min();
                int max = values.containsKey("max") ? number(values.get("max"), "Max") : old.max();
                boolean showInChat = values.containsKey("show_in_chat")
                        ? "Yes".equals(values.get("show_in_chat")) : old.showInChat();
                int xp = old.xpPerItem();
                int level = old.kind().equals("item") && values.containsKey("level")
                        ? level(values.get("level")) : old.level();
                entries.set(index, new LootPoolData.Entry(old.kind(), target, chance, old.weight(), min, max,
                        showInChat, xp, level).when(old.liquid(), old.time(), old.weather()));
                if (old.kind().equals("pool") && values.containsKey("condition"))
                    entries.set(index, withCondition(entries.get(index), values.get("condition")));
                saveEntries(server, pool, entries);
                if (old.kind().equals("pool") && values.containsKey("nested_name")) {
                    LootPoolData.Pool nested = LootPoolService.get(server, old.target());
                    String name = values.get("nested_name").trim();
                    if (nested != null && !name.isEmpty() && !name.equals(nested.name()))
                        LootPoolService.save(server, new LootPoolData.Pool(nested.id(), name, nested.mode(), nested.entries()));
                }
                return AdminPanelRegistry.ActionResult.success("Saved entry", home(server, id));
            }
            default -> throw new IllegalArgumentException("Unknown loot action");
        }
        saveEntries(server, pool, entries);
        return AdminPanelRegistry.ActionResult.success("Moved entry");
    }

    private static void saveEntries(MinecraftServer server, LootPoolData.Pool pool, List<LootPoolData.Entry> entries) {
        LootPoolService.save(server, new LootPoolData.Pool(pool.id(), pool.name(), pool.mode(), entries));
    }

    private static void requireRoom(List<LootPoolData.Entry> entries) {
        if (entries.size() >= 128) throw new IllegalArgumentException("A pool can hold at most 128 entries");
    }

    private static String backPage(Map<String, LootPoolData.Pool> pools, Identifier id) {
        return LootPoolService.parents(pools, id).stream().findFirst()
                .map(parent -> EDIT + parent.id()).orElse(ROOT);
    }

    private static int depth(Map<String, LootPoolData.Pool> pools, Identifier id) {
        int depth = 0;
        Identifier current = id;
        while (depth <= LootPoolService.MAX_DEPTH) {
            var parent = LootPoolService.parents(pools, current).stream().findFirst();
            if (parent.isEmpty()) break;
            current = parent.get().id();
            depth++;
        }
        return depth;
    }

    private static LootPoolData.Pool require(MinecraftServer server, Identifier id) {
        LootPoolData.Pool pool = LootPoolService.get(server, id);
        if (pool == null) throw new IllegalArgumentException("Unknown loot pool " + id);
        return pool;
    }

    private static List<String> itemIds() {
        return BuiltInRegistries.ITEM.keySet().stream().map(Object::toString)
                .filter(value -> !value.equals("minecraft:air")).sorted().toList();
    }

    /** Mobs with a vanilla loot table. */
    private static List<String> mobIds() {
        return BuiltInRegistries.ENTITY_TYPE.keySet().stream()
                .filter(id -> !ekuzo.crazyworldprogression.loot.MobLoot.tableItems(
                        ekuzo.crazyworldprogression.loot.MobLoot.lootTable(id)).isEmpty())
                .map(Object::toString).sorted().toList();
    }

    private static List<String> playerCurrencies() {
        return playerCurrencyIds().stream().map(AdminIds::display).sorted().toList();
    }

    private static List<Identifier> playerCurrencyIds() {
        return CurrencyRegistry.values().stream()
                .filter(value -> value.scope() == CurrencyDefinition.CurrencyScope.PLAYER)
                .map(CurrencyDefinition::id).toList();
    }

    /** Accepts "diamond" as well as "minecraft:diamond". */
    private static Identifier itemId(String value) {
        if (value == null || value.isBlank()) throw new IllegalArgumentException("Choose an item first");
        Identifier id = Identifier.tryParse(value.trim().toLowerCase(java.util.Locale.ROOT));
        if (id == null || BuiltInRegistries.ITEM.getOptional(id).isEmpty() || id.toString().equals("minecraft:air"))
            throw new IllegalArgumentException("Unknown item: " + value.trim());
        return id;
    }

    private static Identifier parse(String value) {
        return AdminIds.create(value);
    }

    private static Integer parseIndex(String value) {
        try {
            int index = Integer.parseInt(value);
            return index < 0 ? null : index;
        } catch (NumberFormatException exception) {
            return null;
        }
    }

    /** Parses "3" or "1-3" (also with an en dash); blank means 1. */
    static int[] amount(String value) {
        if (value == null || value.isBlank()) return new int[]{1, 1};
        String[] range = value.trim().split("\\s*[-–]\\s*");
        try {
            int min = Integer.parseInt(range[0]);
            int max = range.length > 1 ? Integer.parseInt(range[1]) : min;
            if (range.length > 2 || min < 1 || max < min) throw new NumberFormatException();
            return new int[]{min, max};
        } catch (NumberFormatException exception) {
            throw new IllegalArgumentException("Amount must be a number like 2 or a range like 1-3");
        }
    }

    private static int number(String value, String label) {
        try { return Integer.parseInt(value.trim()); }
        catch (RuntimeException exception) { throw new IllegalArgumentException(label + " must be a whole number"); }
    }

    /** A rank picked in the dropdown (Novice to Master). */
    private static int level(String value) { return ekuzo.crazyworldprogression.skills.Proficiency.parse(value); }

    /**
     * The roll value of a new or edited entry: a chance in an every-entry pool, a weight in a pick-one (nested) pool.
     * Both are stored in the entry's chance in hundredths, so existing pools keep their odds.
     */
    static int roll(String value, LootPoolData.Pool pool) {
        return pool.mode().equals("one") ? weight(value) : chance(value);
    }

    /** Blank means 1. A weight from 0 to 10000 with up to two decimals, stored in hundredths. */
    static int weight(String value) {
        if (value == null || value.isBlank()) return 100;
        try {
            int weight = new BigDecimal(value.trim().replace(',', '.')).movePointRight(2).intValueExact();
            if (weight < 0 || weight > LootPoolService.MAX_WEIGHT) throw new ArithmeticException();
            return weight;
        } catch (RuntimeException exception) {
            throw new IllegalArgumentException("Weight must be a number from 0 to 10000, like 1, 5 or 2.5");
        }
    }

    private static String rollLabel(boolean pickOne) {
        return pickOne ? "Weight" : "Chance %";
    }

    private static String rollPlaceholder(boolean pickOne) {
        return pickOne ? "1" : "100";
    }

    /** Blank means 100%. Accepts up to two decimals and an optional % sign. */
    static int chance(String value) {
        if (value == null || value.isBlank()) return 10000;
        try {
            int chance = new BigDecimal(value.trim().replace("%", "").replace(',', '.').trim())
                    .movePointRight(2).intValueExact();
            if (chance < 0 || chance > 10000) throw new ArithmeticException();
            return chance;
        } catch (RuntimeException exception) {
            throw new IllegalArgumentException("Chance must be a percentage from 0 to 100, like 25 or 2.5");
        }
    }

    private static int scaledShare(int chance, long total) {
        return (int) Math.round(chance * 10000.0 / total);
    }

    private static String percentValue(int chance) {
        return BigDecimal.valueOf(chance, 2).stripTrailingZeros().toPlainString();
    }

    private static String percent(int chance) {
        return BigDecimal.valueOf(chance, 2).setScale(2, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString() + "%";
    }

    private static String amountLabel(LootPoolData.Entry entry) {
        return "×" + entry.min() + (entry.max() == entry.min() ? "" : "–" + entry.max());
    }

    private static String countLabel(int count) {
        return count == 1 ? "1 entry" : count + " entries";
    }

    /** "mount:<id>" and "pet:<id>" for every registered mount and pet. */
    private static List<String> collectibleIds() {
        List<String> ids = new ArrayList<>();
        ekuzo.crazyworldprogression.collectibles.Collectibles.mounts().forEach(mount -> ids.add("mount:" + mount.id()));
        ekuzo.crazyworldprogression.collectibles.Collectibles.pets().forEach(pet -> ids.add("pet:" + pet.id()));
        return ids;
    }

    private static AdminPanelRegistry.AdminField field(String id, String label, String placeholder,
                                                       String initial, List<String> suggestions) {
        return new AdminPanelRegistry.AdminField(id, label, placeholder, initial, 128, suggestions);
    }
}
