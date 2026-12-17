package ekuzo.crazyworldprogression.skills;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

class PlacedBlocksCodecTest {
    /** The format saves had before the positions were kept unboxed: a list of longs per dimension. */
    private record OldFormat(Map<String, List<Long>> placed) {
        static final Codec<OldFormat> CODEC = RecordCodecBuilder.create(instance -> instance.group(
                Codec.unboundedMap(Codec.STRING, Codec.LONG.listOf()).optionalFieldOf("placed", Map.of())
                        .forGetter(OldFormat::placed)).apply(instance, OldFormat::new));
    }

    @Test void readsOldSavesAndKeepsEveryPosition() {
        Map<String, List<Long>> positions = Map.of(
                "minecraft:overworld", List.of(1L, -5L, Long.MAX_VALUE, 123_456_789_012L),
                "minecraft:the_nether", List.of(42L));
        Tag old = OldFormat.CODEC.encodeStart(NbtOps.INSTANCE, new OldFormat(positions)).getOrThrow();
        PlacedBlocks loaded = PlacedBlocks.CODEC.parse(NbtOps.INSTANCE, old).getOrThrow();
        Tag saved = PlacedBlocks.CODEC.encodeStart(NbtOps.INSTANCE, loaded).getOrThrow();
        OldFormat reread = OldFormat.CODEC.parse(NbtOps.INSTANCE, saved).getOrThrow();
        assertEquals(positions.keySet(), reread.placed().keySet());
        positions.forEach((dimension, list) ->
                assertEquals(new HashSet<>(list), new HashSet<>(reread.placed().get(dimension))));
    }
}
