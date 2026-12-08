package ekuzo.crazyworldprogression.admin;

import ekuzo.crazyworldprogression.quest.QuestDefinition;
import ekuzo.crazyworldprogression.quest.QuestLog;
import ekuzo.crazyworldprogression.quest.QuestService;
import net.minecraft.server.level.ServerPlayer;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static ekuzo.crazyworldprogression.admin.AdminPanelRegistry.Tone.DANGER;
import static ekuzo.crazyworldprogression.admin.AdminPanelRegistry.Tone.GOOD;
import static ekuzo.crazyworldprogression.admin.AdminPanelRegistry.Tone.NORMAL;
import static ekuzo.crazyworldprogression.admin.AdminPanelRegistry.Tone.WARNING;

/**
 * Quests in the Moderate workspace: the quests from config/cwp/quests with their steps (reload), and per online
 * player their progress, with set step, start, complete, fail and reset.
 */
final class AdminQuestEditor {
    static final String ROOT = "quests";
    private static final String PLAYER = ROOT + "/player/";

    private AdminQuestEditor() { }

    static boolean owns(String pageId) { return pageId.equals(ROOT) || pageId.startsWith(ROOT + "/"); }

    static AdminPanelRegistry.AdminPage page(ServerPlayer viewer, String pageId, List<AdminPanelRegistry.AdminTab> tabs) {
        if (pageId.startsWith(PLAYER)) {
            ServerPlayer player = player(viewer, pageId.substring(PLAYER.length()));
            if (player != null) return playerPage(player, tabs);
        }
        return list(viewer, tabs);
    }

    private static List<QuestDefinition> quests() {
        return QuestService.DEFINITIONS.all().stream().sorted(Comparator.comparing(QuestDefinition::id)).toList();
    }

    private static AdminPanelRegistry.AdminPage list(ServerPlayer viewer, List<AdminPanelRegistry.AdminTab> tabs) {
        List<AdminPanelRegistry.AdminEntry> rows = new ArrayList<>();
        var problems = QuestService.DEFINITIONS.problems();
        rows.add(CwpAdminModule.in("Files", new AdminPanelRegistry.AdminEntry("config/cwp/quests",
                QuestService.DEFINITIONS.all().size() + " quest(s) loaded"
                        + (problems.isEmpty() ? "" : " · " + problems.size() + " file(s) failed: " + String.join("; ", problems)),
                problems.isEmpty() ? GOOD : WARNING, List.of(),
                List.of(new AdminPanelRegistry.AdminAction("quest.reload", "Reload", false)), null)));
        var dialogs = ekuzo.crazyworldprogression.dialog.DialogService.DEFINITIONS;
        rows.add(CwpAdminModule.in("Files", new AdminPanelRegistry.AdminEntry("config/cwp/dialogs",
                dialogs.all().size() + " dialog(s) loaded"
                        + (dialogs.all().isEmpty() ? "" : ": " + String.join(", ", dialogs.ids()))
                        + (dialogs.problems().isEmpty() ? "" : " · " + dialogs.problems().size() + " file(s) failed: "
                        + String.join("; ", dialogs.problems())),
                dialogs.problems().isEmpty() ? GOOD : WARNING, List.of(),
                List.of(new AdminPanelRegistry.AdminAction("quest.dialogs", "Reload", false)), null)));
        List<QuestDefinition> quests = quests();
        String questSection = "Quests (" + quests.size() + ")";
        if (quests.isEmpty()) rows.add(CwpAdminModule.in(questSection, AdminPanelRegistry.AdminEntry.info("No quests yet",
                "Add config/cwp/quests/ID.yml with title, description, requires, repeatable, steps and rewards, then Reload.")));
        for (QuestDefinition quest : quests) {
            StringBuilder steps = new StringBuilder();
            for (int i = 0; i < quest.steps().size(); i++) {
                QuestDefinition.Step step = quest.steps().get(i);
                steps.append(i == 0 ? "" : " · ").append(i + 1).append(". ").append(step.typeName());
                if (!step.npc().isEmpty()) steps.append(' ').append(step.npc());
                if (!step.target().isEmpty()) steps.append(' ').append(step.target());
                if (!step.dungeon().isEmpty()) steps.append(' ').append(step.dungeon()).append(" #").append(step.encounter());
                if (step.count() > 1) steps.append(" ×").append(step.count());
            }
            String detail = quest.id() + (quest.repeatable() ? " · repeatable" : "")
                    + (quest.isDaily() ? " · daily (" + quest.daily() + ")" : "") + (quest.clan() ? " · clan quest" : "")
                    + (quest.requirements().isEmpty() ? "" : " · needs " + quest.requirements().stream()
                            .map(ekuzo.crazyworldprogression.quest.QuestLogic::describe).collect(java.util.stream.Collectors.joining(", ")))
                    + " · " + steps;
            rows.add(CwpAdminModule.in(questSection, new AdminPanelRegistry.AdminEntry(quest.title(), detail, NORMAL,
                    List.of(), List.of(), null)));
        }
        var players = viewer.level().getServer().getPlayerList().getPlayers();
        String playerSection = "Players online (" + players.size() + ")";
        for (ServerPlayer player : players) {
            QuestLog log = QuestService.view(player);
            long active = log.quests().values().stream().filter(QuestLog.Entry::active).count();
            long done = log.quests().values().stream().filter(entry -> entry.completions() > 0).count();
            rows.add(CwpAdminModule.in(playerSection, new AdminPanelRegistry.AdminEntry(player.getName().getString(),
                    active + " active · " + done + " done", NORMAL, List.of(),
                    List.of(AdminPanelRegistry.AdminAction.navigate("Quests", PLAYER + player.getUUID())), null)));
        }
        return new AdminPanelRegistry.AdminPage(ROOT, "Quests", quests.size() + " quest(s) · " + players.size() + " player(s) online",
                tabs, rows);
    }

