package ekuzo.crazyworldprogression.requirements;

import java.util.function.Predicate;

/**
 * What requirements look at, for one player: everything defaults to "nothing" (no quests, level 0, no clan, stat 0),
 * so tests fill in only what they need. {@link PlayerFacts} answers for a player on the server.
 */
public interface Facts {
    Facts NONE = new Facts() { };

    default boolean questDone(String quest) { return false; }

    default int skillLevel(String skill) { return 0; }

    default boolean advancement(String id) { return false; }

    default long reputation(String npc) { return 0; }

    /** The clan's level (1 to 5), or 0 when the player is in no clan. */
    default int clanLevel() { return 0; }

    default int clanMembers() { return 0; }

    default long stat(String name) { return 0; }

    /** These facts, with quests answered by {@code done} instead. */
    default Facts withQuests(Predicate<String> done) {
        Facts base = this;
        return new Facts() {
            @Override public boolean questDone(String quest) { return done.test(quest); }
            @Override public int skillLevel(String skill) { return base.skillLevel(skill); }
            @Override public boolean advancement(String id) { return base.advancement(id); }
            @Override public long reputation(String npc) { return base.reputation(npc); }
            @Override public int clanLevel() { return base.clanLevel(); }
            @Override public int clanMembers() { return base.clanMembers(); }
            @Override public long stat(String name) { return base.stat(name); }
        };
    }
}
