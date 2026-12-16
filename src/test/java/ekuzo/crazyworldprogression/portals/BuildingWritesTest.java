package ekuzo.crazyworldprogression.portals;

import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BuildingWritesTest {
    @BeforeAll static void bootstrap() { SharedConstants.tryDetectVersion(); Bootstrap.bootStrap(); }

    private static List<StructureTemplate.StructureBlockInfo> building() {
        CompoundTag chest = new CompoundTag();
        chest.putString("id", "minecraft:chest");
        return List.of(
                new StructureTemplate.StructureBlockInfo(new BlockPos(0, 0, 0), Blocks.STONE.defaultBlockState(), null),
                new StructureTemplate.StructureBlockInfo(new BlockPos(1, 0, 0), Blocks.AIR.defaultBlockState(), null),
                new StructureTemplate.StructureBlockInfo(new BlockPos(2, 0, 0), Blocks.STRUCTURE_VOID.defaultBlockState(), null),
                new StructureTemplate.StructureBlockInfo(new BlockPos(17, 0, 0), Blocks.CHEST.defaultBlockState(), chest),
                new StructureTemplate.StructureBlockInfo(new BlockPos(0, 20, 0), Blocks.GLASS.defaultBlockState(), null),
                new StructureTemplate.StructureBlockInfo(new BlockPos(0, 0, -20), Blocks.DIRT.defaultBlockState(), null));
    }

    /** Every position a plan writes, with what it writes there. */
    private static Map<BlockPos, BlockState> written(BuildingWrites.Patch[] patches) {
        Map<BlockPos, BlockState> result = new HashMap<>();
        for (BuildingWrites.Patch patch : patches)
            for (int i = 0; i < patch.indices().length; i++) {
                int index = patch.indices()[i];
                BlockPos pos = new BlockPos((patch.chunkX() << 4) + PocketSnapshot.indexX(index),
                        (patch.sectionY() << 4) + PocketSnapshot.indexY(index),
                        (patch.chunkZ() << 4) + PocketSnapshot.indexZ(index));
                assertNull(result.put(pos, patch.states()[i]), "each position once");
            }
        return result;
    }

    @Test void replaceWritesEverySavedBlock() {
        BlockPos origin = new BlockPos(10, 60, 4);
        BuildingWrites.Patch[] patches = BuildingWrites.patches(building(), origin, BuildingWrites.Mode.REPLACE, -4, 19);
        Map<BlockPos, BlockState> written = written(patches);
        assertEquals(6, written.size());
        assertEquals(Blocks.AIR.defaultBlockState(), written.get(origin.offset(1, 0, 0)));
        assertEquals(Blocks.STRUCTURE_VOID.defaultBlockState(), written.get(origin.offset(2, 0, 0)));
        assertEquals(Blocks.CHEST.defaultBlockState(), written.get(origin.offset(17, 0, 0)));
    }

    @Test void skipAirLeavesTheBuildingsEmptySpaceAlone() {
        BlockPos origin = new BlockPos(10, 60, 4);
        BuildingWrites.Patch[] patches = BuildingWrites.patches(building(), origin, BuildingWrites.Mode.SKIP_AIR, -4, 19);
        Map<BlockPos, BlockState> written = written(patches);
        assertEquals(4, written.size());
        assertTrue(written.values().stream().noneMatch(state -> state.isAir() || state.is(Blocks.STRUCTURE_VOID)));
        // The chest keeps its saved data; patches without block entities carry none.
        boolean chestData = false;
        for (BuildingWrites.Patch patch : patches) {
            if (patch.data() == null) continue;
            for (int i = 0; i < patch.indices().length; i++)
                if (patch.states()[i].is(Blocks.CHEST)) { assertNotNull(patch.data()[i]); chestData = true; }
        }
        assertTrue(chestData);
    }

    @Test void clearPutsAirOnlyWhereTheBuildingHasBlocks() {
        BlockPos origin = new BlockPos(-3, 60, 0);
        BuildingWrites.Patch[] patches = BuildingWrites.patches(building(), origin, BuildingWrites.Mode.CLEAR, -4, 19);
        Map<BlockPos, BlockState> written = written(patches);
        assertEquals(4, written.size());
        assertTrue(written.values().stream().allMatch(BlockState::isAir));
        for (BuildingWrites.Patch patch : patches) assertNull(patch.data());
    }

    @Test void sectionsAreOrderedChunkByChunkAndLeaveOutBlocksOutsideTheWorld() {
        // Origin near the top: the glass 20 blocks up is above the highest section (19) and is left out.
        BlockPos origin = new BlockPos(10, 300, 4);
        BuildingWrites.Patch[] patches = BuildingWrites.patches(building(), origin, BuildingWrites.Mode.SKIP_AIR, -4, 19);
        assertEquals(3, written(patches).size());
        for (int i = 1; i < patches.length; i++) {
            BuildingWrites.Patch a = patches[i - 1], b = patches[i];
            int order = a.chunkZ() != b.chunkZ() ? Integer.compare(a.chunkZ(), b.chunkZ())
                    : a.chunkX() != b.chunkX() ? Integer.compare(a.chunkX(), b.chunkX())
                    : Integer.compare(a.sectionY(), b.sectionY());
            assertTrue(order < 0, "sorted by chunk z, chunk x, section y");
        }
    }
}
