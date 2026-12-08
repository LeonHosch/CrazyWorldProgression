package ekuzo.crazyworldprogression.npc;

import com.mojang.serialization.Codec;
import ekuzo.crazyworldprogression.CrazyWorldProgression;
import net.fabricmc.fabric.api.attachment.v1.AttachmentRegistry;
import net.fabricmc.fabric.api.attachment.v1.AttachmentType;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Reputation players collect with NPCs whose definition has {@code reputation: true} (or bounds): quest rewards,
 * dialogs and scripts (add_reputation) change it; quests and portals can require it. Saved on the player, kept on death.
 */
public final class Reputation {
    /** Registered when this class loads (CwpContent), so saved reputation loads even while the part is off. */
    public static final AttachmentType<Map<String, Long>> STORE = AttachmentRegistry.create(CrazyWorldProgression.id("reputation"),
            builder -> builder.persistent(Codec.unboundedMap(Codec.STRING, Codec.LONG)).copyOnDeath().initializer(Map::of));

    private Reputation() { }

    public static long get(ServerPlayer player, String npc) {
        return player.getAttachedOrCreate(STORE).getOrDefault(npc, 0L);
    }

    /** Every NPC the player has reputation with (not 0). */
    public static Map<String, Long> all(ServerPlayer player) { return Map.copyOf(player.getAttachedOrCreate(STORE)); }

    /** The NPC's reputation settings; fails for an unknown NPC or one without reputation. */
    public static NpcDefinition.Reputation settings(String npc) {
        NpcDefinition definition = Npcs.DEFINITIONS.get(npc);
        if (definition == null) throw new IllegalArgumentException("unknown NPC " + npc + " (config/cwp/npcs/" + npc + ".yml)");
        if (!definition.reputation().enabled())
            throw new IllegalArgumentException("NPC " + npc + " has no reputation (add reputation: true to its definition)");
        return definition.reputation();
    }

    /** Changes the player's reputation with the NPC (within its bounds), tells them, and returns the new value. */
    public static long add(ServerPlayer player, String npc, long amount) {
        NpcDefinition.Reputation settings = settings(npc);
        long old = get(player, npc);
        long value = settings.clamp(old + amount);
        if (value == old) return value;
        Map<String, Long> copy = new LinkedHashMap<>(player.getAttachedOrCreate(STORE));
        if (value == 0) copy.remove(npc); else copy.put(npc, value);
        player.setAttached(STORE, Map.copyOf(copy));
        String name = Npcs.DEFINITIONS.get(npc).name();
        long change = value - old;
        player.sendSystemMessage(Component.literal((change > 0 ? "+" : "") + change + " reputation with " + name + " (" + value + ")")
                .withStyle(change > 0 ? ChatFormatting.AQUA : ChatFormatting.RED));
        return value;
    }
}
