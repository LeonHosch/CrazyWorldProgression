package ekuzo.crazyworldprogression.requirements;

import ekuzo.crazyworldprogression.npc.Reputation;
import ekuzo.crazyworldprogression.quest.QuestService;
import ekuzo.crazyworldprogression.skills.Skills;
import ekuzo.crazyworldprogression.social.SocialData;
import net.minecraft.advancements.AdvancementHolder;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;

import java.util.List;

/** {@link Facts} for a player on the server: their quests, skills, advancements, reputation, clan and the server stats. */
public record PlayerFacts(ServerPlayer player) implements Facts {
    /** The requirements the player does not meet. */
    public static List<Requirement> missing(ServerPlayer player, List<Requirement> requirements) {
        return requirements.isEmpty() ? List.of() : Requirement.missing(requirements, new PlayerFacts(player));
    }

    @Override public boolean questDone(String quest) { return QuestService.view(player).done(quest); }

    @Override public int skillLevel(String skill) {
        try {
            return Skills.level(player, Skills.Skill.parse(skill));
        } catch (IllegalArgumentException unknown) {
            return 0;
        }
    }

    @Override public boolean advancement(String id) {
        Identifier key = Identifier.tryParse(id);
        AdvancementHolder holder = key == null ? null : player.level().getServer().getAdvancements().get(key);
        return holder != null && player.getAdvancements().getOrStartProgress(holder).isDone();
    }

    @Override public long reputation(String npc) { return Reputation.get(player, npc); }

    private SocialData.Clan clan() { return SocialData.get(player.level().getServer()).clanOf(player.getUUID()); }

    @Override public int clanLevel() {
        SocialData.Clan clan = clan();
        return clan == null ? 0 : clan.tier();
    }

    @Override public int clanMembers() {
        SocialData.Clan clan = clan();
        return clan == null ? 0 : clan.members().size();
    }

    @Override public long stat(String name) { return ServerStats.value(player.level().getServer(), name); }
}