    private static AdminPanelRegistry.AdminPage playerPage(ServerPlayer player, List<AdminPanelRegistry.AdminTab> tabs) {
        List<AdminPanelRegistry.AdminEntry> rows = new ArrayList<>();
        String base = player.getUUID().toString();
        rows.add(CwpAdminModule.in("Player", new AdminPanelRegistry.AdminEntry(player.getName().getString(),
                "Changes apply at once and the player sees them in chat and in their tracker.", NORMAL, List.of(),
                List.of(AdminPanelRegistry.AdminAction.navigate("Back", ROOT)), null)));
        QuestLog log = QuestService.view(player);
        for (QuestDefinition quest : quests()) {
            QuestLog.Entry entry = log.entry(quest.id());
            String status;
            AdminPanelRegistry.Tone tone = NORMAL;
            if (entry == null) status = "not started";
            else if (entry.active()) {
                QuestDefinition.Step step = quest.step(entry.step());
                status = "on step " + entry.step() + (step != null && step.count() > 1 ? " (" + entry.progress() + "/" + step.count() + ")" : "");
                tone = WARNING;
            } else if (entry.status() == QuestLog.Status.FAILED) {
                status = "failed";
                tone = DANGER;
            } else {
                status = "completed";
                tone = GOOD;
            }
            if (entry != null && entry.completions() > 0) status += " · done " + entry.completions() + "×";
            String current = entry != null && entry.active() && quest.step(entry.step()) != null ? entry.step() : quest.steps().getFirst().id();
            String target = base + "|" + quest.id();
            List<AdminPanelRegistry.AdminAction> actions = new ArrayList<>();
            actions.add(new AdminPanelRegistry.AdminAction("quest.step|" + target, "Set step", false));
            if (entry == null || !entry.active()) actions.add(new AdminPanelRegistry.AdminAction("quest.start|" + target, "Start", false));
            actions.add(new AdminPanelRegistry.AdminAction("quest.complete|" + target, "Complete", false));
            if (entry != null && entry.active()) actions.add(new AdminPanelRegistry.AdminAction("quest.fail|" + target, "Fail", true));
            if (entry != null) actions.add(new AdminPanelRegistry.AdminAction("quest.reset|" + target, "Reset", true));
            rows.add(CwpAdminModule.in("Quests", new AdminPanelRegistry.AdminEntry(quest.title(), quest.id() + " · " + status, tone,
                    List.of(AdminPanelRegistry.AdminField.select("step", "Step", current, quest.stepIds())), actions, null)));
        }
        return new AdminPanelRegistry.AdminPage(PLAYER + base, "Quests of " + player.getName().getString(),
                log.quests().size() + " quest(s) in their log", tabs, rows);
    }

    static AdminPanelRegistry.ActionResult action(ServerPlayer viewer, String actionId, Map<String, String> values) {
        if (actionId.equals("quest.reload")) {
            int count = QuestService.reload(viewer.level().getServer());
            return AdminPanelRegistry.ActionResult.success("Loaded " + count + " quest(s)");
        }
        if (actionId.equals("quest.dialogs")) {
            int count = ekuzo.crazyworldprogression.dialog.DialogService.reload(viewer.level().getServer());
            return AdminPanelRegistry.ActionResult.success("Loaded " + count + " dialog(s)");
        }
        String[] parts = actionId.split("\\|");
        if (parts.length < 3) throw new IllegalArgumentException("Unknown quest action");
        ServerPlayer player = player(viewer, parts[1]);
        if (player == null) return AdminPanelRegistry.ActionResult.failure("That player is no longer online");
        String quest = parts[2];
        QuestDefinition definition = QuestService.definition(quest);
        String name = player.getName().getString();
        switch (parts[0]) {
            case "quest.step" -> {
                String step = values.getOrDefault("step", definition.steps().getFirst().id());
                QuestService.setStep(player, quest, step);
                return AdminPanelRegistry.ActionResult.success(name + " is on " + quest + "/" + step);
            }
            case "quest.start" -> {
                if (!QuestService.start(player, quest, false))
                    return AdminPanelRegistry.ActionResult.failure(name + " cannot start " + definition.title()
                            + ": " + QuestService.cannotStart(player, definition));
                return AdminPanelRegistry.ActionResult.success("Started " + definition.title() + " for " + name);
            }
            case "quest.complete" -> {
                QuestService.complete(player, quest);
                return AdminPanelRegistry.ActionResult.success("Completed " + definition.title() + " for " + name);
            }
            case "quest.fail" -> {
                QuestService.fail(player, quest);
                return AdminPanelRegistry.ActionResult.success("Failed " + definition.title() + " for " + name);
            }
            case "quest.reset" -> {
                QuestService.reset(player, quest);
                return AdminPanelRegistry.ActionResult.success("Reset " + definition.title() + " for " + name);
            }
            default -> throw new IllegalArgumentException("Unknown quest action");
        }
    }

    private static ServerPlayer player(ServerPlayer viewer, String uuid) {
        try {
            return viewer.level().getServer().getPlayerList().getPlayer(UUID.fromString(uuid));
        } catch (IllegalArgumentException exception) {
            return null;
        }
    }
}
