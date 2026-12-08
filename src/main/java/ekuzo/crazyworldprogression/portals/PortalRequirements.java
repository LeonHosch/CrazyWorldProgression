package ekuzo.crazyworldprogression.portals;

import ekuzo.crazyworldprogression.CrazyWorldProgression;
import ekuzo.crazyworldprogression.config.DefinitionFolder;
import ekuzo.crazyworldprogression.npc.Npcs;
import ekuzo.crazyworldprogression.requirements.PlayerFacts;
import ekuzo.crazyworldprogression.requirements.Requirement;
import net.minecraft.server.level.ServerPlayer;
import org.yaml.snakeyaml.Yaml;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Requirements for using portals, from config/cwp/portal_requirements.yml (read at server start and on /cwp reload):
 * per portal id (with or without namespace) a requirements list, the same as quests have.
 * <pre>
 * miller_cave:
 *   - stat: season_week
 *     min: 3
 *   - skill: dungeoning
 *     level: 2
 * </pre>
 * A player who does not meet them cannot enter (the overlay says what is missing); exits are never blocked.
 */
public final class PortalRequirements {
    private static final String HEADER = """
            # Requirements for using portals: portal id (with or without namespace) -> requirements, as quests have them.
            # Kinds: quest, skill (+ level), advancement, reputation (+ min), clan (+ level, members), stat (+ min/max).
            # example_portal:
            #   - stat: season_week
            #     min: 3
            """;
    private static volatile Map<String, List<Requirement>> requirements = Map.of();
    private static volatile String problem = "";

    private PortalRequirements() { }

    public static Path file() { return Npcs.configDir().resolve("portal_requirements.yml"); }

    /** Reads the file (writing an explained empty one when there is none); returns how many portals have requirements. */
    public static int reload() {
        Path file = file();
        try {
            if (!Files.exists(file)) {
                Files.createDirectories(file.getParent());
                Files.writeString(file, HEADER, StandardCharsets.UTF_8);
            }
            requirements = parse(Files.readString(file, StandardCharsets.UTF_8));
            problem = "";
        } catch (IOException | RuntimeException exception) {
            problem = exception.getMessage();
            CrazyWorldProgression.LOGGER.warn("Could not read {}: {}", file, exception.getMessage());
        }
        return requirements.size();
    }

    public static String problem() { return problem; }

    static Map<String, List<Requirement>> parse(String yaml) {
        Object root = new Yaml().load(yaml);
        Map<String, List<Requirement>> parsed = new LinkedHashMap<>();
        DefinitionFolder.map(root, "portal_requirements.yml").forEach((portal, list) ->
                parsed.put(portal.trim(), Requirement.parseList(list, "portal " + portal)));
        return Map.copyOf(parsed);
    }

    /** The portal's requirements (by full id, else by its path). */
    public static List<Requirement> of(String portalId) {
        List<Requirement> found = requirements.get(portalId);
        if (found == null && portalId.contains(":")) found = requirements.get(portalId.substring(portalId.indexOf(':') + 1));
        return found == null ? List.of() : found;
    }

    /** Why the player may not use the portal, or null. */
    static String blockReason(ServerPlayer player, PortalDefinition portal) {
        if (portal.isExit()) return null;
        List<Requirement> missing = PlayerFacts.missing(player, of(portal.id().toString()));
        if (missing.isEmpty()) return null;
        return portal.effectiveDisplayName() + " needs " + missing.stream().map(Requirement::describe).collect(Collectors.joining(", "));
    }
}
