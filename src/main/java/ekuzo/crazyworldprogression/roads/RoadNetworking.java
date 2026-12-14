package ekuzo.crazyworldprogression.roads;

import ekuzo.crazyworldprogression.CrazyWorldProgression;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * The road network sent to players: the settings the client's route planner needs, and the real roads of the world
 * they are in, chunk by chunk (only chunks with roads; a chunk sent without roads lost them).
 */
public final class RoadNetworking {
    /** Chunks per packet, so a packet stays far below the size limit. */
    static final int BATCH = 400;

    private RoadNetworking() { }

    /** What the client's route planner needs from roads.yml. */
    public record SettingsPayload(int defaultSpeed, double offroadPenalty, int rerouteDistance, int entryRange, int bridgeGap)
            implements CustomPacketPayload {
        public static final Type<SettingsPayload> TYPE = new Type<>(CrazyWorldProgression.id("road_settings"));
        public static final StreamCodec<RegistryFriendlyByteBuf, SettingsPayload> CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, SettingsPayload::defaultSpeed, ByteBufCodecs.DOUBLE, SettingsPayload::offroadPenalty,
                ByteBufCodecs.VAR_INT, SettingsPayload::rerouteDistance, ByteBufCodecs.VAR_INT, SettingsPayload::entryRange,
                ByteBufCodecs.VAR_INT, SettingsPayload::bridgeGap, SettingsPayload::new);

        static SettingsPayload of(RoadSettings.Values values) {
            return new SettingsPayload(values.defaultSpeed(), values.offroadPenalty(), values.rerouteDistance(),
                    values.entryRange(), values.bridgeGap());
        }

        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    /**
     * Road chunks of a dimension; {@code reset}: forget every road of that dimension first (the first packet of a full
     * send). {@code data} is {@link #encode}d.
     */
    public record ChunksPayload(String dimension, boolean reset, byte[] data) implements CustomPacketPayload {
        public static final Type<ChunksPayload> TYPE = new Type<>(CrazyWorldProgression.id("road_chunks"));
        public static final StreamCodec<RegistryFriendlyByteBuf, ChunksPayload> CODEC = StreamCodec.composite(
                ByteBufCodecs.STRING_UTF8, ChunksPayload::dimension, ByteBufCodecs.BOOL, ChunksPayload::reset,
                ByteBufCodecs.BYTE_ARRAY, ChunksPayload::data, ChunksPayload::new);

        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    public static void registerPayloadTypes() {
        PayloadTypeRegistry.clientboundPlay().register(SettingsPayload.TYPE, SettingsPayload.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(ChunksPayload.TYPE, ChunksPayload.CODEC);
    }

    /** Packets for these chunks (null value: the chunk has no roads any more); a full send starts with {@code reset}. */
    static List<ChunksPayload> packets(String dimension, Map<Long, short[]> chunks, boolean reset) {
        List<ChunksPayload> packets = new ArrayList<>();
        List<Map.Entry<Long, short[]>> entries = new ArrayList<>(chunks.entrySet());
        for (int from = 0; from < entries.size() || from == 0 && reset; from += BATCH) {
            List<Map.Entry<Long, short[]>> batch = entries.subList(Math.min(from, entries.size()), Math.min(from + BATCH, entries.size()));
            packets.add(new ChunksPayload(dimension, reset && from == 0, encode(batch)));
            if (entries.isEmpty()) break;
        }
        return packets;
    }

    /** Count, then per chunk: key, a 256-bit mask of road columns, and the speed (percent) of each road column. */
    public static byte[] encode(List<Map.Entry<Long, short[]>> chunks) {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(bytes)) {
            out.writeInt(chunks.size());
            for (Map.Entry<Long, short[]> entry : chunks) {
                out.writeLong(entry.getKey());
                short[] speeds = entry.getValue();
                long[] mask = new long[4];
                if (speeds != null) for (int i = 0; i < 256; i++) if (speeds[i] > 0) mask[i >> 6] |= 1L << (i & 63);
                for (long word : mask) out.writeLong(word);
                if (speeds != null) for (int i = 0; i < 256; i++) if (speeds[i] > 0) out.writeShort(speeds[i]);
            }
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        }
        return bytes.toByteArray();
    }

    /** The chunks of {@link #encode}; a chunk without roads maps to null. */
    public static Long2ObjectMap<short[]> decode(byte[] data) {
        Long2ObjectOpenHashMap<short[]> chunks = new Long2ObjectOpenHashMap<>();
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(data))) {
            int count = in.readInt();
            for (int c = 0; c < count; c++) {
                long key = in.readLong();
                long[] mask = {in.readLong(), in.readLong(), in.readLong(), in.readLong()};
                short[] speeds = null;
                for (int i = 0; i < 256; i++) {
                    if ((mask[i >> 6] & (1L << (i & 63))) == 0) continue;
                    if (speeds == null) speeds = new short[256];
                    speeds[i] = in.readShort();
                }
                chunks.put(key, speeds);
            }
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        }
        return chunks;
    }
}
