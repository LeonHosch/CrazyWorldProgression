package ekuzo.crazyworldprogression.npc;

import java.util.List;
import java.util.Locale;

/**
 * How an NPC behaves, in three independent settings. Modes are only presets of them:
 * <ul>
 *     <li>normal = stand + invulnerable + passive (a talkable town NPC)</li>
 *     <li>escort = goto + downable + defensive</li>
 *     <li>follow = follow + downable + aggressive</li>
 *     <li>mortal = keeps movement and combat, vulnerability mortal</li>
 * </ul>
 */
public record NpcSettings(Movement movement, Vulnerability vulnerability, Combat combat) {
    public static final NpcSettings NORMAL = new NpcSettings(Movement.STAND, Vulnerability.INVULNERABLE, Combat.PASSIVE);
    public static final List<String> MODES = List.of("normal", "escort", "follow", "mortal");

    public NpcSettings {
        if (movement == null || vulnerability == null || combat == null) throw new IllegalArgumentException("incomplete NPC settings");
    }

    /** stand: keeps to its home and looks at players; goto: walks to its target; follow: walks after a player. */
    public enum Movement { STAND, GOTO, FOLLOW }

    /** invulnerable: no damage, mobs ignore it; downable: falls over instead of dying; mortal: dies for real. */
    public enum Vulnerability { INVULNERABLE, DOWNABLE, MORTAL }

    /** passive: never fights; defensive: fights hostiles that attack it or come close; aggressive: attacks hostiles. */
    public enum Combat { PASSIVE, DEFENSIVE, AGGRESSIVE }

    /** The settings a mode gives, starting from the current ones (only mortal keeps some of them). */
    public static NpcSettings preset(String mode, NpcSettings current) {
        return switch (mode.trim().toLowerCase(Locale.ROOT)) {
            case "normal" -> NORMAL;
            case "escort" -> new NpcSettings(Movement.GOTO, Vulnerability.DOWNABLE, Combat.DEFENSIVE);
            case "follow" -> new NpcSettings(Movement.FOLLOW, Vulnerability.DOWNABLE, Combat.AGGRESSIVE);
            case "mortal" -> new NpcSettings((current == null ? NORMAL : current).movement(), Vulnerability.MORTAL,
                    (current == null ? NORMAL : current).combat());
            default -> throw new IllegalArgumentException("unknown NPC mode " + mode + " (use " + String.join(", ", MODES) + ")");
        };
    }

    public NpcSettings with(String movement, String vulnerability, String combat) {
        return new NpcSettings(movement == null ? this.movement : parse(Movement.class, movement, "movement"),
                vulnerability == null ? this.vulnerability : parse(Vulnerability.class, vulnerability, "vulnerability"),
                combat == null ? this.combat : parse(Combat.class, combat, "combat"));
    }

    /** The preset these settings equal, or "custom". */
    public String modeName() {
        for (String mode : List.of("normal", "escort", "follow")) if (preset(mode, this).equals(this)) return mode;
        if (vulnerability == Vulnerability.MORTAL) return "mortal";
        return "custom";
    }

    public String describe() {
        return name(movement) + " · " + name(vulnerability) + " · " + name(combat);
    }

    public static String name(Enum<?> value) { return value.name().toLowerCase(Locale.ROOT); }

    public static <E extends Enum<E>> E parse(Class<E> type, String value, String what) {
        try {
            return Enum.valueOf(type, value.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException exception) {
            StringBuilder options = new StringBuilder();
            for (E option : type.getEnumConstants()) options.append(options.isEmpty() ? "" : ", ").append(name(option));
            throw new IllegalArgumentException("unknown " + what + " " + value + " (use " + options + ")");
        }
    }
}
