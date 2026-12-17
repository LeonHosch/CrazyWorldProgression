package ekuzo.crazyworldprogression.quest;

import ekuzo.crazyworldprogression.CrazyWorldProgression;
import ekuzo.crazyworldprogression.config.CwpModule;
import ekuzo.crazyworldprogression.config.DefinitionFolder;
import ekuzo.crazyworldprogression.npc.NpcEntity;
import ekuzo.crazyworldprogression.npc.Npcs;
import ekuzo.crazyworldprogression.requirements.PlayerFacts;
import ekuzo.crazyworldprogression.social.SocialData;
import net.fabricmc.fabric.api.attachment.v1.AttachmentRegistry;
import net.fabricmc.fabric.api.attachment.v1.AttachmentType;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.minecraft.ChatFormatting;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Predicate;

/**
 * Quests: the definitions in config/cwp/quests, every player's progress (saved on the player, kept on death), clan
 * quests (progress saved per clan, {@link ClanQuestData}) and the game events that move them: kills, completed dungeon
 * encounters, reaching places, talking to NPCs, escorted NPCs arriving, and NPCs dying for real (reset_to). Scripts
 * and dialogs move quests with the quest_ functions ({@link QuestNatives}).
 * <p>
 * Shared progress: party members on the same step get kill, reach and dungeon credit within {@link #PARTY_RANGE}
 * blocks in the same world, and talk credit within {@link #TALK_RANGE}; inside dungeon and raid instances everyone in
 * the instance on the step gets it. Rewards come with a player's first completion only (dailies every day).
 */
public final class QuestService {
    public static final DefinitionFolder<QuestDefinition> DEFINITIONS = new DefinitionFolder<>("quest",
            Npcs.configDir().resolve("quests"), QuestDefinition::parse, QuestDefinition::id);
    /** Registered when this class loads (CwpContent), so saved progress loads even while the part is off. */
    public static final AttachmentType<QuestLog> LOG = AttachmentRegistry.create(CrazyWorldProgression.id("quests"),
            builder -> builder.persistent(QuestLog.CODEC).copyOnDeath().initializer(() -> QuestLog.EMPTY));
    /** Each player's collected quest items (QuestItems) per quest id, in the order they were found. */
    public static final AttachmentType<Map<String, List<net.minecraft.world.item.ItemStack>>> COLLECTION = AttachmentRegistry.create(
            CrazyWorldProgression.id("quest_collection"), builder -> builder
                    .persistent(com.mojang.serialization.Codec.unboundedMap(com.mojang.serialization.Codec.STRING,
                            net.minecraft.world.item.ItemStack.CODEC.listOf()))
                    .copyOnDeath().initializer(Map::of));
    public static final double PARTY_RANGE = 32, TALK_RANGE = 10;
    /** The quest day last seen by the tick (dailies end when it changes). */
    private static long lastDay = Long.MIN_VALUE;

    private QuestService() { }

