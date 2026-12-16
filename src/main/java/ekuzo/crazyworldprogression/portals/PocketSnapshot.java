package ekuzo.crazyworldprogression.portals;

import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.shorts.Short2ObjectMap;
import it.unimi.dsi.fastutil.shorts.Short2ObjectOpenHashMap;
import com.mojang.serialization.Codec;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.DataLayer;
import net.minecraft.world.level.chunk.PalettedContainer;
import net.minecraft.world.level.chunk.Strategy;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate;

import java.util.List;

/**
 * A saved pocket in the shape Minecraft keeps chunks in: one 16 x 16 x 16 block container per section of the
 * workshop it was saved from, plus the light the workshop had around it. Placing it into a world whose sections line
 * up with the workshop's (same position modulo 16) is a copy per section instead of one write per block, and the
 * light can be copied too instead of being worked out again block by block.
 * <p>
 * Sections hold only blocks inside the pocket's bounds; everything else in them is air. Sections that are completely
 * air are not stored. Instances never change a snapshot: whoever places it copies the containers first.
 */
public final class PocketSnapshot {
    /** Version of the file layout written by {@link #write()}. */
    static final int FORMAT = 1;
    static final BlockState AIR = Blocks.AIR.defaultBlockState();
    /** Same strategy and codec as chunk sections use, without needing the world's registries. */
    static final Strategy<BlockState> STRATEGY = Strategy.createForBlockStates(Block.BLOCK_STATE_REGISTRY);
    static final Codec<PalettedContainer<BlockState>> CODEC = PalettedContainer.codecRW(BlockState.CODEC, STRATEGY, AIR);

    /** World position in the workshop of the pocket's lowest corner, and its size. */
    final int originX, originY, originZ, sizeX, sizeY, sizeZ;
    /** Block sections keyed by {@link SectionPos#asLong(int, int, int)} in the workshop's section coordinates. */
    final Long2ObjectMap<Section> sections;
    /**
     * Light of the stored sections and of the sections around them, as the workshop had it, keyed like sections.
     * Empty when the light cannot be copied (an old pocket, or blocks outside the bounds shared a section).
     */
    final Long2ObjectMap<Light> light;

    /** One section's blocks and the data of its block entities, keyed by {@link #index(int, int, int)}. */
    record Section(PalettedContainer<BlockState> states, Short2ObjectMap<CompoundTag> blockEntities) { }

    /** A section's sky and block light; either may be missing. */
    record Light(DataLayer sky, DataLayer block) { }

    PocketSnapshot(int originX, int originY, int originZ, int sizeX, int sizeY, int sizeZ,
                   Long2ObjectMap<Section> sections, Long2ObjectMap<Light> light) {
        this.originX = originX; this.originY = originY; this.originZ = originZ;
        this.sizeX = sizeX; this.sizeY = sizeY; this.sizeZ = sizeZ;
        this.sections = sections;
        this.light = light;
    }

    static PalettedContainer<BlockState> emptyContainer() {
        return new PalettedContainer<>(AIR, STRATEGY);
    }

    /** Index of a block inside its section, in the order Minecraft stores sections (y, then z, then x). */
    static short index(int x, int y, int z) {
        return (short) ((y & 15) << 8 | (z & 15) << 4 | x & 15);
    }

    static int indexX(int index) { return index & 15; }
    static int indexY(int index) { return index >> 8 & 15; }
    static int indexZ(int index) { return index >> 4 & 15; }

    boolean hasLight() { return !light.isEmpty(); }

    /** Blocks other than air. */
    long blockCount() {
        long[] count = new long[1];
        for (Section section : sections.values())
            section.states().count((state, amount) -> { if (!state.isAir()) count[0] += amount; });
        return count[0];
    }

