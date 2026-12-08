package ekuzo.crazyworldprogression.requirements;

import ekuzo.crazyworldprogression.config.DefinitionFolder;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * One condition a player must meet, shared by quests and portals. In YAML a list of entries:
 * <pre>
 * requirements:
 *   - quest: rescue_miller          # done at least once
 *   - skill: farming                # a skill level (min, and max if given)
 *     level: 3
 *   - advancement: minecraft:story/mine_stone   # (or achievement:)
 *   - reputation: mira              # reputation with an NPC (min defaults to 1)
 *     min: 10
 *   - clan: true                    # in a clan; level: clan level at least, members: members at least
 *     level: 2
 *     members: 3
 *   - stat: season_week             # a server stat (/cwp stat), min and/or max
 *     min: 3
 * </pre>
 * {@code min} and {@code max} are inclusive; a missing bound is open.
 */
public record Requirement(Kind kind, String id, double min, double max) {
    public enum Kind { QUEST, SKILL, ADVANCEMENT, REPUTATION, CLAN, CLAN_LEVEL, CLAN_MEMBERS, STAT }

    private static final List<String> SKILLS = List.of("cooking", "fishing", "farming", "mining", "dungeoning", "fighting",
            "enchanting", "smithing");
    private static final List<String> KEYS = List.of("quest", "skill", "advancement", "achievement", "reputation", "clan", "stat");

    public static Requirement quest(String quest) {
        return new Requirement(Kind.QUEST, quest, Double.NEGATIVE_INFINITY, Double.POSITIVE_INFINITY);
    }

    /** Whether the player (described by {@code facts}) meets it. */
    public boolean met(Facts facts) {
        return switch (kind) {
            case QUEST -> facts.questDone(id);
            case ADVANCEMENT -> facts.advancement(id);
            case CLAN -> facts.clanLevel() > 0;
            case SKILL -> within(facts.skillLevel(id));
            case REPUTATION -> within(facts.reputation(id));
            case CLAN_LEVEL -> facts.clanLevel() > 0 && within(facts.clanLevel());
            case CLAN_MEMBERS -> facts.clanLevel() > 0 && within(facts.clanMembers());
            case STAT -> within(facts.stat(id));
        };
    }

    private boolean within(double value) { return value >= min && value <= max; }

    /** A short English description, such as "Farming level 3+" or "season_week 3 to 5". */
    public String describe() {
        return switch (kind) {
            case QUEST -> "quest " + id;
            case SKILL -> id.substring(0, 1).toUpperCase(Locale.ROOT) + id.substring(1) + " level " + range();
            case ADVANCEMENT -> "advancement " + id;
            case REPUTATION -> "reputation with " + id + " " + range();
            case CLAN -> "being in a clan";
            case CLAN_LEVEL -> "clan level " + range();
            case CLAN_MEMBERS -> "clan members " + range();
            case STAT -> id + " " + range();
        };
    }

    private String range() {
        boolean low = min != Double.NEGATIVE_INFINITY, high = max != Double.POSITIVE_INFINITY;
        if (low && high) return min == max ? number(min) : number(min) + " to " + number(max);
        if (low) return number(min) + "+";
        if (high) return "at most " + number(max);
        return "any";
    }

    private static String number(double value) {
        return value == Math.rint(value) ? String.valueOf((long) value) : String.valueOf(value);
    }

    // ---- reading ----

    /** Reads a requirements list (see the class comment); null reads as none. */
    public static List<Requirement> parseList(Object value, String where) {
        List<Requirement> requirements = new ArrayList<>();
        for (Object item : DefinitionFolder.list(value, where)) {
            if (item instanceof String quest) {
                if (!quest.isBlank()) requirements.add(quest(quest.trim()));
                continue;
            }
            requirements.addAll(parse(DefinitionFolder.map(item, where), where));
        }
        return List.copyOf(requirements);
    }

