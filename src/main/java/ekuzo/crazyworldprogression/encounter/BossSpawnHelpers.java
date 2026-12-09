package ekuzo.crazyworldprogression.encounter;

import ekuzo.crazyworldprogression.encounter.BossEncounterData.Boss;
import ekuzo.crazyworldprogression.encounter.BossEncounterData.Encounter;
import ekuzo.crazyworldprogression.portals.WorkshopHelpers;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;

/**
 * Boss spawn points of boss encounters as world helpers (F8/F9 in build mode): a marker where each boss stands
 * while nobody fights it, with an arrow for its facing. IDs are "encounter_id|boss_index".
 */
final class BossSpawnHelpers implements WorkshopHelpers.Provider {
    static void register() { WorkshopHelpers.registerProvider("boss_spawn", new BossSpawnHelpers()); }

    @Override public List<WorkshopHelpers.Helper> helpers(ServerLevel level, Vec3 center, double radius) {
        List<WorkshopHelpers.Helper> result = new ArrayList<>();
        for (Encounter encounter : BossEncounters.list(level.getServer())) {
            if (!encounter.area().dimension().equals(level.dimension().identifier())) continue;
            for (int index = 0; index < encounter.bosses.size(); index++) {
                Boss boss = encounter.bosses.get(index);
                if (center.distanceToSqr(boss.x(), boss.y(), boss.z()) > radius * radius) continue;
                double yaw = Math.toRadians(boss.yaw());
                String name = encounter.displayName() + ": " + boss.type();
                result.add(WorkshopHelpers.Helper.point("boss_spawn", name, encounter.id + "|" + index,
                        boss.x(), boss.y(), boss.z()).toward(boss.x() - Math.sin(yaw) * 2, boss.y(),
                        boss.z() + Math.cos(yaw) * 2));
            }
        }
        return result;
    }

    @Override public boolean move(ServerLevel level, String id, int dx, int dy, int dz) {
        int bar = id.lastIndexOf('|');
        Identifier encounterId = bar < 0 ? null : Identifier.tryParse(id.substring(0, bar));
        Encounter encounter = encounterId == null ? null : BossEncounters.get(level.getServer(), encounterId);
        if (encounter == null) return false;
        try {
            return BossEncounters.moveBoss(level.getServer(), encounter, Integer.parseInt(id.substring(bar + 1)), dx, dy, dz);
        } catch (NumberFormatException exception) {
            return false;
        }
    }
}
