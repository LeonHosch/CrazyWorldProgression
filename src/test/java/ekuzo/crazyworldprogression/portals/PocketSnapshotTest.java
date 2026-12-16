package ekuzo.crazyworldprogression.portals;

import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.shorts.Short2ObjectOpenHashMap;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.DataLayer;
import net.minecraft.world.level.chunk.PalettedContainer;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PocketSnapshotTest {
    private static final int MIN_SECTION = -4, MAX_SECTION = 19;

    @BeforeAll static void bootstrap() { SharedConstants.tryDetectVersion(); Bootstrap.bootStrap(); }

    /** A pocket of a few blocks across section borders, with a chest that has data. */
    private static List<StructureTemplate.StructureBlockInfo> blocks() {
        CompoundTag chest = new CompoundTag();
        chest.putString("id", "minecraft:chest");
        chest.putString("CustomName", "\"Loot\"");
        return List.of(
                new StructureTemplate.StructureBlockInfo(new BlockPos(0, 0, 0), Blocks.STONE.defaultBlockState(), null),
                new StructureTemplate.StructureBlockInfo(new BlockPos(20, 1, 0), Blocks.GLOWSTONE.defaultBlockState(), null),
                new StructureTemplate.StructureBlockInfo(new BlockPos(1, 17, 1), Blocks.CHEST.defaultBlockState(), chest),
                new StructureTemplate.StructureBlockInfo(new BlockPos(2, 0, 2), Blocks.AIR.defaultBlockState(), null));
    }

    /** Every block of a plan, by world position. */
    private static Map<BlockPos, BlockState> placed(SectionPlan plan) {
        Map<BlockPos, BlockState> result = new HashMap<>();
        for (SectionPlan.Column column : plan.columns)
            for (SectionPlan.Placed section : column.sections())
                for (int y = 0; y < 16; y++)
                    for (int z = 0; z < 16; z++)
                        for (int x = 0; x < 16; x++) {
                            BlockState state = section.states().get(x, y, z);
                            if (!state.isAir()) result.put(new BlockPos((column.chunkX() << 4) + x,
                                    (section.sectionY() << 4) + y, (column.chunkZ() << 4) + z), state);
                        }
        return result;
    }

    private static Map<BlockPos, BlockState> expected(BlockPos origin) {
        return Map.of(origin, Blocks.STONE.defaultBlockState(),
                origin.offset(20, 1, 0), Blocks.GLOWSTONE.defaultBlockState(),
                origin.offset(1, 17, 1), Blocks.CHEST.defaultBlockState());
    }

    @Test void restorePlanCoversTheWholeVolumeAndChecksLight() {
        BlockPos workshop = new BlockPos(0, 64, 0);
        // 40 x 20 x 8 blocks: sections x 0..2, y 4..5, z 0; blocks only in three of them.
        PocketSnapshot snapshot = PocketSnapshot.fromBlocks(workshop, 40, 20, 8, blocks());
        SectionPlan plan = SectionPlan.prepare(snapshot, workshop, MIN_SECTION, MAX_SECTION, true, null, true);
        assertFalse(plan.lightCopied, "a restore never copies light");
        int air = 0, filled = 0;
        java.util.Set<Long> seen = new java.util.HashSet<>();
        for (SectionPlan.Column column : plan.columns)
            for (SectionPlan.Placed section : column.sections()) {
                assertTrue(seen.add(SectionPos.asLong(column.chunkX(), section.sectionY(), column.chunkZ())));
                if (section.isAir()) {
                    air++;
                    assertEquals(0, section.blocks());
                } else {
                    filled++;
                    assertNotNull(section.lightChecks(), "light is checked where a restore writes");
                }
            }
        assertEquals(3, filled);
        assertEquals(3 * 2 * 1 - 3, air);
        assertEquals(3, plan.totalBlocks);
        // A normal build leaves the empty sections out.
        SectionPlan build = SectionPlan.prepare(snapshot, workshop, MIN_SECTION, MAX_SECTION, true, null, false);
        for (SectionPlan.Column column : build.columns)
            for (SectionPlan.Placed section : column.sections()) assertFalse(section.isAir());
    }

    @Test void alignedDestinationUsesTheSnapshotSectionsAsTheyAre() {
        BlockPos workshop = new BlockPos(3, 64, -5);
        PocketSnapshot snapshot = PocketSnapshot.fromBlocks(workshop, 21, 18, 2, blocks());
        BlockPos destination = workshop.offset(32, -16, -48);
        SectionPlan plan = SectionPlan.prepare(snapshot, destination, MIN_SECTION, MAX_SECTION, true);
        assertTrue(plan.aligned);
        assertFalse(plan.lightCopied, "a snapshot from a structure file has no light to copy");
        assertEquals(expected(destination), placed(plan));
        assertEquals(3, plan.totalBlocks);
        for (SectionPlan.Column column : plan.columns)
            for (SectionPlan.Placed section : column.sections())
                assertShared(snapshot, section, column);
    }

    /** Aligned sections share the snapshot's containers (the build copies them when writing). */
    private static void assertShared(PocketSnapshot snapshot, SectionPlan.Placed section, SectionPlan.Column column) {
        boolean found = false;
        for (PocketSnapshot.Section source : snapshot.sections.values()) found |= source.states() == section.states();
        assertTrue(found, "section " + column.chunkX() + "," + section.sectionY() + "," + column.chunkZ());
    }

    @Test void otherDestinationsAreLaidOutAgainWithLightChecks() {
        BlockPos workshop = new BlockPos(3, 64, -5);
        PocketSnapshot snapshot = PocketSnapshot.fromBlocks(workshop, 21, 18, 2, blocks());
        BlockPos destination = new BlockPos(-10, 64, 7);
        SectionPlan plan = SectionPlan.prepare(snapshot, destination, MIN_SECTION, MAX_SECTION, true);
        assertFalse(plan.aligned);
        assertFalse(plan.lightCopied);
        assertEquals(expected(destination), placed(plan));
        long checks = 0, blockEntities = 0;
        for (SectionPlan.Column column : plan.columns)
            for (SectionPlan.Placed section : column.sections()) {
                assertNotNull(section.lightChecks());
                checks += section.lightChecks().length;
                for (int i = 0; i < section.blockEntities().length; i++) {
                    blockEntities++;
                    int index = section.blockEntities()[i];
                    BlockPos pos = new BlockPos((column.chunkX() << 4) + PocketSnapshot.indexX(index),
                            (section.sectionY() << 4) + PocketSnapshot.indexY(index),
                            (column.chunkZ() << 4) + PocketSnapshot.indexZ(index));
                    assertEquals(destination.offset(1, 17, 1), pos);
                    assertEquals("\"Loot\"", section.blockEntityData()[i].getStringOr("CustomName", ""));
                }
            }
        // Stone and glowstone block light differently from air; the chest lets light through like air does.
        assertTrue(checks >= 2, "light checks: " + checks);
        assertEquals(1, blockEntities);
    }

    @Test void sectionsOutsideTheWorldAreLeftOut() {
        BlockPos workshop = new BlockPos(0, 0, 0);
        PocketSnapshot snapshot = PocketSnapshot.fromBlocks(workshop, 21, 18, 2, blocks());
        // Section 19 is the top one; the chest's section would be 20.
        SectionPlan plan = SectionPlan.prepare(snapshot, new BlockPos(0, 19 * 16, 0), MIN_SECTION, MAX_SECTION, true);
        assertEquals(2, plan.totalBlocks);
    }

    @Test void lightIsCopiedOnlyWhenAlignedAndNextToBlocks() {
        Long2ObjectMap<PocketSnapshot.Section> sections = new Long2ObjectOpenHashMap<>();
        PalettedContainer<BlockState> states = PocketSnapshot.emptyContainer();
        states.getAndSetUnchecked(4, 4, 4, Blocks.STONE.defaultBlockState());
        sections.put(SectionPos.asLong(0, 4, 0), new PocketSnapshot.Section(states, new Short2ObjectOpenHashMap<>()));
        Long2ObjectMap<PocketSnapshot.Light> light = new Long2ObjectOpenHashMap<>();
        light.put(SectionPos.asLong(0, 4, 0), new PocketSnapshot.Light(new DataLayer(15), new DataLayer()));
        light.put(SectionPos.asLong(0, 3, 0), new PocketSnapshot.Light(new DataLayer(7), null));
        light.put(SectionPos.asLong(5, 4, 0), new PocketSnapshot.Light(new DataLayer(15), null)); // far away
        PocketSnapshot snapshot = PocketSnapshot.fromCapture(new BlockPos(0, 64, 0), new BlockPos(15, 79, 15), sections, light);

        SectionPlan aligned = SectionPlan.prepare(snapshot, new BlockPos(16, 80, -32), MIN_SECTION, MAX_SECTION, true);
        assertTrue(aligned.lightCopied);
        int lightSections = 0;
        for (SectionPlan.Column column : aligned.columns) {
            lightSections += column.light().length;
            for (SectionPlan.Placed section : column.sections()) assertNull(section.lightChecks());
        }
        assertEquals(2, lightSections, "the far section's light is left out");

        assertFalse(SectionPlan.prepare(snapshot, new BlockPos(16, 80, -32), MIN_SECTION, MAX_SECTION, false).lightCopied);
        assertFalse(SectionPlan.prepare(snapshot, new BlockPos(17, 80, -32), MIN_SECTION, MAX_SECTION, true).lightCopied);
    }

    @Test void blocksOutsideTheBoundsAreCutAndThenLightIsNotTrusted() {
        Long2ObjectMap<PocketSnapshot.Section> sections = new Long2ObjectOpenHashMap<>();
        PalettedContainer<BlockState> states = PocketSnapshot.emptyContainer();
        states.getAndSetUnchecked(1, 1, 1, Blocks.STONE.defaultBlockState());
        states.getAndSetUnchecked(9, 1, 1, Blocks.DIRT.defaultBlockState()); // outside the bounds below
        sections.put(SectionPos.asLong(0, 4, 0), new PocketSnapshot.Section(states, new Short2ObjectOpenHashMap<>()));
        Long2ObjectMap<PocketSnapshot.Light> light = new Long2ObjectOpenHashMap<>();
        light.put(SectionPos.asLong(0, 4, 0), new PocketSnapshot.Light(new DataLayer(15), null));
        PocketSnapshot snapshot = PocketSnapshot.fromCapture(new BlockPos(0, 64, 0), new BlockPos(4, 70, 4), sections, light);
        assertEquals(1, snapshot.blockCount());
        assertFalse(snapshot.hasLight());
        assertEquals(5, snapshot.sizeX);
    }

    @Test void fileRoundTripKeepsBlocksBlockEntitiesAndLight() {
        BlockPos workshop = new BlockPos(3, 64, -5);
        PocketSnapshot fromBlocks = PocketSnapshot.fromBlocks(workshop, 21, 18, 2, blocks());
        DataLayer sky = new DataLayer();
        sky.set(1, 2, 3, 9);
        Long2ObjectMap<PocketSnapshot.Light> light = new Long2ObjectOpenHashMap<>();
        light.put(SectionPos.asLong(0, 4, -1), new PocketSnapshot.Light(sky, new DataLayer(4)));
        PocketSnapshot snapshot = new PocketSnapshot(fromBlocks.originX, fromBlocks.originY, fromBlocks.originZ,
                fromBlocks.sizeX, fromBlocks.sizeY, fromBlocks.sizeZ, fromBlocks.sections, light);

        PocketSnapshot read = PocketSnapshot.read(snapshot.write(1234), 1234);
        assertEquals(21, read.sizeX);
        assertEquals(snapshot.blockCount(), read.blockCount());
        SectionPlan plan = SectionPlan.prepare(read, workshop, MIN_SECTION, MAX_SECTION, true);
        assertEquals(expected(workshop), placed(plan));
        PocketSnapshot.Light readLight = read.light.get(SectionPos.asLong(0, 4, -1));
        assertEquals(9, readLight.sky().get(1, 2, 3));
        assertEquals(0, readLight.sky().get(0, 0, 0));
        assertTrue(readLight.block().isDefinitelyFilledWith(4));
        int blockEntities = 0;
        for (PocketSnapshot.Section section : read.sections.values()) {
            for (CompoundTag data : section.blockEntities().values()) {
                assertEquals("\"Loot\"", data.getStringOr("CustomName", ""));
                blockEntities++;
            }
        }
        assertEquals(1, blockEntities);
        assertThrows(IllegalArgumentException.class, () -> PocketSnapshot.read(snapshot.write(1234), 1235));
    }

    @Test void instancesLineUpWithTheWorkshopWithinFifteenBlocks() {
        BlockPos centred = new BlockPos(-50, 64, -37);
        BlockPos aligned = PortalService.alignedInstanceOrigin(centred, new BlockPos(3, 70, -5), 40, -64, 320);
        assertEquals(Math.floorMod(3, 16), Math.floorMod(aligned.getX(), 16));
        assertEquals(Math.floorMod(70, 16), Math.floorMod(aligned.getY(), 16));
        assertEquals(Math.floorMod(-5, 16), Math.floorMod(aligned.getZ(), 16));
        assertTrue(aligned.getX() - centred.getX() >= 0 && aligned.getX() - centred.getX() < 16);
        assertTrue(aligned.getY() - centred.getY() >= 0 && aligned.getY() - centred.getY() < 16);
        assertEquals(centred, PortalService.alignedInstanceOrigin(centred, null, 40, -64, 320));
        // Too tall to move up: moved down a section instead.
        BlockPos tall = PortalService.alignedInstanceOrigin(new BlockPos(0, 64, 0), new BlockPos(0, 70, 0), 254, -64, 320);
        assertEquals(54, tall.getY());
        assertArrayEquals(new int[] {0, 0}, new int[] {tall.getX(), tall.getZ()});
    }
}
