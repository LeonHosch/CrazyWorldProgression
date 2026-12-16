package ekuzo.crazyworldprogression.portals;

import it.unimi.dsi.fastutil.shorts.ShortSet;

/**
 * Implemented by every chunk section (see the LevelChunkSectionMixin). Whoever writes a whole section from a known
 * source (an instance build: the pocket; a script building swapped in: the pocket plus that building) tracks it with
 * a content key that says what it holds. From then on every block change in it remembers its position (see
 * {@link PocketSnapshot#index}), up to {@link #MAX_CHANGES}.
 * <ul>
 *   <li>A wipe puts back only those positions, and rewrites a whole section only when it changed in more places than
 *       that or holds something else than the pocket.</li>
 *   <li>A script building swaps a section in one step only while it holds exactly what the building expects there
 *       (same content key, no changes).</li>
 * </ul>
 * Sections loaded from disk or made any other way are not tracked, so they always take the slow, safe way.
 */
public interface TrackedSection {
    /** Changed positions remembered per section; beyond this the whole section is rewritten on a wipe. */
    int MAX_CHANGES = 512;

    /** Starts tracking with no changes; content says what the section holds now (compared with equals). */
    void cwp$track(Object content);

    /** What the section held when it was tracked, or null. */
    Object cwp$content();

    boolean cwp$tracked();

    /** True when it changed in more than {@link #MAX_CHANGES} places since it was tracked. */
    boolean cwp$overflowed();

    /** Positions changed since it was tracked; null when none (or when overflowed). */
    ShortSet cwp$changes();

    static TrackedSection of(Object section) {
        return section instanceof TrackedSection tracked ? tracked : null;
    }

    static void track(Object section, Object content) {
        if (section instanceof TrackedSection tracked) tracked.cwp$track(content);
    }

    /** True when the section is tracked with this content and nothing in it changed since. */
    static boolean holds(Object section, Object content) {
        return content != null && section instanceof TrackedSection tracked && tracked.cwp$tracked()
                && !tracked.cwp$overflowed() && tracked.cwp$changes() == null && content.equals(tracked.cwp$content());
    }
}
