package ekuzo.crazyworldprogression.content;

import ekuzo.crazyworldprogression.config.CwpModule;
import ekuzo.crazyworldprogression.config.DefinitionFolder;
import ekuzo.crazyworldprogression.dialog.DialogDefinition;
import ekuzo.crazyworldprogression.dialog.DialogService;
import ekuzo.crazyworldprogression.npc.NpcDefinition;
import ekuzo.crazyworldprogression.npc.Npcs;
import ekuzo.crazyworldprogression.quest.QuestDefinition;
import ekuzo.crazyworldprogression.quest.QuestService;

import java.util.List;

/** Dialogs, NPCs and quests (config/cwp/dialogs, npcs and quests) as content pack sections. */
final class StoryContent {
    private StoryContent() { }

    static List<ContentSection> sections() {
        DefinitionFolder<DialogDefinition> dialogs = DialogService.DEFINITIONS;
        DefinitionFolder<NpcDefinition> npcs = Npcs.DEFINITIONS;
        DefinitionFolder<QuestDefinition> quests = QuestService.DEFINITIONS;
        ContentSection dialog = new YamlSection("dialog", "dialogs", CwpModule.NPCS::enabled, dialogs::directory,
                YamlSection.filesOf(dialogs::ids, dialogs::file),
                (text, baseName) -> dialogs.parse(text, baseName).id(),
                List.of(YamlSection.Link.of("run_script", "script"), new YamlSection.Link("call", List.of("script"), true),
                        YamlSection.Link.of("quest", "quest"), YamlSection.Link.of("reputation", "npc")),
                List.of(new YamlSection.CallLink("quest_", "quest")),
                DialogService::reload);
        ContentSection npc = new YamlSection("npc", "NPCs", CwpModule.NPCS::enabled, npcs::directory,
                YamlSection.filesOf(npcs::ids, npcs::file),
                (text, baseName) -> npcs.parse(text, baseName).id(),
                List.of(YamlSection.Link.of("dialog", "dialog")), List.of(),
                Npcs::reload);
        ContentSection quest = new YamlSection("quest", "quests", CwpModule.NPCS::enabled, quests::directory,
                YamlSection.filesOf(quests::ids, quests::file),
                (text, baseName) -> quests.parse(text, baseName).id(),
                List.of(YamlSection.Link.of("requires", "quest"), YamlSection.Link.of("quest", "quest"),
                        YamlSection.Link.of("npc", "npc"), YamlSection.Link.of("reputation", "npc"),
                        YamlSection.Link.of("loot_pool", "loot_pool"), YamlSection.Link.of("dungeon", "portal", "pocket"),
                        YamlSection.Link.of("pocket", "pocket", "portal"), YamlSection.Link.of("entity", "mob_template"),
                        YamlSection.Link.of("template", "mob_template"), YamlSection.Link.of("mob", "mob_template")),
                List.of(),
                QuestService::reload);
        return List.of(dialog, npc, quest);
    }
}
