package ekuzo.crazyworldprogression;

import ekuzo.crazyworldprogression.build.BuilderData;
import net.minecraft.commands.Commands;
import net.minecraft.server.level.ServerPlayer;

/**
 * CWP's player ranks.
 * <ul>
 *     <li><b>Admins</b> are operators of level 2 or higher. They may use everything, everywhere, including the real
 *     creative and spectator modes.</li>
 *     <li><b>Builders</b> have the builder role ({@code /cwp builder add}); admins count as builders too. Builders use
 *     {@code /build} for build mode, the admin panel's Build pages, and edit only what they or builders who trust
 *     them created ({@link ekuzo.crazyworldprogression.build.BuildAccess}). With {@code permissions.builder: op1} in
 *     the CWP config, operators of level 1 get the role as well.</li>
 * </ul>
 */
public final class CwpPermissions {
    private CwpPermissions() { }

    /** Operator level 2 or higher: full access, real creative and spectator. */
    public static boolean isAdmin(ServerPlayer player) {
        return Commands.hasPermission(Commands.LEVEL_GAMEMASTERS).test(player.createCommandSourceStack());
    }

    /**
     * Admins, and builders with the world rank ({@code /cwp builder add <player> world}): they also build in the main
     * worlds, edit content nobody owns, set up anomalies and boss encounters, mob drops and fishing.
     */
    public static boolean isWorldBuilder(ServerPlayer player) {
        return isAdmin(player) || BuilderData.get(player.level().getServer()).isWorldBuilder(player.getUUID());
    }

    /** Admins, players with the builder role and (with permissions.builder: op1) level-1 operators. */
    public static boolean isBuilder(ServerPlayer player) {
        if (isAdmin(player)) return true;
        if (BuilderData.get(player.level().getServer()).isBuilder(player.getUUID())) return true;
        return ekuzo.crazyworldprogression.config.CwpConfig.get().builderLevel() <= 1
                && Commands.hasPermission(Commands.LEVEL_MODERATORS).test(player.createCommandSourceStack());
    }
}
