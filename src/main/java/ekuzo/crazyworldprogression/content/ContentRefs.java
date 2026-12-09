package ekuzo.crazyworldprogression.content;

import java.util.ArrayList;
import java.util.List;

/** How references between pieces of content are followed while exporting and changed while importing. */
public final class ContentRefs {
    private ContentRefs() { }

    /** Gives the ID a reference should point to: the same ID, or the new ID of content renamed by an import. */
    @FunctionalInterface
    public interface Mapper {
        String map(String kind, String id);

        /** Tries each kind in turn (a quest's dungeon may be a portal or a pocket); the first that changes wins. */
        default String mapAny(String id, String... kinds) {
            for (String kind : kinds) {
                String mapped = map(kind, id);
                if (!mapped.equals(id)) return mapped;
            }
            return id;
        }

        Mapper IDENTITY = (kind, id) -> id;
    }

    public record Ref(String kind, String id) { }

    /** A mapper that changes nothing and records every reference it was asked about. */
    public static final class Recorder implements Mapper {
        private final List<Ref> refs = new ArrayList<>();

        @Override public String map(String kind, String id) {
            if (id != null && !id.isBlank()) refs.add(new Ref(kind, id));
            return id;
        }

        public List<Ref> refs() { return refs; }
    }
}
