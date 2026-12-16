package ekuzo.crazyworldprogression.mixin;

import net.minecraft.world.level.chunk.LevelChunkSection;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** Lets clearing count a section's blocks for its log line without reading all 4096 of them. */
@Mixin(LevelChunkSection.class)
public interface LevelChunkSectionAccessor {
    @Accessor("nonEmptyBlockCount")
    short cwp$nonEmptyBlockCount();
}