    /**
     * Builds a snapshot from sections copied out of the workshop. Blocks outside the bounds (first to last, world
     * coordinates) are turned into air. If that changed anything, the light is dropped, because the workshop's light
     * was shaped by blocks the pocket does not contain.
     */
    static PocketSnapshot fromCapture(BlockPos first, BlockPos last, Long2ObjectMap<Section> captured,
                                      Long2ObjectMap<Light> light) {
        boolean masked = false;
        Long2ObjectMap<Section> sections = new Long2ObjectOpenHashMap<>();
        for (Long2ObjectMap.Entry<Section> entry : captured.long2ObjectEntrySet()) {
            long key = entry.getLongKey();
            Section section = entry.getValue();
            int baseX = SectionPos.x(key) << 4, baseY = SectionPos.y(key) << 4, baseZ = SectionPos.z(key) << 4;
            boolean inside = baseX >= first.getX() && baseX + 15 <= last.getX() && baseY >= first.getY()
                    && baseY + 15 <= last.getY() && baseZ >= first.getZ() && baseZ + 15 <= last.getZ();
            if (!inside) {
                for (int y = 0; y < 16; y++)
                    for (int z = 0; z < 16; z++)
                        for (int x = 0; x < 16; x++) {
                            int worldX = baseX + x, worldY = baseY + y, worldZ = baseZ + z;
                            if (worldX >= first.getX() && worldX <= last.getX() && worldY >= first.getY()
                                    && worldY <= last.getY() && worldZ >= first.getZ() && worldZ <= last.getZ()) continue;
                            if (section.states().getAndSetUnchecked(x, y, z, AIR).isAir()) continue;
                            masked = true;
                            section.blockEntities().remove(index(x, y, z));
                        }
            }
            if (!onlyAir(section.states())) sections.put(key, section);
        }
        return new PocketSnapshot(first.getX(), first.getY(), first.getZ(), last.getX() - first.getX() + 1,
                last.getY() - first.getY() + 1, last.getZ() - first.getZ() + 1, sections,
                masked ? new Long2ObjectOpenHashMap<>() : light);
    }

    /**
     * Builds a snapshot from a structure template's blocks (pockets saved before snapshots existed, or imported from
     * a content pack). Sections are laid out as if the template's first corner stood at origin. There is no light.
     */
    static PocketSnapshot fromBlocks(BlockPos origin, int sizeX, int sizeY, int sizeZ,
                                     List<StructureTemplate.StructureBlockInfo> blocks) {
        Long2ObjectMap<Section> sections = new Long2ObjectOpenHashMap<>();
        for (StructureTemplate.StructureBlockInfo info : blocks) {
            if (info.state().isAir()) continue;
            int x = origin.getX() + info.pos().getX(), y = origin.getY() + info.pos().getY(),
                    z = origin.getZ() + info.pos().getZ();
            Section section = sections.computeIfAbsent(SectionPos.asLong(x >> 4, y >> 4, z >> 4),
                    ignored -> new Section(emptyContainer(), new Short2ObjectOpenHashMap<>()));
            section.states().getAndSetUnchecked(x & 15, y & 15, z & 15, info.state());
            if (info.nbt() != null) section.blockEntities().put(index(x, y, z), info.nbt());
        }
        return new PocketSnapshot(origin.getX(), origin.getY(), origin.getZ(), sizeX, sizeY, sizeZ, sections,
                new Long2ObjectOpenHashMap<>());
    }

    static boolean onlyAir(PalettedContainer<BlockState> states) {
        return !states.maybeHas(state -> !state.isAir());
    }

    /** Calls visitor for every block other than air, with its position relative to the pocket's first corner. */
    void forEachBlock(BlockVisitor visitor) {
        for (Long2ObjectMap.Entry<Section> entry : sections.long2ObjectEntrySet()) {
            long key = entry.getLongKey();
            Section section = entry.getValue();
            int baseX = (SectionPos.x(key) << 4) - originX, baseY = (SectionPos.y(key) << 4) - originY,
                    baseZ = (SectionPos.z(key) << 4) - originZ;
            for (int y = 0; y < 16; y++)
                for (int z = 0; z < 16; z++)
                    for (int x = 0; x < 16; x++) {
                        BlockState state = section.states().get(x, y, z);
                        if (state.isAir()) continue;
                        visitor.accept(baseX + x, baseY + y, baseZ + z, state, section.blockEntities().get(index(x, y, z)));
                    }
        }
    }

    @FunctionalInterface
    interface BlockVisitor {
        void accept(int x, int y, int z, BlockState state, CompoundTag blockEntity);
    }

    // File layout -------------------------------------------------------------------------------------------------

