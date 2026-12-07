package ekuzo.crazyworldprogression.portals;

import ekuzo.crazyworldprogression.CrazyWorldProgression;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

/**
 * Tells a downed raid player's client where their revive point is and how far they may fly from it, or that they
 * are no longer downed ({@code downed} false). The client then gives them block collision and a solid wall at the
 * leash radius instead of spectator noclip; the server's own leash sits {@link RaidDowns#LEASH_SAFETY} further out.
 */
public record RaidLeashPayload(boolean downed, double x, double y, double z, double radius) implements CustomPacketPayload {
    public static final Type<RaidLeashPayload> TYPE = new Type<>(CrazyWorldProgression.id("raid_leash"));
    public static final StreamCodec<RegistryFriendlyByteBuf, RaidLeashPayload> CODEC = StreamCodec.composite(
            ByteBufCodecs.BOOL, RaidLeashPayload::downed, ByteBufCodecs.DOUBLE, RaidLeashPayload::x,
            ByteBufCodecs.DOUBLE, RaidLeashPayload::y, ByteBufCodecs.DOUBLE, RaidLeashPayload::z,
            ByteBufCodecs.DOUBLE, RaidLeashPayload::radius, RaidLeashPayload::new);
    public static final RaidLeashPayload NONE = new RaidLeashPayload(false, 0, 0, 0, 0);

    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
