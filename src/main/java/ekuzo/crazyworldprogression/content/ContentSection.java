package ekuzo.crazyworldprogression.content;

import net.minecraft.server.MinecraftServer;

import java.io.IOException;
import java.util.List;

/**
 * One kind of content that can travel in a content pack (loot pools, quests, pockets, ...). Sections are registered
 * in {@link ContentSections} in the order an import writes them, so content that others point to is written first.
 */
public abstract class ContentSection {
    private final String kind;
    private final String label;

    protected ContentSection(String kind, String label) {
        this.kind = kind;
        this.label = label;
    }

    /** Stable name, also the folder inside a pack: loot_pool, quest, pocket, ... */
    public final String kind() { return kind; }

    /** Plural name for messages: "loot pools". */
    public final String label() { return label; }

    /** Whether this part of CWP is switched on; sections of parts that are off are left out. */
    public boolean enabled() { return true; }

    /** Every entry of this kind on this server. Entries that cannot be exported right now are skipped with a note. */
    public abstract List<ContentEntry> exportAll(MinecraftServer server, List<String> notes) throws IOException;

    /** True when the ID is in use on this server even without an exportable entry (a pocket being saved). */
    public boolean taken(MinecraftServer server, String id) { return false; }

    /** One entry on this server, or null when there is none with this ID. */
    public abstract ContentEntry export(MinecraftServer server, String id) throws IOException;

    /** The ID of an entry read from a pack, from its files ({@code baseName} is the file name without extension). */
    public abstract String readId(String baseName, ContentEntry files);

    /**
     * The entry under {@code newId} (the same when it keeps its ID) with every reference to other content passed
     * through {@code mapper}. Also called with a {@link ContentRefs.Recorder} to find what an entry uses.
     */
    public abstract ContentEntry rewrite(ContentEntry entry, String newId, ContentRefs.Mapper mapper);

    /** Throws IllegalArgumentException when the entry cannot be read; called before anything is written. */
    public abstract void check(MinecraftServer server, ContentEntry entry);

    /** Writes new entries of this kind; problems with single entries go to {@code notes}. */
    public abstract void write(MinecraftServer server, List<ContentEntry> entries, List<String> notes) throws IOException;

    /** Called once after every section was written (pockets attach their scripts here). */
    public void finish(MinecraftServer server, List<String> notes) { }

    /**
     * False for content whose ID is not a name (a mob's loot assignment, a fishing place): a different entry with
     * the same ID is then skipped instead of being imported under a numbered ID.
     */
    public boolean renamable() { return true; }

    /** The numbered ID for a taken one: fire_boss becomes fire_boss_2, fire_boss_3, ... */
    public String numbered(String id, int number) { return id + "_" + number; }

    /** True when both entries mean the same content (same files, or the same data written differently). */
    public boolean same(ContentEntry a, ContentEntry b) { return a.sameBytes(b); }

    /** What an entry points to. */
    public final List<ContentRefs.Ref> references(ContentEntry entry) {
        ContentRefs.Recorder recorder = new ContentRefs.Recorder();
        rewrite(entry, entry.id(), recorder);
        return recorder.refs();
    }
}
