package ekuzo.crazyworldprogression.cleanup;

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The loaded entities of one class, per world, kept up to date by the entity load and unload events. Code that needs
 * "every loaded NPC" or "every loaded mob" reads this instead of walking {@code level.getAllEntities()}, which also
 * visits every item, experience orb, projectile and player. With 50-100 players there are thousands of those per
 * world, and such a walk every few ticks adds up. Server thread only.
 */
public final class LoadedEntityIndex<T extends Entity> {
    private final Class<T> type;
    private final Map<ServerLevel, Set<T>> byLevel = new IdentityHashMap<>();

    private LoadedEntityIndex(Class<T> type) {
        this.type = type;
    }

    /** Creates the index and hooks it to the entity events. Call once, during mod initialization. */
    public static <T extends Entity> LoadedEntityIndex<T> track(Class<T> type) {
        LoadedEntityIndex<T> index = new LoadedEntityIndex<>(type);
        ServerEntityEvents.ENTITY_LOAD.register((entity, level) -> {
            if (index.type.isInstance(entity))
                index.byLevel.computeIfAbsent(level, ignored -> new LinkedHashSet<>()).add(index.type.cast(entity));
        });
        // Unload also fires when an entity dies, is discarded or changes world.
        ServerEntityEvents.ENTITY_UNLOAD.register((entity, level) -> {
            if (!index.type.isInstance(entity)) return;
            Set<T> loaded = index.byLevel.get(level);
            if (loaded != null) loaded.remove(index.type.cast(entity));
        });
        ServerLifecycleEvents.SERVER_STOPPED.register(server -> index.byLevel.clear());
        return index;
    }

    /** A copy of the loaded, not removed entities of this class in {@code level}. */
    public List<T> in(ServerLevel level) {
        Set<T> loaded = byLevel.get(level);
        if (loaded == null || loaded.isEmpty()) return List.of();
        List<T> out = new ArrayList<>(loaded.size());
        for (T entity : loaded) if (!entity.isRemoved()) out.add(entity);
        return out;
    }
}
