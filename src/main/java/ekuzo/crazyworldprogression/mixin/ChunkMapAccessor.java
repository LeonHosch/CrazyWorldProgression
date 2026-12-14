package ekuzo.crazyworldprogression.mixin;

import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import net.minecraft.server.level.ChunkMap;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** The entities a level tracks for players, to show or hide quest props again when a quest changes (QuestProps). */
@Mixin(ChunkMap.class)
public interface ChunkMapAccessor {
    @Accessor("entityMap") Int2ObjectMap<?> cwp$entityMap();
}