    CompoundTag write(int dataVersion) {
        CompoundTag root = new CompoundTag();
        root.putInt("Format", FORMAT);
        root.putInt("DataVersion", dataVersion);
        root.putIntArray("Origin", new int[] { originX, originY, originZ });
        root.putIntArray("Size", new int[] { sizeX, sizeY, sizeZ });
        ListTag list = new ListTag();
        for (Long2ObjectMap.Entry<Section> entry : sections.long2ObjectEntrySet()) {
            CompoundTag tag = new CompoundTag();
            tag.putIntArray("Pos", position(entry.getLongKey()));
            tag.put("Blocks", CODEC.encodeStart(NbtOps.INSTANCE, entry.getValue().states()).getOrThrow());
            if (!entry.getValue().blockEntities().isEmpty()) {
                ListTag blockEntities = new ListTag();
                for (Short2ObjectMap.Entry<CompoundTag> blockEntity : entry.getValue().blockEntities().short2ObjectEntrySet()) {
                    CompoundTag item = new CompoundTag();
                    item.putShort("Index", blockEntity.getShortKey());
                    item.put("Data", blockEntity.getValue());
                    blockEntities.add(item);
                }
                tag.put("BlockEntities", blockEntities);
            }
            list.add(tag);
        }
        root.put("Sections", list);
        ListTag lights = new ListTag();
        for (Long2ObjectMap.Entry<Light> entry : light.long2ObjectEntrySet()) {
            CompoundTag tag = new CompoundTag();
            tag.putIntArray("Pos", position(entry.getLongKey()));
            writeLayer(tag, "Sky", entry.getValue().sky());
            writeLayer(tag, "Block", entry.getValue().block());
            lights.add(tag);
        }
        root.put("Light", lights);
        return root;
    }

    /** Reads a snapshot written by {@link #write(int)}; throws when the layout or game version does not match. */
    static PocketSnapshot read(CompoundTag root, int dataVersion) {
        int format = root.getIntOr("Format", -1);
        if (format != FORMAT) throw new IllegalArgumentException("unknown pocket snapshot format " + format);
        int saved = root.getIntOr("DataVersion", -1);
        // Block states are stored by name without Minecraft's upgrade step, so another game version reads the
        // structure file instead (which Minecraft does upgrade).
        if (saved != dataVersion) throw new IllegalArgumentException("pocket snapshot is from game data version " + saved);
        int[] origin = root.getIntArray("Origin").orElseThrow();
        int[] size = root.getIntArray("Size").orElseThrow();
        Long2ObjectMap<Section> sections = new Long2ObjectOpenHashMap<>();
        for (Tag element : root.getListOrEmpty("Sections")) {
            CompoundTag tag = (CompoundTag) element;
            PalettedContainer<BlockState> states = CODEC.parse(NbtOps.INSTANCE, tag.get("Blocks")).getOrThrow();
            Short2ObjectMap<CompoundTag> blockEntities = new Short2ObjectOpenHashMap<>();
            for (Tag item : tag.getListOrEmpty("BlockEntities")) {
                CompoundTag blockEntity = (CompoundTag) item;
                blockEntities.put(blockEntity.getShortOr("Index", (short) 0), blockEntity.getCompoundOrEmpty("Data"));
            }
            sections.put(key(tag.getIntArray("Pos").orElseThrow()), new Section(states, blockEntities));
        }
        Long2ObjectMap<Light> light = new Long2ObjectOpenHashMap<>();
        for (Tag element : root.getListOrEmpty("Light")) {
            CompoundTag tag = (CompoundTag) element;
            light.put(key(tag.getIntArray("Pos").orElseThrow()), new Light(readLayer(tag, "Sky"), readLayer(tag, "Block")));
        }
        return new PocketSnapshot(origin[0], origin[1], origin[2], size[0], size[1], size[2], sections, light);
    }

    private static int[] position(long key) {
        return new int[] { SectionPos.x(key), SectionPos.y(key), SectionPos.z(key) };
    }

    private static long key(int[] position) {
        return SectionPos.asLong(position[0], position[1], position[2]);
    }

    /** A layer of one value is stored as that value; others as their 2048 bytes. */
    private static void writeLayer(CompoundTag tag, String name, DataLayer layer) {
        if (layer == null) return;
        if (layer.isDefinitelyHomogenous()) {
            for (int value = 0; value < 16; value++)
                if (layer.isDefinitelyFilledWith(value)) {
                    tag.putByte(name + "Value", (byte) value);
                    return;
                }
        }
        tag.putByteArray(name, layer.copy().getData());
    }

    private static DataLayer readLayer(CompoundTag tag, String name) {
        byte[] data = tag.getByteArray(name).orElse(null);
        if (data != null && data.length == DataLayer.SIZE) return new DataLayer(data);
        return tag.getByte(name + "Value").map(value -> new DataLayer(value & 15)).orElse(null);
    }
}
