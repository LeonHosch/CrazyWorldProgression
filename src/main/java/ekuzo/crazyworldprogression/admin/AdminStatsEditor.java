package ekuzo.crazyworldprogression.admin;

import ekuzo.crazyworldprogression.requirements.ServerStatCommands;
import ekuzo.crazyworldprogression.requirements.ServerStats;
import net.minecraft.server.level.ServerPlayer;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static ekuzo.crazyworldprogression.admin.AdminPanelRegistry.Tone.GOOD;
import static ekuzo.crazyworldprogression.admin.AdminPanelRegistry.Tone.NORMAL;

/** Server stats in the Moderate workspace: the season start, the built-in stats, and the owner's own stats to set. */
final class AdminStatsEditor {
    static final String ROOT = "server_stats";

    private AdminStatsEditor() { }

    static boolean owns(String pageId) { return pageId.equals(ROOT); }

    static AdminPanelRegistry.AdminPage page(ServerPlayer viewer, List<AdminPanelRegistry.AdminTab> tabs) {
        var server = viewer.level().getServer();
        ServerStats stats = ServerStats.get(server);
        List<AdminPanelRegistry.AdminEntry> rows = new ArrayList<>();
        rows.add(CwpAdminModule.in("Season", new AdminPanelRegistry.AdminEntry("Season start",
                "season_day and season_week count from this day (server time zone). Quests and portals can require "
                        + "stats, e.g. stat: season_week, min: 3.", NORMAL,
                List.of(new AdminPanelRegistry.AdminField("date", "Start (YYYY-MM-DD)", "2026-12-01",
                        LocalDate.ofEpochDay(stats.seasonStart()).toString(), 10, List.of())),
                List.of(new AdminPanelRegistry.AdminAction("stat.season", "Set", false)), null)));
        for (String name : ServerStats.BUILT_IN)
            rows.add(CwpAdminModule.in("Built in", new AdminPanelRegistry.AdminEntry(name,
                    String.valueOf(ServerStats.value(server, name)), GOOD, List.of(), List.of(), null)));
        String own = "Own stats (" + stats.values().size() + ")";
        rows.add(CwpAdminModule.in(own, new AdminPanelRegistry.AdminEntry("New stat",
                "Hidden from players. Scripts read them with stat(name) and change them with set_stat(name, value).", NORMAL,
                List.of(AdminPanelRegistry.AdminField.text("name", "Name", "unlocked_week", 48),
                        AdminPanelRegistry.AdminField.text("value", "Value", "3", 19)),
                List.of(new AdminPanelRegistry.AdminAction("stat.set", "Add", false)), null)));
        stats.values().forEach((name, value) -> rows.add(CwpAdminModule.in(own, new AdminPanelRegistry.AdminEntry(name,
                "= " + value, NORMAL,
                List.of(new AdminPanelRegistry.AdminField("value", "Value", "0", String.valueOf(value), 19, List.of())),
                List.of(new AdminPanelRegistry.AdminAction("stat.set|" + name, "Save", false),
                        new AdminPanelRegistry.AdminAction("stat.remove|" + name, "Remove", true)), null))));
        return new AdminPanelRegistry.AdminPage(ROOT, "Server stats", "Hidden numbers for quest, portal and script requirements",
                tabs, rows);
    }

    static AdminPanelRegistry.ActionResult action(ServerPlayer viewer, String actionId, Map<String, String> values) {
        ServerStats stats = ServerStats.get(viewer.level().getServer());
        try {
            if (actionId.equals("stat.season")) {
                LocalDate date = ServerStatCommands.date(values.getOrDefault("date", ""));
                stats.seasonStart(date.toEpochDay());
                return AdminPanelRegistry.ActionResult.success("The season started on " + date);
            }
            if (actionId.startsWith("stat.remove|")) {
                String name = actionId.substring(actionId.indexOf('|') + 1);
                stats.remove(name);
                return AdminPanelRegistry.ActionResult.success("Removed " + name);
            }
            if (actionId.startsWith("stat.set")) {
                String name = actionId.contains("|") ? actionId.substring(actionId.indexOf('|') + 1)
                        : values.getOrDefault("name", "").trim().toLowerCase(Locale.ROOT);
                long value;
                try {
                    value = Long.parseLong(values.getOrDefault("value", "").trim());
                } catch (NumberFormatException exception) {
                    return AdminPanelRegistry.ActionResult.failure("The value must be a whole number");
                }
                stats.set(name, value);
                return AdminPanelRegistry.ActionResult.success(name + " = " + value);
            }
        } catch (IllegalArgumentException exception) {
            return AdminPanelRegistry.ActionResult.failure(exception.getMessage());
        }
        throw new IllegalArgumentException("Unknown stat action");
    }
}
