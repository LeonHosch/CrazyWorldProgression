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
                assertNull(result.put(pos, patch.state(i)), "each position once");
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

    @Test void boxRemovalCoversEveryPositionOnce() {
        BuildingWrites.Patch[] patches = BuildingWrites.boxPatches(new BlockPos(5, 60, -3), 20, 10, 4, -4, 19);
        assertEquals(20 * 10 * 4, written(patches).size());
    }

    @Test void swapsKnowWhatChangesAndWhenThePocketIsBack() {
        // A pocket section with a stone floor and a chest; the building puts glowstone and a furnace on it.
        var pocketStates = PocketSnapshot.emptyContainer();
        for (int x = 0; x < 16; x++) for (int z = 0; z < 16; z++) pocketStates.getAndSetUnchecked(x, 0, z, Blocks.STONE.defaultBlockState());
        pocketStates.getAndSetUnchecked(3, 1, 3, Blocks.CHEST.defaultBlockState());
        var sections = new it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap<PocketSnapshot.Section>();
        sections.put(net.minecraft.core.SectionPos.asLong(0, 4, 0), new PocketSnapshot.Section(pocketStates,
                new it.unimi.dsi.fastutil.shorts.Short2ObjectOpenHashMap<>()));
        PocketSnapshot snapshot = new PocketSnapshot(0, 64, 0, 16, 16, 16, sections,
                new it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap<>());
        var biomes = new net.minecraft.world.level.chunk.PalettedContainer<net.minecraft.core.Holder<net.minecraft.world.level.biome.Biome>>(
                net.minecraft.core.Holder.direct(null), net.minecraft.world.level.chunk.Strategy.createForBiomes(biomeIds()));
        BuildingWrites.PocketSections pocket = new BuildingWrites.PocketSections(snapshot, "pocket", 0, 0, 0, biomes);
        CompoundTag furnace = new CompoundTag();
        furnace.putString("id", "minecraft:furnace");
        List<StructureTemplate.StructureBlockInfo> building = List.of(
                new StructureTemplate.StructureBlockInfo(new BlockPos(0, 0, 0), Blocks.GLOWSTONE.defaultBlockState(), null),
                new StructureTemplate.StructureBlockInfo(new BlockPos(2, 0, 2), Blocks.FURNACE.defaultBlockState(), furnace),
                new StructureTemplate.StructureBlockInfo(new BlockPos(3, 0, 3), Blocks.STONE.defaultBlockState(), null));
        BlockPos origin = new BlockPos(0, 65, 0);
        BuildingWrites.Patch place = BuildingWrites.patches(building, origin, BuildingWrites.Mode.SKIP_AIR, -4, 19)[0];
        BuildingWrites.Swap on = BuildingWrites.swap(pocket.states(place), place, pocket);
        assertEquals(3, on.changed());
        assertEquals(Blocks.GLOWSTONE.defaultBlockState(), on.section().getBlockState(0, 1, 0));
        assertEquals(Blocks.STONE.defaultBlockState(), on.section().getBlockState(0, 0, 0), "the pocket stays around it");
        assertEquals(1, on.newBlockEntities().length, "the furnace");
        assertEquals(1, on.removedBlockEntities().length, "the chest the stone replaces");
        assertEquals(3, on.lightChecks().length, "glowstone, furnace and stone all change light");
        assertTrue(!on.pocketOnly());
        // Taking it off again: the stone where the chest stood becomes air, so this is not the pocket again.
        BuildingWrites.Patch clear = BuildingWrites.patches(building, origin, BuildingWrites.Mode.CLEAR, -4, 19)[0];
        BuildingWrites.Swap off = BuildingWrites.swap(BuildingWrites.written(pocket.states(clear), place), clear, pocket);
        assertEquals(Blocks.AIR.defaultBlockState(), off.section().getBlockState(3, 1, 3));
        assertTrue(!off.pocketOnly());
        // A building only in the pocket's empty space comes off as the pocket's own section.
        List<StructureTemplate.StructureBlockInfo> inAir = building.subList(0, 2);
        BuildingWrites.Patch placeInAir = BuildingWrites.patches(inAir, origin, BuildingWrites.Mode.SKIP_AIR, -4, 19)[0];
        BuildingWrites.Patch clearInAir = BuildingWrites.patches(inAir, origin, BuildingWrites.Mode.CLEAR, -4, 19)[0];
        assertTrue(BuildingWrites.swap(BuildingWrites.written(pocket.states(clearInAir), placeInAir), clearInAir, pocket)
                .pocketOnly());
        // Untouched by the swap: the pocket's own containers.
        assertEquals(Blocks.CHEST.defaultBlockState(), pocketStates.get(3, 1, 3));
    }

    private static net.minecraft.core.IdMapper<net.minecraft.core.Holder<net.minecraft.world.level.biome.Biome>> biomeIds() {
        var ids = new net.minecraft.core.IdMapper<net.minecraft.core.Holder<net.minecraft.world.level.biome.Biome>>();
        ids.add(net.minecraft.core.Holder.direct(null));
        return ids;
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
