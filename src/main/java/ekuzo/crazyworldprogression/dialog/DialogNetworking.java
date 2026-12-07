package ekuzo.crazyworldprogression.dialog;

import ekuzo.crazyworldprogression.CrazyWorldProgression;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

import java.util.List;

/** The dialog window: the server sends a node (or close), the client answers with the chosen option. */
public final class DialogNetworking {
    private DialogNetworking() { }

    /** One node: who speaks, what they say and the options the player may pick now; {@code close} closes the window. */
    public record DialogPayload(String speaker, String text, List<String> options, boolean close) implements CustomPacketPayload {
        public static final Type<DialogPayload> TYPE = new Type<>(CrazyWorldProgression.id("dialog"));
        public static final StreamCodec<RegistryFriendlyByteBuf, DialogPayload> CODEC = StreamCodec.composite(
                ByteBufCodecs.STRING_UTF8, DialogPayload::speaker, ByteBufCodecs.STRING_UTF8, DialogPayload::text,
                ByteBufCodecs.STRING_UTF8.apply(ByteBufCodecs.list(32)), DialogPayload::options,
                ByteBufCodecs.BOOL, DialogPayload::close, DialogPayload::new);
        public static final DialogPayload CLOSE = new DialogPayload("", "", List.of(), true);

        public DialogPayload {
            options = List.copyOf(options);
        }

        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    /** The option the player picked (its place in the list they were sent), or -1 to leave. */
    public record ChoosePayload(int option) implements CustomPacketPayload {
        public static final Type<ChoosePayload> TYPE = new Type<>(CrazyWorldProgression.id("dialog_choose"));
        public static final StreamCodec<RegistryFriendlyByteBuf, ChoosePayload> CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, ChoosePayload::option, ChoosePayload::new);

        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    static void initialize() {
        PayloadTypeRegistry.clientboundPlay().register(DialogPayload.TYPE, DialogPayload.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(ChoosePayload.TYPE, ChoosePayload.CODEC);
        ServerPlayNetworking.registerGlobalReceiver(ChoosePayload.TYPE, (payload, context) ->
                context.server().execute(() -> DialogService.choose(context.player(), payload.option())));
    }
}
