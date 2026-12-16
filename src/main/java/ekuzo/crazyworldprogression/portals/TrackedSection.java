package ekuzo.crazyworldprogression.portals;

import it.unimi.dsi.fastutil.shorts.ShortSet;

/**
 * Implemented by every chunk section (see the LevelChunkSectionMixin). An instance build marks the sections it wrote
 * as tracked; from then on every block change in such a section remembers its position (see
 * {@link PocketSnapshot#index}), up to {@link #MAX_CHANGES}. A wipe then puts back only those positions, and rewrites
 * a whole section only when it changed in more places than that. Sections loaded from disk or made any other way are
 * not tracked, so they are always rewritten.
 */
public interface TrackedSection {
    /** Changed positions remembered per section; beyond this the whole section is rewritten on a wipe. */
    int MAX_CHANGES = 512;

    /** Starts tracking with no changes (called right after a build wrote the section). */
    void cwp$track();

    boolean cwp$tracked();

    /** True when it changed in more than {@link #MAX_CHANGES} places since it was tracked. */
    boolean cwp$overflowed();

    /** Positions changed since it was tracked; null when none (or when overflowed). */
    ShortSet cwp$changes();

    static TrackedSection of(Object section) {
        return section instanceof TrackedSection tracked ? tracked : null;
    }

    static void track(Object section) {
        if (section instanceof TrackedSection tracked) tracked.cwp$track();
    }
}
