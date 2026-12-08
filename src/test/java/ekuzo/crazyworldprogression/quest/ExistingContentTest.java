package ekuzo.crazyworldprogression.quest;

import ekuzo.crazyworldprogression.config.DefinitionFolder;
import ekuzo.crazyworldprogression.dialog.DialogDefinition;
import ekuzo.crazyworldprogression.npc.NpcDefinition;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The NPCs, dialogs and quests of the sibling EchelonCore checkout's dev server (or the folder in the system property
 * {@code cwp.dir}) must load, and point at each other correctly: quest starts and steps name NPCs that exist, NPCs name
 * dialogs that exist. Skipped when the folder does not exist.
 */
class ExistingContentTest {
    private static Path dir() {
        Path dir = Path.of(System.getProperty("cwp.dir", "../EchelonCore/run/config/cwp"));
        org.junit.jupiter.api.Assumptions.assumeTrue(Files.isDirectory(dir.resolve("quests")), "No content at " + dir.toAbsolutePath());
        return dir;
    }

    private static <T> Map<String, T> load(Path folder, String kind, Function<Map<String, Object>, T> parser,
                                           Function<T, String> idOf, List<String> failures) throws IOException {
        Map<String, T> loaded = new HashMap<>();
        if (!Files.isDirectory(folder)) return loaded;
        DefinitionFolder<T> definitions = new DefinitionFolder<>(kind, folder, parser, idOf);
        try (Stream<Path> files = Files.list(folder)) {
            for (Path file : files.filter(path -> path.toString().endsWith(".yml")).sorted().toList()) {
                String name = file.getFileName().toString().replace(".yml", "");
                try {
                    T definition = definitions.parse(Files.readString(file), name);
                    loaded.put(idOf.apply(definition), definition);
                } catch (RuntimeException error) {
                    failures.add(kind + " " + file.getFileName() + ": " + error.getMessage());
                }
            }
        }
        return loaded;
    }

    @Test void everythingLoadsAndFitsTogether() throws IOException {
        Path dir = dir();
        List<String> failures = new ArrayList<>();
        Map<String, NpcDefinition> npcs = load(dir.resolve("npcs"), "npc", NpcDefinition::parse, NpcDefinition::id, failures);
        Map<String, DialogDefinition> dialogs = load(dir.resolve("dialogs"), "dialog", DialogDefinition::parse,
                DialogDefinition::id, failures);
        Map<String, QuestDefinition> quests = load(dir.resolve("quests"), "quest", QuestDefinition::parse,
                QuestDefinition::id, failures);
        for (NpcDefinition npc : npcs.values())
            if (!npc.dialog().isEmpty() && !dialogs.containsKey(npc.dialog()))
                failures.add("npc " + npc.id() + ": dialog " + npc.dialog() + " does not exist");
        for (QuestDefinition quest : quests.values()) {
            if (!quest.start().npc().isEmpty() && !npcs.containsKey(quest.start().npc()))
                failures.add("quest " + quest.id() + ": start npc " + quest.start().npc() + " does not exist");
            for (QuestDefinition.Step step : quest.steps())
                if (!step.npc().isEmpty() && !npcs.containsKey(step.npc()))
                    failures.add("quest " + quest.id() + " step " + step.id() + ": npc " + step.npc() + " does not exist");
        }
        assertEquals(List.of(), failures);
    }
}
