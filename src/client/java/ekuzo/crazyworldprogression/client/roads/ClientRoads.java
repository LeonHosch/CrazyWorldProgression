package ekuzo.crazyworldprogression.client.roads;

import ekuzo.crazyworldprogression.roads.RoadNetworking;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;

/**
 * The roads of the world the player is in, as the server sent them (real roads only, with the mount speed of every
 * road block), and the route settings. The map is replaced, never changed, so the route planner can read it from
 * another thread.
 */
public final class ClientRoads {
    /** An empty world: no roads. */
    public record Snapshot(String dimension, Long2ObjectMap<short[]> chunks, int maxSpeed, int version) {
        public int speedAt(int x, int z) {
            short[] speeds = chunks.get(((long) (x >> 4) << 32) | ((z >> 4) & 0xFFFFFFFFL));
            return speeds == null ? 0 : speeds[((z & 15) << 4) | (x & 15)];
        }
    }

    private static volatile RoadNetworking.SettingsPayload settings = new RoadNetworking.SettingsPayload(100, 2.0, 12, 256, 2);
    private static volatile Snapshot snapshot = new Snapshot("", new Long2ObjectOpenHashMap<>(), 100, 0);
    private static int version;

    private ClientRoads() { }

    public static void initialize() {
        ClientPlayNetworking.registerGlobalReceiver(RoadNetworking.SettingsPayload.TYPE, (payload, context) -> settings = payload);
        ClientPlayNetworking.registerGlobalReceiver(RoadNetworking.ChunksPayload.TYPE, (payload, context) -> receive(payload));
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) ->
                snapshot = new Snapshot("", new Long2ObjectOpenHashMap<>(), 100, ++version));
    }

    public static RoadNetworking.SettingsPayload settings() { return settings; }

    public static Snapshot snapshot() { return snapshot; }

    private static void receive(RoadNetworking.ChunksPayload payload) {
        Snapshot current = snapshot;
        boolean fresh = payload.reset() || !payload.dimension().equals(current.dimension());
        Long2ObjectOpenHashMap<short[]> chunks = fresh ? new Long2ObjectOpenHashMap<>() : new Long2ObjectOpenHashMap<>(current.chunks());
        // The fastest road only ever grows here (it keeps the planner's estimate safe when roads go away).
        int max = fresh ? 1 : current.maxSpeed();
        for (Long2ObjectMap.Entry<short[]> entry : RoadNetworking.decode(payload.data()).long2ObjectEntrySet()) {
            short[] speeds = entry.getValue();
            if (speeds == null) {
                chunks.remove(entry.getLongKey());
                continue;
            }
            chunks.put(entry.getLongKey(), speeds);
            for (short speed : speeds) max = Math.max(max, speed);
        }
        snapshot = new Snapshot(payload.dimension(), chunks, max, ++version);
    }
}
