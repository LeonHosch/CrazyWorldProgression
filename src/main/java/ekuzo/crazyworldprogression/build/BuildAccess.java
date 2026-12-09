package ekuzo.crazyworldprogression.build;

import ekuzo.crazyworldprogression.CwpPermissions;
import ekuzo.crazyworldprogression.buildings.BuildingService;
import ekuzo.crazyworldprogression.config.CwpModule;
import ekuzo.crazyworldprogression.loot.LootPoolData;
import ekuzo.crazyworldprogression.loot.LootPoolService;
import ekuzo.crazyworldprogression.mobforge.MobForge;
import ekuzo.crazyworldprogression.mobforge.script.MobScript;
import ekuzo.crazyworldprogression.mobforge.template.MobTemplate;
import ekuzo.crazyworldprogression.portals.PocketEditorService;
import ekuzo.crazyworldprogression.portals.PortalDefinition;
import ekuzo.crazyworldprogression.portals.PortalService;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Who may edit what. Everything a builder creates in the admin panel (pockets with their workshop worlds, portals,
 * buildings, mobs, scripts, loot pools) belongs to them; they and the builders they trust may edit it. Admins may
 * edit everything. Things nobody created through the panel (older content, files, commands) have no owner, so only
 * admins and world builders edit those, until an admin hands them over with {@code /cwp builder owner}. World
 * builders also build in the main worlds.
 */
public final class BuildAccess {
    public static final String POCKET = "pocket", PORTAL = "portal", BUILDING = "building", MOB = "mob",
            SCRIPT = "script", LOOT = "loot";
    public static final List<String> KINDS = List.of(POCKET, PORTAL, BUILDING, MOB, SCRIPT, LOOT);

    private BuildAccess() { }

    static String key(String kind, String id) { return kind + "|" + id; }

    /** Whether this player may edit the object: admins always, otherwise its owner and builders the owner trusts. */
    public static boolean canEdit(ServerPlayer player, String kind, String id) {
        if (CwpPermissions.isAdmin(player)) return true;
        if (!CwpPermissions.isBuilder(player)) return false;
        return canEdit(BuilderData.get(player.level().getServer()), player.getUUID(), kind, id);
    }

    /**
     * The rule without the admin shortcut: the owner, or a builder the owner trusts. Objects nobody owns: builders
     * with the world rank.
     */
    static boolean canEdit(BuilderData data, UUID player, String kind, String id) {
        UUID owner = data.owner(kind, id);
        if (owner == null) return data.isWorldBuilder(player);
        return owner.equals(player) || data.trusts(owner, player);
    }

    /** Main worlds: anything that is neither a workshop nor an instance world. */
    public static boolean inMainWorld(ServerPlayer player) {
        Identifier dimension = player.level().dimension().identifier();
        return !PocketEditorService.isEditorDimension(dimension)
                && !ekuzo.crazyworldprogression.portals.PortalRegistry.instanceSlots().contains(dimension);
    }

    /** The pocket whose workshop the player stands in and may edit, or null. */
    public static Identifier editableWorkshop(ServerPlayer player) {
        Identifier pocket = PocketEditorService.pocketForDimension(player.level().getServer(),
                player.level().dimension().identifier());
        return pocket != null && canEdit(player, POCKET, pocket.toString()) ? pocket : null;
    }

    /**
     * Whether the player may change the world where they stand: admins anywhere, builders in their workshops, world
     * builders in the main worlds too.
     */
    public static boolean canEditHere(ServerPlayer player) {
        return CwpPermissions.isAdmin(player) || editableWorkshop(player) != null
                || inMainWorld(player) && CwpPermissions.isWorldBuilder(player);
    }

    /**
     * Whether items may be dropped and picked up here in build mode: admins anywhere, builders only in workshops
     * they may edit. World builders build in the main worlds but don't hand out build-mode items there.
     */
    public static boolean canMoveItemsHere(ServerPlayer player) {
        return CwpPermissions.isAdmin(player) || editableWorkshop(player) != null;
    }

    /** Every existing object, as "kind|id" keys. */
    public static Set<String> snapshot(MinecraftServer server) {
        Set<String> keys = new HashSet<>();
        if (CwpModule.PORTALS.enabled()) {
            for (Identifier pocket : PocketEditorService.pockets(server)) keys.add(key(POCKET, pocket.toString()));
            for (PortalDefinition portal : PortalService.portals(server)) keys.add(key(PORTAL, portal.id().toString()));
            for (BuildingService.BuildingInfo building : BuildingService.buildings(server))
                keys.add(key(BUILDING, building.id().toString()));
        }
        if (CwpModule.MOBFORGE.enabled()) {
            for (MobTemplate template : MobForge.TEMPLATES.all()) keys.add(key(MOB, template.id()));
            for (MobScript script : MobForge.SCRIPTS.all()) keys.add(key(SCRIPT, script.id()));
        }
        for (LootPoolData.Pool pool : LootPoolService.all(server).values()) keys.add(key(LOOT, pool.id().toString()));
        return keys;
    }

    /** Whether the object exists right now (new IDs can always be created). */
    public static boolean exists(MinecraftServer server, String kind, String id) {
        return snapshot(server).contains(key(kind, id));
    }

    /** After an admin panel action: what appeared belongs to the player, what disappeared loses its owner. */
    public static void recordChanges(ServerPlayer player, Set<String> before) {
        MinecraftServer server = player.level().getServer();
        Set<String> after = snapshot(server);
        BuilderData data = BuilderData.get(server);
        for (String key : after) if (!before.contains(key)) {
            int split = key.indexOf('|');
            data.setOwner(key.substring(0, split), key.substring(split + 1), player.getUUID());
        }
        for (String key : before) if (!after.contains(key)) {
            int split = key.indexOf('|');
            data.setOwner(key.substring(0, split), key.substring(split + 1), null);
        }
    }
}