    /** One entry; a clan entry may give up to three requirements (clan, level, members). */
    static List<Requirement> parse(Map<String, Object> fields, String where) {
        String key = null;
        for (String candidate : KEYS) if (fields.containsKey(candidate)) {
            if (key != null) throw new IllegalArgumentException(where + ": one requirement per list entry (" + key + " and " + candidate + ")");
            key = candidate;
        }
        if (key == null) throw new IllegalArgumentException(where + ": a requirement needs one of " + String.join(", ", KEYS));
        String id = DefinitionFolder.string(fields, key, "").trim();
        double min = bound(fields, "min", Double.NEGATIVE_INFINITY, where);
        double max = bound(fields, "max", Double.POSITIVE_INFINITY, where);
        if (min > max) throw new IllegalArgumentException(where + ": min is above max");
        return switch (key) {
            case "quest" -> {
                if (id.isEmpty()) throw new IllegalArgumentException(where + ": quest needs a quest id");
                yield List.of(quest(id.toLowerCase(Locale.ROOT)));
            }
            case "skill" -> {
                String skill = id.toLowerCase(Locale.ROOT);
                if (!SKILLS.contains(skill))
                    throw new IllegalArgumentException(where + ": unknown skill " + id + " (" + String.join(", ", SKILLS) + ")");
                double level = bound(fields, "level", min, where);
                if (level == Double.NEGATIVE_INFINITY && max == Double.POSITIVE_INFINITY)
                    throw new IllegalArgumentException(where + ": skill needs level (or min/max)");
                yield List.of(new Requirement(Kind.SKILL, skill, level, max));
            }
            case "advancement", "achievement" -> {
                if (id.isEmpty()) throw new IllegalArgumentException(where + ": " + key + " needs an advancement id");
                yield List.of(new Requirement(Kind.ADVANCEMENT, id.contains(":") ? id : "minecraft:" + id,
                        Double.NEGATIVE_INFINITY, Double.POSITIVE_INFINITY));
            }
            case "reputation" -> {
                if (id.isEmpty()) throw new IllegalArgumentException(where + ": reputation needs an NPC id");
                yield List.of(new Requirement(Kind.REPUTATION, id.toLowerCase(Locale.ROOT),
                        min == Double.NEGATIVE_INFINITY && max == Double.POSITIVE_INFINITY ? 1 : min, max));
            }
            case "clan" -> {
                if (!DefinitionFolder.bool(fields, "clan", true))
                    throw new IllegalArgumentException(where + ": clan: false is not a requirement (leave it out)");
                List<Requirement> clan = new ArrayList<>();
                clan.add(new Requirement(Kind.CLAN, "", Double.NEGATIVE_INFINITY, Double.POSITIVE_INFINITY));
                double level = bound(fields, "level", Double.NEGATIVE_INFINITY, where);
                if (level != Double.NEGATIVE_INFINITY) clan.add(new Requirement(Kind.CLAN_LEVEL, "", level, Double.POSITIVE_INFINITY));
                double members = bound(fields, "members", Double.NEGATIVE_INFINITY, where);
                if (members != Double.NEGATIVE_INFINITY)
                    clan.add(new Requirement(Kind.CLAN_MEMBERS, "", members, Double.POSITIVE_INFINITY));
                yield List.copyOf(clan);
            }
            case "stat" -> {
                String stat = id.toLowerCase(Locale.ROOT);
                if (!ServerStats.validName(stat)) throw new IllegalArgumentException(where + ": invalid stat name " + id);
                if (min == Double.NEGATIVE_INFINITY && max == Double.POSITIVE_INFINITY)
                    throw new IllegalArgumentException(where + ": stat needs min and/or max");
                yield List.of(new Requirement(Kind.STAT, stat, min, max));
            }
            default -> throw new IllegalStateException(key);
        };
    }

    private static double bound(Map<String, Object> fields, String key, double fallback, String where) {
        if (!fields.containsKey(key)) return fallback;
        try {
            return DefinitionFolder.decimal(fields, key, fallback);
        } catch (IllegalArgumentException exception) {
            throw new IllegalArgumentException(where + ": " + exception.getMessage());
        }
    }

    /** The ones of {@code requirements} the player does not meet. */
    public static List<Requirement> missing(List<Requirement> requirements, Facts facts) {
        List<Requirement> missing = new ArrayList<>();
        for (Requirement requirement : requirements) if (!requirement.met(facts)) missing.add(requirement);
        return missing;
    }
}
