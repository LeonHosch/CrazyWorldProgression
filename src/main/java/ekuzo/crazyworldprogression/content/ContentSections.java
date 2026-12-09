package ekuzo.crazyworldprogression.content;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Every kind of content that content packs carry, in the order an import writes them: what other content points to
 * comes first (loot pools before the fishing rules and mob templates that roll them, pockets before their portals,
 * scripts before the quests and dialogs that run them).
 */
public final class ContentSections {
    private static final Map<String, ContentSection> SECTIONS = new LinkedHashMap<>();
    private static boolean defaultsRegistered;

    private ContentSections() { }

    /** Adds a kind of content; another mod may add its own after CWP's. */
    public static synchronized void register(ContentSection section) {
        if (SECTIONS.putIfAbsent(section.kind(), section) != null)
            throw new IllegalArgumentException("Content kind already registered: " + section.kind());
    }

    public static synchronized List<ContentSection> all() {
        registerDefaults();
        return Collections.unmodifiableList(new ArrayList<>(SECTIONS.values()));
    }

    /** Sections whose part of CWP is on. */
    public static List<ContentSection> enabled() {
        return all().stream().filter(ContentSection::enabled).toList();
    }

    public static synchronized ContentSection get(String kind) {
        registerDefaults();
        return SECTIONS.get(kind);
    }

    private static void registerDefaults() {
        if (defaultsRegistered) return;
        defaultsRegistered = true;
        List<ContentSection> defaults = new ArrayList<>();
        defaults.add(ekuzo.crazyworldprogression.loot.LootContent.pools());
        defaults.addAll(ekuzo.crazyworldprogression.reforge.ReforgeContent.sections());
        defaults.add(ekuzo.crazyworldprogression.cooking.CookingContent.recipes());
        defaults.add(ekuzo.crazyworldprogression.fletching.FletchingContent.recipes());
        defaults.add(ekuzo.crazyworldprogression.farming.CrossbreedingContent.recipes());
        defaults.add(ekuzo.crazyworldprogression.smithing.SmithingContent.tiers());
        defaults.add(ekuzo.crazyworldprogression.buildings.BuildingContent.buildings());
        defaults.add(ekuzo.crazyworldprogression.mobforge.MobForgeContent.templates());
        defaults.add(ekuzo.crazyworldprogression.portals.PocketContent.pockets());
        defaults.add(ekuzo.crazyworldprogression.portals.PocketContent.portals());
        defaults.addAll(ekuzo.crazyworldprogression.loot.LootContent.fishingAndMobs());
        defaults.add(ekuzo.crazyworldprogression.encounter.BossEncounterContent.encounters());
        defaults.add(ekuzo.crazyworldprogression.mobforge.MobForgeContent.scripts());
        defaults.addAll(StoryContent.sections());
        // CWP's own kinds come first; a mod that registered earlier keeps its kinds after them.
        Map<String, ContentSection> others = new LinkedHashMap<>(SECTIONS);
        SECTIONS.clear();
        for (ContentSection section : defaults) SECTIONS.put(section.kind(), section);
        others.forEach(SECTIONS::putIfAbsent);
    }
}