    public static void initialize() {
        QuestNetworking.initialize();
        QuestItems.initialize();
        QuestProps.initialize();
        if (CwpModule.MOBFORGE.enabled()) QuestNatives.register();
        ServerLifecycleEvents.SERVER_STARTED.register(server -> reload(server));
        ServerLivingEntityEvents.AFTER_DEATH.register(QuestService::killed);
        net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents.AFTER.register((level, player, pos, state, blockEntity) -> {
            if (player instanceof ServerPlayer serverPlayer) harvested(serverPlayer, pos, state);
        });
        net.fabricmc.fabric.api.event.player.UseBlockCallback.EVENT.register((player, level, hand, hit) -> {
            if (player instanceof ServerPlayer serverPlayer && hand == net.minecraft.world.InteractionHand.MAIN_HAND)
                usedBlock(serverPlayer, hit.getBlockPos());
            return net.minecraft.world.InteractionResult.PASS;
        });
        net.fabricmc.fabric.api.event.player.UseEntityCallback.EVENT.register((player, level, hand, entity, hit) -> {
            if (player instanceof ServerPlayer serverPlayer && hand == net.minecraft.world.InteractionHand.MAIN_HAND)
                usedEntity(serverPlayer, entity);
            return net.minecraft.world.InteractionResult.PASS;
        });
        ServerPlayConnectionEvents.JOIN.register((handler, sender, server) -> server.execute(() -> joined(handler.player)));
        ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> {
            QuestGuide.forget(handler.player);
            INSIDE.remove(handler.player.getUUID());
            OFFERS.remove(handler.player.getUUID());
        });
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            boolean second = server.getTickCount() % 20 == 0;
            long today = second ? QuestDaily.today() : lastDay;
            boolean newDay = second && lastDay != Long.MIN_VALUE && today != lastDay;
            if (second) lastDay = today;
            for (ServerPlayer player : List.copyOf(server.getPlayerList().getPlayers())) {
                if (newDay) {
                    expireDailies(player, today);
                    if (DEFINITIONS.all().stream().anyMatch(QuestDefinition::isDaily))
                        player.sendSystemMessage(Component.literal("New daily quests are available.").withStyle(ChatFormatting.GOLD));
                    QuestNetworking.sync(player);
                }
                // Once a second per player as before, but each player on a tick of their own.
                if (!ekuzo.crazyworldprogression.cleanup.PlayerCadence.due(server, player, 20)) continue;
                reach(player);
                placeStarts(player);
                QuestItems.checkLost(player);
            }
            if (second) QuestProps.tick(server);
        });
        Npcs.onDeath((npc, npcId, tag, level, position) -> npcDied(level.getServer(), npcId));
        Npcs.onArrival(QuestService::npcArrived);
    }

    public static int reload(MinecraftServer server) {
        int count = DEFINITIONS.reload();
        QuestDaily.reload();
        QuestLogic.titles = id -> {
            QuestDefinition quest = DEFINITIONS.get(id);
            return quest == null ? id : quest.title();
        };
        if (server != null) for (ServerPlayer player : server.getPlayerList().getPlayers()) QuestNetworking.sync(player);
        return count;
    }

    public static QuestDefinition definition(String id) {
        QuestDefinition quest = DEFINITIONS.get(id);
        if (quest == null) throw new IllegalArgumentException("unknown quest " + id + " (config/cwp/quests/" + id + ".yml)");
        return quest;
    }

    /** The player's own saved quest log (clan quests only as the completions they were rewarded for). */
    public static QuestLog log(ServerPlayer player) { return player.getAttachedOrCreate(LOG); }

    /** Saves the player's log; finds of search steps they are no longer on are dropped with it. */
    static void save(ServerPlayer player, QuestLog log) { player.setAttached(LOG, log.withoutStaleSearches()); }

    /**
     * The player's quests as they stand: their own log with their clan's quests laid over it (the clan's status, step
     * and progress; done when the clan or they completed it).
     */
    public static QuestLog view(ServerPlayer player) {
        QuestLog log = log(player);
        SocialData.Clan clan = clan(player);
        if (clan == null) return log;
        long today = QuestDaily.today();
        for (var stored : ClanQuestData.get(player.level().getServer()).entries(clan.id()).entrySet()) {
            QuestDefinition quest = DEFINITIONS.get(stored.getKey());
            if (quest == null || !quest.clan()) continue;
            QuestLog.Entry entry = clanEntry(player.level().getServer(), clan, quest, today);
            QuestLog.Entry own = log.entry(quest.id());
            int completions = Math.max(entry.completions(), own == null ? 0 : own.completions());
            log = log.with(quest.id(), new QuestLog.Entry(entry.status(), entry.step(), entry.progress(), completions, entry.day(),
                    entry.path(), entry.outcome()));
        }
        return log;
    }

    /** What quests look at besides the log: today's quest day, the dailies offered and the player's facts. */
    public static QuestLogic.Context context(ServerPlayer player) {
        long today = QuestDaily.today();
        return new QuestLogic.Context(today, QuestDaily.offered(DEFINITIONS.all(), QuestDaily.settings(), today), new PlayerFacts(player));
    }

    static SocialData.Clan clan(ServerPlayer player) {
        return SocialData.get(player.level().getServer()).clanOf(player.getUUID());
    }

    /** Why the player cannot start the quest now, or null. */
    public static String cannotStart(ServerPlayer player, QuestDefinition quest) {
        if (quest.clan()) {
            SocialData.Clan clan = clan(player);
            if (clan == null) return quest.title() + " is a clan quest: join a clan first";
            if (clan.rank(player.getUUID()).ordinal() < SocialData.Rank.OFFICER.ordinal())
                return "only clan officers and leaders can start clan quests";
        }
        return QuestLogic.cannotStart(view(player), quest, context(player));
    }

    // ---- changes ----

    /** Starts the quest; false (with the reason in chat when {@code tell}) when the player cannot start it now. */
    public static boolean start(ServerPlayer player, String questId, boolean tell) {
        QuestDefinition quest = definition(questId);
        String reason = cannotStart(player, quest);
        if (reason != null) {
            if (tell) player.sendSystemMessage(Component.literal("Cannot start quest: " + reason).withStyle(ChatFormatting.RED));
            return false;
        }
        long today = QuestDaily.today();
        if (quest.clan()) {
            SocialData.Clan clan = clan(player);
            ClanQuestData data = ClanQuestData.get(player.level().getServer());
            QuestLogic.Change change = QuestLogic.begin(data.log(clan.id(), quest.id()), quest, today);
            data.clearParticipants(clan.id(), quest.id());
            data.put(clan.id(), quest.id(), change.log().entry(quest.id()));
            data.participate(clan.id(), quest.id(), player.getUUID());
            for (ServerPlayer member : online(player.level().getServer(), clan)) {
                member.sendSystemMessage(Component.literal("Clan quest started by " + player.getName().getString() + ": ")
                        .withStyle(ChatFormatting.GOLD).append(Component.literal(quest.title()).withStyle(ChatFormatting.YELLOW)));
                stepMessage(member, quest, quest.steps().getFirst().id());
                if (log(member).tracked().isEmpty() || !view(member).active(log(member).tracked())) save(member, log(member).track(quest.id()));
                refresh(member);
            }
            return true;
        }
        apply(player, quest, QuestLogic.begin(log(player), quest, today), 0);
        player.sendSystemMessage(Component.literal("Quest started: ").withStyle(ChatFormatting.GOLD)
                .append(Component.literal(quest.title()).withStyle(ChatFormatting.YELLOW)));
        if (!quest.description().isBlank())
            player.sendSystemMessage(Component.literal(quest.description()).withStyle(ChatFormatting.GRAY, ChatFormatting.ITALIC));
        stepMessage(player, quest, quest.steps().getFirst().id());
        return true;
    }

    /** Progress on the step for a player on it (for a clan quest: their clan's progress); returns whether they were on it. */
    public static boolean progress(ServerPlayer player, String questId, String stepId, int amount) {
        QuestDefinition quest = definition(questId);
        if (quest.clan()) return clanProgress(player, quest, stepId, amount);
        QuestLog log = log(player);
        QuestLogic.Change change = QuestLogic.progress(log, quest, stepId, amount);
        if (!change.changed()) return false;
        apply(player, quest, change, completions(log, quest));
        if (change.finished().isEmpty()) {
            QuestLog.Entry entry = change.log().entry(questId);
            QuestDefinition.Step step = quest.step(stepId);
            player.sendOverlayMessage(Component.literal(step.text() + " (" + entry.progress() + "/" + step.count() + ")")
                    .withStyle(ChatFormatting.YELLOW));
        }
        return true;
    }

    public static boolean onStep(ServerPlayer player, String questId, String stepId) {
        return stepId.equals(view(player).step(questId));
    }

    public static void setStep(ServerPlayer player, String questId, String stepId) {
        QuestDefinition quest = definition(questId);
        if (quest.clan()) {
            SocialData.Clan clan = clan(player);
            if (clan == null) throw new IllegalArgumentException(player.getName().getString() + " is in no clan");
            ClanQuestData data = ClanQuestData.get(player.level().getServer());
            QuestLogic.Change change = QuestLogic.setStep(data.log(clan.id(), questId), quest, stepId, QuestDaily.today());
            data.put(clan.id(), questId, change.log().entry(questId));
            data.participate(clan.id(), questId, player.getUUID());
            for (ServerPlayer member : online(player.level().getServer(), clan)) {
                stepMessage(member, quest, stepId);
                refresh(member);
            }
            return;
        }
        QuestLog log = log(player);
        apply(player, quest, QuestLogic.setStep(log, quest, stepId, QuestDaily.today()), completions(log, quest));
        stepMessage(player, quest, stepId);
    }

    /** Completes the quest (with its rewards, under the reward rule) whatever step the player is on. */
    public static void complete(ServerPlayer player, String questId) { complete(player, questId, ""); }

    /** Completes the quest with one of its outcomes ("" the normal ending): that outcome's rewards instead of the quest's. */
    public static void complete(ServerPlayer player, String questId, String outcome) {
        QuestDefinition quest = definition(questId);
        if (quest.clan()) {
            SocialData.Clan clan = clan(player);
            if (clan == null) throw new IllegalArgumentException(player.getName().getString() + " is in no clan");
            ClanQuestData data = ClanQuestData.get(player.level().getServer());
            QuestLog before = data.log(clan.id(), questId);
            data.participate(clan.id(), questId, player.getUUID());
            clanApply(player.level().getServer(), clan, quest, QuestLogic.complete(before, quest, QuestDaily.today(), outcome),
                    completions(before, quest));
            return;
        }
        QuestLog log = log(player);
        apply(player, quest, QuestLogic.complete(log, quest, QuestDaily.today(), outcome), completions(log, quest));
    }

    public static boolean fail(ServerPlayer player, String questId) {
        QuestDefinition quest = definition(questId);
        if (quest.clan()) {
            SocialData.Clan clan = clan(player);
            if (clan == null) return false;
            ClanQuestData data = ClanQuestData.get(player.level().getServer());
            QuestLogic.Change change = QuestLogic.fail(data.log(clan.id(), questId), quest);
            if (!change.changed()) return false;
            data.put(clan.id(), questId, change.log().entry(questId));
            for (ServerPlayer member : online(player.level().getServer(), clan)) {
                member.sendSystemMessage(Component.literal("Clan quest failed: " + quest.title()).withStyle(ChatFormatting.RED));
                ended(member, quest.id());
                refresh(member);
            }
            return true;
        }
        QuestLog log = log(player);
        QuestLogic.Change change = QuestLogic.fail(log, quest);
        if (!change.changed()) return false;
        apply(player, quest, change, completions(log, quest));
        player.sendSystemMessage(Component.literal("Quest failed: " + quest.title()).withStyle(ChatFormatting.RED));
        return true;
    }

    /** Forgets the player's progress on the quest (admin reset; for a clan quest also the clan's). */
    public static void reset(ServerPlayer player, String questId) {
        QuestDefinition quest = DEFINITIONS.get(questId);
        save(player, log(player).with(questId, null));
        ended(player, questId);
        SocialData.Clan clan = quest != null && quest.clan() ? clan(player) : null;
        if (clan != null) {
            ClanQuestData.get(player.level().getServer()).put(clan.id(), questId, null);
            for (ServerPlayer member : online(player.level().getServer(), clan)) refresh(member);
        }
        QuestNetworking.sync(player);
    }

    /** Sets (or with null removes) one of the player's story variables (dialog var / set_var). */
    public static void setVar(ServerPlayer player, String name, String value) {
        save(player, log(player).var(name, value));
    }

    public static void track(ServerPlayer player, String questId) {
        if (questId != null && !questId.isEmpty() && !view(player).active(questId)) return;
        save(player, log(player).track(questId));
        QuestNetworking.sync(player);
        QuestGuide.autoGuide(player);
    }

    /** Turns guiding to the tracked quest's goal on or off (the journal's switch). */
    public static void autoGuide(ServerPlayer player, boolean on) {
        save(player, log(player).var(QuestGuide.AUTO, on ? null : "False"));
        QuestNetworking.sync(player);
        if (on) {
            QuestGuide.forget(player);
            QuestGuide.autoGuide(player);
        }
    }

    private static int completions(QuestLog log, QuestDefinition quest) {
        QuestLog.Entry entry = log.entry(quest.id());
        return entry == null ? 0 : entry.completions();
    }

    /**
     * Saves a change of the player's own quest, hands out rewards of finished steps and of the quest (only under the
     * reward rule: {@code completionsBefore} 0, or a daily), tells the player and syncs.
     */
    private static void apply(ServerPlayer player, QuestDefinition quest, QuestLogic.Change change, int completionsBefore) {
        save(player, change.log());
        if (!change.log().active(quest.id())) ended(player, quest.id());
        boolean rewarded = QuestLogic.rewarded(quest, completionsBefore);
        if (rewarded) for (QuestDefinition.Step step : change.finished())
            QuestRewards.give(player, step.rewards(), quest.id() + "/" + step.id());
        if (change.completed()) {
            String outcome = change.log().entry(quest.id()).outcome();
            if (rewarded) QuestRewards.give(player, quest.rewardsFor(outcome), quest.id());
            completedMessage(player, quest, outcome, rewarded);
        } else if (!change.finished().isEmpty()) {
            stepMessage(player, quest, change.step());
            player.level().playSound(null, player.blockPosition(), SoundEvents.EXPERIENCE_ORB_PICKUP, SoundSource.PLAYERS, 0.5F, 1.0F);
        }
        refresh(player);
    }

    private static void completedMessage(ServerPlayer player, QuestDefinition quest, String outcome, boolean rewarded) {
        player.sendSystemMessage(Component.literal(quest.clan() ? "Clan quest completed: " : "Quest completed: ")
                .withStyle(ChatFormatting.GREEN).append(Component.literal(quest.title()).withStyle(ChatFormatting.YELLOW)));
        QuestDefinition.Outcome ending = outcome == null ? null : quest.outcomes().get(outcome);
        if (ending != null && !ending.text().isEmpty())
            player.sendSystemMessage(Component.literal(ending.text()).withStyle(ChatFormatting.GRAY, ChatFormatting.ITALIC));
        List<QuestDefinition.Reward> rewards = quest.rewardsFor(outcome);
        if (rewarded) {
            for (QuestDefinition.Reward reward : rewards)
                if (!reward.forClan() || !quest.clan())
                    player.sendSystemMessage(Component.literal("  " + (reward.amount() < 0 ? "" : "+ ") + reward.describe())
                            .withStyle(ChatFormatting.GRAY));
        } else if (!rewards.isEmpty()) {
            player.sendSystemMessage(Component.literal("  No rewards: you already did this quest before.").withStyle(ChatFormatting.GRAY));
        }
        player.level().playSound(null, player.blockPosition(), SoundEvents.PLAYER_LEVELUP, SoundSource.PLAYERS, 0.6F, 1.2F);
    }

    /** The quest ended for the player (completed, failed, reset): its quest items leave the inventory (not keep ones). */
    private static void ended(ServerPlayer player, String questId) {
        if (QuestItems.removeEnded(player, questId) > 0)
            player.sendSystemMessage(Component.literal("The quest items of this quest are now kept in your journal's collection.")
                    .withStyle(ChatFormatting.GRAY));
    }

    /** A search step starts over for the player (a quest item of it was lost): its finds forgotten, progress 0. */
    static void restartStep(ServerPlayer player, QuestDefinition quest, QuestDefinition.Step step) {
        QuestLog log = log(player);
        QuestLog.Entry entry = log.entry(quest.id());
        if (entry == null || !entry.active() || !entry.step().equals(step.id())) return;
        save(player, log.with(quest.id(), entry.at(QuestLog.Status.ACTIVE, step.id(), 0)).var(QuestLog.searchKey(quest.id(), step.id()), null));
        refresh(player);
    }

    /** Syncs the tracker and journal, keeps the tracked quest active, and guides to its goal. */
    private static void refresh(ServerPlayer player) {
        QuestProps.refresh(player);
        QuestLog view = view(player);
        QuestLog own = log(player);
        if (!own.tracked().isEmpty() && !view.active(own.tracked())) save(player, own.track(QuestLogic.nextTracked(view)));
        QuestNetworking.sync(player);
        QuestGuide.autoGuide(player);
    }

    private static void stepMessage(ServerPlayer player, QuestDefinition quest, String stepId) {
        QuestDefinition.Step step = quest.step(stepId);
        if (step == null) return;
        player.sendSystemMessage(Component.literal(quest.title() + ": ").withStyle(ChatFormatting.GOLD)
                .append(Component.literal(step.text()).withStyle(ChatFormatting.WHITE)));
    }

    // ---- where quests start: NPCs, places, dungeon and raid instances ----

    /** Per player: the quests whose start place (or instance) they were in at the last check. */
    private static final Map<UUID, Set<String>> INSIDE = new ConcurrentHashMap<>();
    /** Per player: quests offered by a place with a chat button (/quests accept ID), until they leave the place. */
    private static final Map<UUID, Set<String>> OFFERS = new ConcurrentHashMap<>();

    /** The quests this NPC offers the player now (start: npc without by_dialog, and the player can start them). */
    public static List<QuestDefinition> offers(ServerPlayer player, String npcId) {
        List<QuestDefinition> offers = new ArrayList<>();
        if (npcId == null || npcId.isEmpty()) return offers;
        for (QuestDefinition quest : DEFINITIONS.all())
            if (quest.start().npc().equals(npcId) && !quest.start().byDialog() && cannotStart(player, quest) == null)
                offers.add(quest);
        offers.sort(java.util.Comparator.comparing((QuestDefinition quest) -> quest.journal().chain())
                .thenComparingInt(quest -> quest.journal().order()).thenComparing(QuestDefinition::title));
        return offers;
    }

    /** The deliver steps the player (or their clan) is on that are handed in at this NPC. */
    public static List<Current> deliveries(ServerPlayer player, String npcId) {
        List<Current> found = new ArrayList<>();
        for (Current current : current(player, QuestDefinition.Type.DELIVER))
            if (current.step().npc().equals(npcId)) found.add(current);
        return found;
    }

    /** How many of the deliver step's item the player carries. */
    public static int carried(ServerPlayer player, QuestDefinition.Step step) {
        int count = 0;
        var inventory = player.getInventory();
        for (int i = 0; i < inventory.getContainerSize(); i++) {
            var stack = inventory.getItem(i);
            if (counts(step, stack)) count += stack.getCount();
        }
        return count;
    }

    /** Whether a stack counts for a deliver step: the item (or tag), and with min_quality its quality; nothing else. */
    static boolean counts(QuestDefinition.Step step, net.minecraft.world.item.ItemStack stack) {
        if (stack.isEmpty()) return false;
        List<String> tags = step.target().startsWith("#")
                ? stack.typeHolder().tags().map(tag -> tag.location().toString()).toList() : List.of();
        if (!QuestLogic.itemMatches(step.target(), BuiltInRegistries.ITEM.getKey(stack.getItem()).toString(), tags)) return false;
        if (step.minQuality().isEmpty()) return true;
        var quality = ekuzo.crazyworldprogression.farming.ProduceQuality.get(stack);
        return QuestLogic.qualityEnough(step.minQuality(), quality == null ? -1 : quality.ordinal());
    }

    /**
     * Hands in a deliver step: takes the step's count of its item from the player's inventory and finishes the step.
     * False (nothing taken) when they are not on it or carry too few.
     */
    public static boolean deliver(ServerPlayer player, String questId, String stepId) {
        QuestDefinition quest = definition(questId);
        QuestDefinition.Step step = quest.step(stepId);
        if (step == null || step.type() != QuestDefinition.Type.DELIVER || !onStep(player, questId, stepId)) return false;
        if (carried(player, step) < step.count()) {
            player.sendSystemMessage(Component.literal("You need " + step.count() + "× " + itemName(step) + ".").withStyle(ChatFormatting.RED));
            return false;
        }
        int left = step.count();
        var inventory = player.getInventory();
        for (int i = 0; i < inventory.getContainerSize() && left > 0; i++) {
            var stack = inventory.getItem(i);
            if (!counts(step, stack)) continue;
            int take = Math.min(left, stack.getCount());
            stack.shrink(take);
            left -= take;
        }
        inventory.setChanged();
        return progress(player, questId, stepId, step.count());
    }

    /** The display name of a deliver step's item. */
    public static String itemName(QuestDefinition.Step step) {
        if (step.target().startsWith("#")) return step.target();
        var id = net.minecraft.resources.Identifier.tryParse(step.target());
        var item = id == null ? null : BuiltInRegistries.ITEM.getOptional(id).orElse(null);
        return item == null ? step.target() : new net.minecraft.world.item.ItemStack(item).getHoverName().getString();
    }

    /**
     * Talking to an NPC without a dialog: it hands its quests out at once and takes deliveries the player carries.
     * Returns whether anything happened.
     */
    public static boolean talkWithoutDialog(ServerPlayer player, String npcId) {
        boolean any = false;
        for (Current current : deliveries(player, npcId))
            if (carried(player, current.step()) >= current.step().count() && deliver(player, current.quest().id(), current.step().id()))
                any = true;
        for (QuestDefinition quest : offers(player, npcId)) if (start(player, quest.id(), true)) any = true;
        return any;
    }

    /** Places and instances: entering one starts its quests (or offers them with a chat button). */
    private static void placeStarts(ServerPlayer player) {
        if (player.isSpectator()) return;
        Set<String> now = new HashSet<>();
        String dimension = player.level().dimension().identifier().toString();
        double x = player.getX(), y = player.getY(), z = player.getZ();
        List<String[]> instances = null;
        for (QuestDefinition quest : DEFINITIONS.all()) {
            QuestDefinition.Start start = quest.start();
            if (start.inside(dimension, x, y, z)) now.add(quest.id());
            else if (!start.dungeon().isEmpty()) {
                if (instances == null) instances = instanceOf(player);
                for (String[] instance : instances)
                    if (QuestLogic.dungeonMatches(start.dungeon(), instance[0], instance[1])) now.add(quest.id());
            }
        }
        Set<String> before = INSIDE.getOrDefault(player.getUUID(), Set.of());
        if (now.isEmpty() && before.isEmpty()) return;
        INSIDE.put(player.getUUID(), now);
        Set<String> offered = OFFERS.computeIfAbsent(player.getUUID(), ignored -> ConcurrentHashMap.newKeySet());
        offered.retainAll(now);
        for (String questId : now) {
            if (before.contains(questId)) continue;
            QuestDefinition quest = DEFINITIONS.get(questId);
            if (quest == null || cannotStart(player, quest) != null) continue;
            if (quest.start().offer() && quest.start().dungeon().isEmpty()) {
                offered.add(questId);
                player.sendSystemMessage(Component.literal("Quest: ").withStyle(ChatFormatting.GOLD)
                        .append(Component.literal(quest.title()).withStyle(ChatFormatting.YELLOW))
                        .append(Component.literal(" [Accept]").withStyle(style -> style.withColor(ChatFormatting.GREEN)
                                .withClickEvent(new net.minecraft.network.chat.ClickEvent.RunCommand("/quests accept " + questId)))));
                if (!quest.description().isBlank())
                    player.sendSystemMessage(Component.literal(quest.description()).withStyle(ChatFormatting.GRAY, ChatFormatting.ITALIC));
            } else start(player, questId, false);
        }
    }

    /** The portal and pocket ids of the instance the player is in (none or one). */
    private static List<String[]> instanceOf(ServerPlayer player) {
        if (!CwpModule.PORTALS.enabled()) return List.of();
        String dimension = player.level().dimension().identifier().toString();
        for (var instance : ekuzo.crazyworldprogression.portals.PortalService.activeInstances(player.level().getServer()))
            if (instance.slotDimension().toString().equals(dimension))
                return List.<String[]>of(new String[]{instance.portalId().toString(), instance.templateId().toString()});
        return List.of();
    }

    /** /quests accept ID: accepts a quest a place offered (while still there). */
    public static void accept(ServerPlayer player, String questId) {
        Set<String> offered = OFFERS.get(player.getUUID());
        if (offered == null || !offered.remove(questId)) {
            player.sendSystemMessage(Component.literal("That quest is not offered to you here.").withStyle(ChatFormatting.RED));
            return;
        }
        if (DEFINITIONS.get(questId) != null) start(player, questId, true);
    }

    /** /quests (the journal) and /quests accept ID. */
    public static void registerCommand(com.mojang.brigadier.CommandDispatcher<net.minecraft.commands.CommandSourceStack> dispatcher) {
        dispatcher.register(net.minecraft.commands.Commands.literal("quests")
                .executes(context -> {
                    QuestNetworking.open(context.getSource().getPlayerOrException());
                    return 1;
                })
                .then(net.minecraft.commands.Commands.literal("accept")
                        .then(net.minecraft.commands.Commands.argument("quest", com.mojang.brigadier.arguments.StringArgumentType.word())
                                .executes(context -> {
                                    accept(context.getSource().getPlayerOrException(),
                                            com.mojang.brigadier.arguments.StringArgumentType.getString(context, "quest"));
                                    return 1;
                                }))));
    }

    // ---- clan quests ----

    static List<ServerPlayer> online(MinecraftServer server, SocialData.Clan clan) {
        List<ServerPlayer> players = new ArrayList<>();
        for (UUID member : clan.members()) {
            ServerPlayer player = server.getPlayerList().getPlayer(member);
            if (player != null) players.add(player);
        }
        return players;
    }

    /** The clan's entry for a quest, ending an active daily from an earlier day first. */
    private static QuestLog.Entry clanEntry(MinecraftServer server, SocialData.Clan clan, QuestDefinition quest, long today) {
        ClanQuestData data = ClanQuestData.get(server);
        QuestLog log = data.log(clan.id(), quest.id());
        if (QuestLogic.expired(log, quest, today)) {
            log = QuestLogic.fail(log, quest).log();
            data.put(clan.id(), quest.id(), log.entry(quest.id()));
        }
        return log.entry(quest.id());
    }

    private static boolean clanProgress(ServerPlayer player, QuestDefinition quest, String stepId, int amount) {
        SocialData.Clan clan = clan(player);
        if (clan == null) return false;
        MinecraftServer server = player.level().getServer();
        if (clanEntry(server, clan, quest, QuestDaily.today()) == null) return false;
        ClanQuestData data = ClanQuestData.get(server);
        QuestLog before = data.log(clan.id(), quest.id());
        QuestLogic.Change change = QuestLogic.progress(before, quest, stepId, amount);
        if (!change.changed()) return false;
        data.participate(clan.id(), quest.id(), player.getUUID());
        clanApply(server, clan, quest, change, completions(before, quest));
        if (change.finished().isEmpty()) {
            QuestLog.Entry entry = change.log().entry(quest.id());
            QuestDefinition.Step step = quest.step(stepId);
            for (ServerPlayer member : online(server, clan))
                member.sendOverlayMessage(Component.literal(step.text() + " (" + entry.progress() + "/" + step.count() + ")")
                        .withStyle(ChatFormatting.YELLOW));
        }
        return true;
    }

    /**
     * Saves a change of a clan quest and hands out rewards: step rewards to the online members who took part; on
     * completion each member who took part gets the quest's rewards (under the reward rule, by their own
     * completions; members offline get them when they join) and the clan its clan XP (by the clan's completions).
     */
    private static void clanApply(MinecraftServer server, SocialData.Clan clan, QuestDefinition quest, QuestLogic.Change change,
                                  int clanCompletionsBefore) {
        ClanQuestData data = ClanQuestData.get(server);
        data.put(clan.id(), quest.id(), change.log().entry(quest.id()));
        Set<UUID> participants = data.participants(clan.id(), quest.id());
        for (QuestDefinition.Step step : change.finished()) {
            if (step.rewards().isEmpty()) continue;
            for (UUID id : participants) {
                ServerPlayer member = server.getPlayerList().getPlayer(id);
                if (member != null && QuestLogic.rewarded(quest, completions(log(member), quest)))
                    QuestRewards.give(member, step.rewards(), quest.id() + "/" + step.id(), false);
            }
        }
        if (change.completed()) {
            QuestLog.Entry done = change.log().entry(quest.id());
            for (UUID id : participants) {
                ServerPlayer member = server.getPlayerList().getPlayer(id);
                if (member == null) data.addPending(id, quest.id());
                else rewardClanMember(member, quest, done.day(), done.path(), done.outcome());
            }
            if (QuestLogic.rewarded(quest, clanCompletionsBefore))
                QuestRewards.giveClan(server, clan, quest.rewardsFor(done.outcome()), quest.title());
            data.clearParticipants(clan.id(), quest.id());
            for (ServerPlayer member : online(server, clan)) ended(member, quest.id());
            for (ServerPlayer member : online(server, clan))
                if (!participants.contains(member.getUUID()))
                    member.sendSystemMessage(Component.literal("Your clan completed " + quest.title()
                            + " (you did not take part, so no rewards).").withStyle(ChatFormatting.GRAY));
        } else if (!change.finished().isEmpty()) {
            for (ServerPlayer member : online(server, clan)) stepMessage(member, quest, change.step());
        }
        for (ServerPlayer member : online(server, clan)) refresh(member);
    }

    /** A member who took part in a completed clan quest: their own completion and, under the reward rule, the rewards. */
    private static void rewardClanMember(ServerPlayer member, QuestDefinition quest, long day, List<String> path, String outcome) {
        QuestLog log = log(member);
        int before = completions(log, quest);
        boolean rewarded = QuestLogic.rewarded(quest, before);
        save(member, log.with(quest.id(), new QuestLog.Entry(QuestLog.Status.COMPLETED, "", 0, before + 1, day, path, outcome)));
        if (rewarded) QuestRewards.give(member, quest.rewardsFor(outcome), quest.id(), false);
        completedMessage(member, quest, outcome, rewarded);
    }

    // ---- joining, dailies ----

    private static void joined(ServerPlayer player) {
        expireDailies(player, QuestDaily.today());
        ClanQuestData data = ClanQuestData.get(player.level().getServer());
        for (String questId : data.takePending(player.getUUID())) {
            QuestDefinition quest = DEFINITIONS.get(questId);
            if (quest == null) continue;
            SocialData.Clan clan = clan(player);
            QuestLog.Entry done = clan == null ? null : data.entry(clan.id(), questId);
            rewardClanMember(player, quest, QuestDaily.today(), done == null ? List.of() : done.path(), done == null ? "" : done.outcome());
        }
        refresh(player);
    }

    /** Ends the player's active daily quests from an earlier quest day. */
    private static void expireDailies(ServerPlayer player, long today) {
        QuestLog log = log(player);
        for (QuestDefinition quest : DEFINITIONS.all()) {
            if (quest.clan() || !QuestLogic.expired(log, quest, today)) continue;
            log = QuestLogic.fail(log, quest).log();
            player.sendSystemMessage(Component.literal("Daily quest ended: " + quest.title()).withStyle(ChatFormatting.GRAY));
        }
        if (log != log(player)) save(player, log);
    }

    // ---- shared credit ----

    /** Active quests of the player (their clan's included) whose current step is of this type, with that step. */
    static List<Current> current(ServerPlayer player, QuestDefinition.Type type) {
        List<Current> found = new ArrayList<>();
        QuestLog log = view(player);
        for (var entry : log.quests().entrySet()) {
            if (!entry.getValue().active()) continue;
            QuestDefinition quest = DEFINITIONS.get(entry.getKey());
            QuestDefinition.Step step = quest == null ? null : quest.step(entry.getValue().step());
            if (step != null && step.type() == type) found.add(new Current(quest, step));
        }
        return found;
    }

    public record Current(QuestDefinition quest, QuestDefinition.Step step) { }

    /**
     * The players who share a quest event with {@code player}: themselves, everyone in the same dungeon or raid
     * instance, and party members in the same world within {@code range}.
     */
    public static Set<ServerPlayer> group(ServerPlayer player, double range) {
        Set<ServerPlayer> players = new LinkedHashSet<>();
        players.add(player);
        if (!(player.level() instanceof ServerLevel level)) return players;
        if (inInstance(level)) for (ServerPlayer other : level.players()) if (!other.isSpectator()) players.add(other);
        if (!CwpModule.PORTALS.enabled()) return players;
        var party = ekuzo.crazyworldprogression.portals.Parties.book(level.getServer()).partyOf(player.getUUID());
        if (party != null) for (UUID member : party.members()) {
            ServerPlayer other = level.getServer().getPlayerList().getPlayer(member);
            if (other != null && other.level() == level && !other.isSpectator() && other.distanceTo(player) <= range) players.add(other);
        }
        return players;
    }

    /**
     * Credits every player on a matching step of the given type: {@code amount} progress, or the whole step when
     * {@code amount} is 0. A clan quest moves once per event, however many of its members are there.
     */
    static void credit(Set<ServerPlayer> players, QuestDefinition.Type type, Predicate<QuestDefinition.Step> matches, int amount) {
        Set<String> clans = new HashSet<>();
        for (ServerPlayer player : players) {
            for (Current current : current(player, type)) {
                if (!matches.test(current.step())) continue;
                if (current.quest().clan()) {
                    SocialData.Clan clan = clan(player);
                    if (clan == null || !clans.add(clan.id() + "|" + current.quest().id())) continue;
                }
                progress(player, current.quest().id(), current.step().id(), amount > 0 ? amount : current.step().count());
            }
        }
    }

    /** Reach steps: done once the player is within the step's location (party members on the step close by too). */
    private static void reach(ServerPlayer player) {
        if (player.isSpectator()) return;
        String dimension = player.level().dimension().identifier().toString();
        double x = player.getX(), y = player.getY(), z = player.getZ();
        boolean any = false;
        for (Current current : current(player, QuestDefinition.Type.REACH))
            if (current.step().location().contains(dimension, x, y, z)) any = true;
        if (any) credit(group(player, PARTY_RANGE), QuestDefinition.Type.REACH,
                step -> step.location().contains(dimension, x, y, z), 0);
    }

    // ---- game events ----

    /**
     * Harvest steps: a player broke a fully grown crop (the same check farming XP and produce quality use); counts for
     * them alone. The step's crop is a block id (wheat or minecraft:wheat).
     */
    private static void harvested(ServerPlayer player, net.minecraft.core.BlockPos pos,
                                  net.minecraft.world.level.block.state.BlockState state) {
        if (DEFINITIONS.all().isEmpty() || !ekuzo.crazyworldprogression.skills.SkillXp.grownProduce(pos, state)) return;
        var id = BuiltInRegistries.BLOCK.getKey(state.getBlock());
        Set<String> ids = Set.of(id.toString(), id.getPath());
        String dimension = player.level().dimension().identifier().toString();
        credit(Set.of(player), QuestDefinition.Type.HARVEST, step -> QuestLogic.killMatches(step.target(), ids)
                && step.inArea(dimension, pos.getX() + 0.5, pos.getZ() + 0.5), 1);
    }

    /**
     * Collect steps: the player picked up {@code count} of an item (QuestPickupMixin). Counts for them alone, and with
     * an area only while they are inside it.
     */
    public static void pickedUp(ServerPlayer player, net.minecraft.world.item.ItemStack stack, int count) {
        if (DEFINITIONS.all().isEmpty() || count <= 0 || stack.isEmpty()) return;
        String dimension = player.level().dimension().identifier().toString();
        double x = player.getX(), z = player.getZ();
        credit(Set.of(player), QuestDefinition.Type.COLLECT,
                step -> counts(step, stack) && step.inArea(dimension, x, z), count);
        List<String> tags = stack.typeHolder().tags().map(tag -> tag.location().toString()).toList();
        String id = BuiltInRegistries.ITEM.getKey(stack.getItem()).toString();
        searched(Set.of(player), dimension, x, z, find -> find.kind().equals("item") && find.placed() == null
                && QuestLogic.itemMatches(find.target(), id, tags));
    }

    // ---- search steps ----

    /** A search step's find: right-clicking a block (blocks by id, with or without minecraft:). */
    private static void usedBlock(ServerPlayer player, net.minecraft.core.BlockPos pos) {
        if (DEFINITIONS.all().isEmpty() || current(player, QuestDefinition.Type.SEARCH).isEmpty()) return;
        var id = BuiltInRegistries.BLOCK.getKey(player.level().getBlockState(pos).getBlock());
        Set<String> ids = Set.of(id.toString(), id.getPath());
        searched(Set.of(player), player.level().dimension().identifier().toString(), pos.getX() + 0.5, pos.getZ() + 0.5,
                find -> find.kind().equals("block") && QuestLogic.killMatches(find.target(), ids));
    }

    /**
     * A search step's find: right-clicking an entity that is no living mob (armor stands, item frames, displays) or an
     * NPC. Living mobs count when they are killed (see {@link #killed}).
     */
    private static void usedEntity(ServerPlayer player, Entity entity) {
        if (DEFINITIONS.all().isEmpty() || current(player, QuestDefinition.Type.SEARCH).isEmpty()) return;
        if (entity instanceof LivingEntity && !(entity instanceof NpcEntity)
                && !(entity instanceof net.minecraft.world.entity.decoration.ArmorStand)) return;
        Set<String> ids = killIds(entity);
        searched(Set.of(player), entity.level().dimension().identifier().toString(), entity.getX(), entity.getZ(),
                find -> find.kind().equals("entity") && QuestLogic.killMatches(find.target(), ids));
    }

    /** The finds (numbers in the step's list) the player (for a clan quest: their clan) found on a search step. */
    public static Set<Integer> found(ServerPlayer player, QuestDefinition quest, QuestDefinition.Step step) {
        String key = QuestLog.searchKey(quest.id(), step.id());
        if (quest.clan()) {
            SocialData.Clan clan = clan(player);
            if (clan == null) return Set.of();
            ClanQuestData data = ClanQuestData.get(player.level().getServer());
            return QuestLog.found(data.entry(clan.id(), quest.id()), data.search(clan.id(), key), step.id());
        }
        return log(player).found(quest.id(), step.id());
    }

    /**
     * Something happened at (x, z) that may be a find: each player on a search step whose area holds it, with a find
     * of that step not found yet that {@code matches}, finds it (the first such find): it is kept (per player, or for a
     * clan quest per clan) and the step moves on by one.
     */
    static void searched(Set<ServerPlayer> players, String dimension, double x, double z,
                         Predicate<QuestDefinition.Find> matches) {
        Set<String> clans = new HashSet<>();
        for (ServerPlayer player : players) {
            for (Current current : current(player, QuestDefinition.Type.SEARCH)) {
                QuestDefinition quest = current.quest();
                QuestDefinition.Step step = current.step();
                if (!step.inArea(dimension, x, z)) continue;
                Set<Integer> found = new java.util.TreeSet<>(found(player, quest, step));
                int index = -1;
                for (int i = 0; i < step.finds().size(); i++)
                    if (!found.contains(i) && matches.test(step.finds().get(i))) {
                        index = i;
                        break;
                    }
                if (index < 0) continue;
                found.add(index);
                String key = QuestLog.searchKey(quest.id(), step.id());
                List<ServerPlayer> told;
                if (quest.clan()) {
                    SocialData.Clan clan = clan(player);
                    if (clan == null || !clans.add(clan.id() + "|" + quest.id())) continue;
                    ClanQuestData.get(player.level().getServer()).setSearch(clan.id(), key, QuestLog.foundValue(found));
                    told = online(player.level().getServer(), clan);
                } else {
                    // Kept before the progress, so the journal sent with it already shows the find.
                    save(player, log(player).var(key, QuestLog.foundValue(found)));
                    told = List.of(player);
                }
                if (!progress(player, quest.id(), step.id(), 1)) continue;
                Component message = Component.literal("Found: ").withStyle(ChatFormatting.GOLD)
                        .append(Component.literal(step.finds().get(index).name()).withStyle(ChatFormatting.YELLOW))
                        .append(Component.literal(" (" + found.size() + "/" + step.count() + ")").withStyle(ChatFormatting.GRAY));
                for (ServerPlayer member : told) member.sendOverlayMessage(message);
            }
        }
    }

    /**
     * A kill counts for the killer, party members close by, and inside portal instances (dungeons, raids) for every
     * player in the instance. A kill step matches the entity id (minecraft:wolf or wolf), the MobForge template or
     * definition, or a tag.
     */
    private static void killed(LivingEntity entity, DamageSource source) {
        if (!(entity.level() instanceof ServerLevel level) || entity instanceof net.minecraft.world.entity.player.Player) return;
        if (DEFINITIONS.all().isEmpty()) return;
        Set<ServerPlayer> players = new LinkedHashSet<>();
        if (source.getEntity() instanceof ServerPlayer killer) players.addAll(group(killer, PARTY_RANGE));
        if (inInstance(level)) for (ServerPlayer player : level.players()) if (!player.isSpectator()) players.add(player);
        if (players.isEmpty()) return;
        Set<String> ids = killIds(entity);
        String dimension = level.dimension().identifier().toString();
        double x = entity.getX(), z = entity.getZ();
        credit(players, QuestDefinition.Type.KILL, step -> QuestLogic.killMatches(step.target(), ids)
                && step.inArea(dimension, x, z), 1);
        searched(players, dimension, x, z, find -> find.kind().equals("entity") && QuestLogic.killMatches(find.target(), ids));
    }

    /** Every name a kill step may use for this entity. */
    static Set<String> killIds(Entity entity) {
        Set<String> ids = new LinkedHashSet<>();
        var type = BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType());
        ids.add(type.toString());
        if (type.getNamespace().equals("minecraft")) ids.add(type.getPath());
        ekuzo.crazyworldprogression.mobforge.entity.MobForgeEntityData.template(entity).ifPresent(template -> {
            ids.add(template);
            ids.add(CrazyWorldProgression.id(template).toString());
        });
        ekuzo.crazyworldprogression.mobforge.entity.MobForgeEntityData.definition(entity).ifPresent(id -> ids.add(id.toString()));
        ids.addAll(entity.entityTags());
        if (entity instanceof NpcEntity npc && !npc.definitionId().isEmpty()) ids.add(npc.definitionId());
        return ids;
    }

    static boolean inInstance(ServerLevel level) {
        if (!CwpModule.PORTALS.enabled()) return false;
        String dimension = level.dimension().identifier().toString();
        for (var instance : ekuzo.crazyworldprogression.portals.PortalService.activeInstances(level.getServer()))
            if (instance.slotDimension().toString().equals(dimension)) return true;
        return false;
    }

    /**
     * A dungeon or raid encounter ended (encounter_end): every player in that instance on a dungeon_phase step of this
     * portal or pocket, for this encounter or an earlier one, moves on.
     */
    public static void encounterCompleted(ServerLevel level, int encounters) {
        if (DEFINITIONS.all().isEmpty()) return;
        String dimension = level.dimension().identifier().toString();
        for (var instance : ekuzo.crazyworldprogression.portals.PortalService.activeInstances(level.getServer())) {
            if (!instance.slotDimension().toString().equals(dimension)) continue;
            Set<ServerPlayer> players = new LinkedHashSet<>();
            for (ServerPlayer player : level.players()) if (!player.isSpectator()) players.add(player);
            credit(players, QuestDefinition.Type.DUNGEON_PHASE, step -> QuestLogic.dungeonMatches(step.dungeon(),
                    instance.portalId().toString(), instance.templateId().toString()) && encounters >= step.encounter(), 0);
        }
    }

    /**
     * The player opened an NPC's dialog (or talked to an NPC without one): talk steps for it that complete on open,
     * for them and party members within {@link #TALK_RANGE} (everyone in an instance).
     */
    public static void talked(ServerPlayer player, String npcId) {
        credit(group(player, TALK_RANGE), QuestDefinition.Type.TALK,
                step -> step.npc().equals(npcId) && step.completeOnOpen(), 0);
    }

    /** An escorted NPC reached its target: players close by who escort it move on. */
    private static void npcArrived(NpcEntity npc) {
        if (!(npc.level() instanceof ServerLevel level) || npc.definitionId().isEmpty()) return;
        Set<ServerPlayer> players = new LinkedHashSet<>();
        for (ServerPlayer player : level.players()) if (player.distanceToSqr(npc) <= PARTY_RANGE * PARTY_RANGE) players.add(player);
        credit(players, QuestDefinition.Type.ESCORT, step -> step.npc().equals(npc.definitionId()), 0);
    }

    /** An NPC died for real: every online player (and clan) on a step for it with reset_to goes back to that step. */
    private static void npcDied(MinecraftServer server, String npcId) {
        if (npcId.isEmpty()) return;
        Set<String> clans = new HashSet<>();
        for (ServerPlayer player : List.copyOf(server.getPlayerList().getPlayers())) {
            QuestLog log = view(player);
            for (var entry : log.quests().entrySet()) {
                if (!entry.getValue().active()) continue;
                QuestDefinition quest = DEFINITIONS.get(entry.getKey());
                QuestDefinition.Step step = quest == null ? null : quest.step(entry.getValue().step());
                if (step == null || !step.npc().equals(npcId) || step.resetTo().isEmpty()) continue;
                if (quest.clan()) {
                    SocialData.Clan clan = clan(player);
                    if (clan == null || !clans.add(clan.id() + "|" + quest.id())) continue;
                }
                var npc = Npcs.DEFINITIONS.get(npcId);
                player.sendSystemMessage(Component.literal(quest.title() + ": " + (npc == null ? npcId : npc.name())
                        + " has died.").withStyle(ChatFormatting.RED));
                setStep(player, quest.id(), step.resetTo());
            }
        }
    }
}
