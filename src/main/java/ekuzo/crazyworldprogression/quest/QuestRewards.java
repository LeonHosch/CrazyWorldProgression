package ekuzo.crazyworldprogression.quest;

import ekuzo.crazyworldprogression.CrazyWorldProgression;
import ekuzo.crazyworldprogression.currency.CurrencyDefinition;
import ekuzo.crazyworldprogression.currency.CurrencyRegistry;
import ekuzo.crazyworldprogression.currency.CurrencyService;
import ekuzo.crazyworldprogression.loot.LootPoolService;
import ekuzo.crazyworldprogression.skills.Skills;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.storage.loot.LootParams;
import net.minecraft.world.level.storage.loot.LootTable;
import net.minecraft.world.level.storage.loot.parameters.LootContextParamSets;
import net.minecraft.world.level.storage.loot.parameters.LootContextParams;

import java.util.List;

/**
 * Quest and step rewards, through the same services script rewards use: player currencies, items, skill XP, CWP loot
 * pools and vanilla loot tables. A reward that cannot be given (unknown id) is logged and skipped, so the rest still
 * arrives.
 */
final class QuestRewards {
    private QuestRewards() { }

    /** Gives every reward to the player (clan XP to their clan, if they have one). */
    static void give(ServerPlayer player, List<QuestDefinition.Reward> rewards, String where) { give(player, rewards, where, true); }

    /** {@code clanXp} false: the clan XP rewards are left out (a clan quest gives those once, with {@link #giveClan}). */
    static void give(ServerPlayer player, List<QuestDefinition.Reward> rewards, String where, boolean clanXp) {
        for (QuestDefinition.Reward reward : rewards) {
            if (reward.forClan() && !clanXp) continue;
            try {
                give(player, reward);
            } catch (RuntimeException exception) {
                CrazyWorldProgression.LOGGER.warn("Quest reward {} of {} for {} failed: {}", reward.describe(), where,
                        player.getName().getString(), exception.getMessage());
            }
        }
    }

    /** The clan XP rewards, for the clan. */
    static void giveClan(net.minecraft.server.MinecraftServer server, ekuzo.crazyworldprogression.social.SocialData.Clan clan,
                         List<QuestDefinition.Reward> rewards, String title) {
        int xp = 0;
        for (QuestDefinition.Reward reward : rewards) if (reward.forClan()) xp += (int) Math.min(Integer.MAX_VALUE, reward.amount());
        if (xp > 0) ekuzo.crazyworldprogression.social.ClanMissions.addXp(server, clan, xp, "Clan quest done: " + title);
    }

    private static void give(ServerPlayer player, QuestDefinition.Reward reward) {
        var server = player.level().getServer();
        switch (reward.kind()) {
            case "reputation" -> ekuzo.crazyworldprogression.npc.Reputation.add(player, reward.id(), reward.amount());
            case "clan_xp" -> {
                var clan = ekuzo.crazyworldprogression.social.SocialData.get(server).clanOf(player.getUUID());
                if (clan != null) ekuzo.crazyworldprogression.social.ClanMissions.addXp(server, clan,
                        (int) Math.min(Integer.MAX_VALUE, reward.amount()), player.getName().getString() + " finished a quest");
            }
            case "currency" -> {
                Identifier currency = id(reward.id());
                if (CurrencyRegistry.require(currency).scope() != CurrencyDefinition.CurrencyScope.PLAYER)
                    throw new IllegalArgumentException("currency " + currency + " is not player scoped");
                CurrencyService.credit(server, player.getUUID(), currency, reward.amount());
            }
            case "item" -> {
                Item item = BuiltInRegistries.ITEM.getValue(id(reward.id()));
                if (item == null || item == Items.AIR) throw new IllegalArgumentException("unknown item " + reward.id());
                long remaining = reward.amount();
                while (remaining > 0) {
                    int count = (int) Math.min(remaining, item.getDefaultMaxStackSize());
                    stash(player, new ItemStack(item, count));
                    remaining -= count;
                }
            }
            case "skill_xp" -> Skills.add(player, Skills.Skill.parse(reward.id()), (int) Math.min(Integer.MAX_VALUE, reward.amount()));
            case "loot_pool" -> {
                for (int roll = 0; roll < reward.amount(); roll++) LootPoolService.roll(server, player, id(reward.id()));
            }
            case "loot_table" -> {
                LootTable table = server.reloadableRegistries().getLootTable(ResourceKey.create(Registries.LOOT_TABLE, id(reward.id())));
                if (table == LootTable.EMPTY) throw new IllegalArgumentException("unknown or empty loot table " + reward.id());
                LootParams params = new LootParams.Builder((net.minecraft.server.level.ServerLevel) player.level())
                        .withParameter(LootContextParams.ORIGIN, player.position()).withLuck(player.getLuck())
                        .create(LootContextParamSets.CHEST);
                for (int roll = 0; roll < reward.amount(); roll++)
                    for (ItemStack stack : table.getRandomItems(params)) stash(player, stack);
            }
            default -> throw new IllegalArgumentException("unknown reward " + reward.kind());
        }
    }

    private static Identifier id(String value) {
        Identifier id = Identifier.tryParse(value);
        if (id == null) throw new IllegalArgumentException("invalid id " + value);
        return id;
    }

    private static void stash(ServerPlayer player, ItemStack stack) {
        if (!player.addItem(stack) && !stack.isEmpty()) player.drop(stack, false);
    }
}
