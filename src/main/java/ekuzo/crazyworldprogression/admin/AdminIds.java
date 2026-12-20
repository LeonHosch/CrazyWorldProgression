package ekuzo.crazyworldprogression.admin;

import ekuzo.crazyworldprogression.CrazyWorldProgression;
import net.minecraft.resources.Identifier;

import java.util.Collection;
import java.util.List;

/**
 * IDs in CWP's admin panel. Everything built in the panel gets its ID from the first name it is given
 * ({@link #fromName}, rule in {@link ekuzo.crazyworldprogression.config.Ids}); the builder never types one and it never
 * changes. Plain names are shown; persisted IDs remain fully namespaced.
 */
public final class AdminIds {
    private AdminIds() { }

    /** A new ID in CWP's namespace made from a name, unique among {@code existing} (compared by path). */
    public static Identifier fromName(String name, Collection<Identifier> existing) {
        return fromName(CrazyWorldProgression.MOD_ID, name, existing);
    }

    /** A new ID in the given namespace made from a name, unique among {@code existing} (compared by path). */
    public static Identifier fromName(String namespace, String name, Collection<Identifier> existing) {
        java.util.Set<String> paths = new java.util.HashSet<>();
        existing.forEach(id -> paths.add(id.getPath()));
        return Identifier.fromNamespaceAndPath(namespace,
                ekuzo.crazyworldprogression.config.Ids.unique(ekuzo.crazyworldprogression.config.Ids.requireName(name), paths::contains));
    }

    /** A new plain ID (no namespace) made from a name, unique among {@code existing}. */
    public static String plainFromName(String name, Collection<String> existing) {
        java.util.Set<String> taken = new java.util.HashSet<>(existing);
        return ekuzo.crazyworldprogression.config.Ids.unique(ekuzo.crazyworldprogression.config.Ids.requireName(name), taken::contains);
    }

    public static Identifier create(String raw) {
        String value = required(raw);
        Identifier id = Identifier.tryParse(value.contains(":") ? value
                : CrazyWorldProgression.MOD_ID + ":" + value);
        if (id == null) throw new IllegalArgumentException("Invalid ID: " + value);
        return id;
    }

    public static Identifier reference(String raw, Collection<Identifier> existing) {
        String value = required(raw);
        if (value.contains(":")) return create(value);
        List<Identifier> matches = existing.stream().filter(id -> id.getPath().equals(value)).distinct().toList();
        if (matches.size() == 1) return matches.getFirst();
        if (matches.size() > 1)
            throw new IllegalArgumentException("Several IDs use '" + value + "'. Enter mod:name to choose one.");
        return create(value);
    }

    static Identifier createAvailable(String raw, Collection<Identifier> existing) {
        Identifier id = create(raw);
        boolean bare = raw != null && !raw.contains(":");
        if (existing.stream().anyMatch(previous -> previous.equals(id)
                || bare && previous.getPath().equals(id.getPath())))
            throw new IllegalArgumentException("ID already exists: " + raw.trim());
        return id;
    }

    public static String display(Identifier id) {
        return id.getNamespace().equals(CrazyWorldProgression.MOD_ID) || id.getNamespace().equals("cwp")
                ? id.getPath() : id.toString();
    }

    private static String required(String raw) {
        String value = raw == null ? "" : raw.trim();
        if (value.isEmpty()) throw new IllegalArgumentException("Enter an ID");
        return value;
    }
}
