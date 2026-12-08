package ekuzo.crazyworldprogression.mobforge.script;

import ekuzo.crazyworldprogression.mobforge.MobForge;
import ekuzo.crazyworldprogression.mobforge.entity.MobForgeEntityData;
import ekuzo.crazyworldprogression.CrazyWorldProgression;
import ekuzo.crazyworldprogression.currency.CurrencyDefinition;
import ekuzo.crazyworldprogression.currency.CurrencyRegistry;
import ekuzo.crazyworldprogression.currency.CurrencyService;
import ekuzo.crazyworldprogression.portals.EncounterBanner;
import ekuzo.crazyworldprogression.portals.PortalService;
import ekuzo.crazyworldprogression.portals.RaidCheckpoints;
import ekuzo.crazyworldprogression.portals.RaidService;
import ekuzo.crazyworldprogression.buildings.BuildingService;
import ekuzo.crazyworldprogression.loot.LootPoolService;
import ekuzo.crazyworldprogression.api.mobforge.EntitySpawnService;
import ekuzo.crazyworldprogression.api.mobforge.EntityHandle;
import ekuzo.crazyworldprogression.api.mobforge.MobForgeHandle;
import ekuzo.crazyworldprogression.api.mobforge.ScriptEntityHandle;
import ekuzo.crazyworldprogression.api.mobforge.SpawnContext;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.resources.Identifier;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.storage.loot.LootParams;
import net.minecraft.world.level.storage.loot.LootTable;
import net.minecraft.world.level.storage.loot.parameters.LootContextParams;
import net.minecraft.world.level.storage.loot.parameters.LootContextParamSets;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;

import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.Set;
import net.minecraft.world.phys.Vec3;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.world.level.Level;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.effect.MobEffectInstance;
import java.util.concurrent.ThreadLocalRandom;
import ekuzo.crazyworldprogression.script.lang.Arguments;
import ekuzo.crazyworldprogression.script.lang.Builtin;
import ekuzo.crazyworldprogression.script.lang.ScriptError;
import ekuzo.crazyworldprogression.script.lang.ScriptInstance;
import ekuzo.crazyworldprogression.script.lang.ScriptRun;
import ekuzo.crazyworldprogression.script.lang.Values;

public final class MobScriptExecutor {
	private final Map<UUID, ActiveRun> active = new LinkedHashMap<>();
	private final Map<UUID, ActiveRun> pending = new LinkedHashMap<>();
	private final Set<UUID> canceled = new HashSet<>();
	/** Mobs spawned with mob_spawn(area=...): they stay in that area (see {@link #keepInArea}). */
	private final Map<UUID, Bound> bound = new HashMap<>();
	private boolean ticking;
	private long clock;

	private record Bound(ServerLevel level, MobScript.AreaStep area, UUID run) { }
	/** How likely a mob kept in an area turns on a player at its center, each time it checks (every 3 seconds). */
	private static final float DEFEND_CHANCE = 0.65F;

	public UUID run(MobScript script, ServerLevel level) {
		return run(script, level, Map.of(), null, null);
	}

	/** Anchors and ownership come from the caller's world or pocket instance. */
	public UUID run(MobScript script, ServerLevel level, Map<String, Vec3> anchors, UUID encounterId, UUID pocketInstanceId) {
		return run(script, level, anchors, encounterId, pocketInstanceId, false);
	}

	/** Pocket-authored runs can request supported-floor placement for every spawned mob. */
	public UUID run(MobScript script, ServerLevel level, Map<String, Vec3> anchors, UUID encounterId,
	                UUID pocketInstanceId, boolean groundSpawns) {
		return run(script, level, anchors, encounterId, pocketInstanceId, groundSpawns, 0);
	}

	/**
	 * Raid checkpoints: with resumeEncounters > 0 the run starts right after that many encounter_end steps and
	 * players are moved to that encounter_end's spawn. Rewards right after it are not given again.
	 */
	public UUID run(MobScript script, ServerLevel level, Map<String, Vec3> anchors, UUID encounterId,
	                UUID pocketInstanceId, boolean groundSpawns, int resumeEncounters) {
		return run(script, level, anchors, encounterId, pocketInstanceId, groundSpawns, resumeEncounters, BlockPos.ZERO);
	}

	/**
	 * {@code delta} is how far the script was moved from where it was written (pocket instances); scripts started
	 * with run_script are moved the same way.
	 */
	public UUID run(MobScript script, ServerLevel level, Map<String, Vec3> anchors, UUID encounterId,
	                UUID pocketInstanceId, boolean groundSpawns, int resumeEncounters, BlockPos delta) {
		return start(script, level, anchors, encounterId, pocketInstanceId, groundSpawns, resumeEncounters, delta,
				null, null);
	}

	/** Shared variable and player list maps (run_script) are used as they are; null gives the run its own. */
	private UUID start(MobScript script, ServerLevel level, Map<String, Vec3> anchors, UUID encounterId,
	                   UUID pocketInstanceId, boolean groundSpawns, int resumeEncounters, BlockPos delta,
	                   Map<String, Long> variables, Map<String, Set<UUID>> playerVariables) {
		java.util.Objects.requireNonNull(script, "script");
		java.util.Objects.requireNonNull(level, "script world");
		java.util.Objects.requireNonNull(anchors, "script anchors");
		UUID id = UUID.randomUUID();
		ActiveRun created = new ActiveRun(id, script, level, Map.copyOf(anchors), encounterId, pocketInstanceId,
				groundSpawns, delta == null ? BlockPos.ZERO : delta, variables, playerVariables);
		int resume = Math.max(0, Math.min(resumeEncounters, encounterCount(script)));
		if (resume > 0) {
			// Jump straight past the checkpoint's encounter_end; its spawn becomes the starting point.
			created.step = resumeStepIndex(script, resume);
			created.encountersCompleted = resume;
			created.suppressRewards = true;
			created.resumeFrom = (MobScript.EncounterEndStep) script.steps().get(created.step - 1);
		}
		if (script.usesLanguage()) {
			// Written-out commands keep the positions they were written with; the checkpoint's spawn moves too.
			if (created.resumeFrom != null) created.resumeFrom = (MobScript.EncounterEndStep)
					ekuzo.crazyworldprogression.portals.PocketEditorService.translate(created.resumeFrom, script.offset());
			ScriptInstance instance = new ScriptInstance(script.program(), name -> vmNative(created, name));
			instance.output(text -> MobForge.LOGGER.info("[script {}] {}", script.id(), text));
			// Raid checkpoints: how many encounters are already done; the script skips them with if checkpoint < n.
			instance.globals().put("checkpoint", (long) resume);
			created.vm = instance.start().host(created);
		}
		(ticking ? pending : active).put(id, created);
		MobForge.LOGGER.info("Started MobForge script {} (run {}).", script.id(), id);
		return id;
	}

	/**
	 * Calls one function of a Python-style script as a run of its own (with every MobForge command, waits included),
	 * without running the script's top-level code. {@code speaker} is the player whose dialog started it: quest_step()
	 * answers for them and the function gets their name when it takes an input.
	 */
	public UUID callFunction(MobScript script, ServerLevel level, String function, ServerPlayer speaker) {
		if (!script.usesLanguage()) throw new IllegalArgumentException("Script " + script.id() + " is not a Python-style script");
		Map<String, Vec3> anchors = speaker == null ? Map.of() : Map.of("origin", speaker.position());
		UUID id = start(script, level, anchors, null, null, false, 0, BlockPos.ZERO, null, null);
		ActiveRun run = (ticking ? pending : active).get(id);
		ScriptInstance instance = new ScriptInstance(script.program().library(), name -> vmNative(run, name));
		instance.output(text -> MobForge.LOGGER.info("[script {}] {}", script.id(), text));
		ScriptRun definitions = instance.start();
		definitions.resume(VM_BUDGET);
		if (!(instance.globals().get(function) instanceof ekuzo.crazyworldprogression.script.lang.ScriptFunction target)) {
			(ticking ? pending : active).remove(id);
			throw new IllegalArgumentException("Script " + script.id() + " has no function " + function);
		}
		if (speaker != null) {
			run.speaker = speaker.getUUID();
			instance.globals().put("player", speaker.getName().getString());
		}
		List<Object> args = target.code().paramCount() > 0 && speaker != null ? List.of(speaker.getName().getString()) : List.of();
		run.vm = instance.call(target, args, Map.of()).host(run);
		return id;
	}

	public int cancel(String scriptId) {
		int count = 0;
		for (ActiveRun run : active.values()) if (run.script.id().equals(scriptId)) { canceled.add(run.id); count++; }
		count += (int) pending.values().stream().filter(run -> run.script.id().equals(scriptId)).count();
		pending.values().removeIf(run -> run.script.id().equals(scriptId));
		if (!ticking) { active.keySet().removeAll(canceled); canceled.clear(); }
		return count;
	}
	public int cancelPocket(UUID pocketInstanceId) {
		int count = 0;
		for (ActiveRun run : active.values()) if (pocketInstanceId.equals(run.pocketInstanceId)) { canceled.add(run.id); count++; }
		count += (int) pending.values().stream().filter(run -> pocketInstanceId.equals(run.pocketInstanceId)).count();
		pending.values().removeIf(run -> pocketInstanceId.equals(run.pocketInstanceId));
		if (!ticking) { active.keySet().removeAll(canceled); canceled.clear(); }
		return count;
	}
	/** True while any script of this pocket instance is still running or about to start. */
	public boolean hasPocketRuns(UUID pocketInstanceId) {
		if (pocketInstanceId == null) return false;
		for (ActiveRun run : active.values())
			if (pocketInstanceId.equals(run.pocketInstanceId) && !canceled.contains(run.id)) return true;
		for (ActiveRun run : pending.values()) if (pocketInstanceId.equals(run.pocketInstanceId)) return true;
		return false;
	}
	/** Drop per-run encounter state without interrupting any following script steps. */
	public void clearPocketState(UUID pocketInstanceId) {
		if (pocketInstanceId == null) return;
		for (ActiveRun run : active.values()) if (pocketInstanceId.equals(run.pocketInstanceId)) run.clearState();
		for (ActiveRun run : pending.values()) if (pocketInstanceId.equals(run.pocketInstanceId)) run.clearState();
	}
	public void clear() { active.clear(); pending.clear(); canceled.clear(); playedSounds.clear(); ticking = false; clock = 0; }

	/** Sound IDs scripts played per world, so wipes, encounter ends and sound_stop() can stop them again. */
	private final Map<ServerLevel, Set<Identifier>> playedSounds = new java.util.WeakHashMap<>();

	/** Stops every sound a script played in this world for the players in it. */
	public void stopSounds(ServerLevel level) {
		Set<Identifier> sounds = playedSounds.remove(level);
		if (sounds != null) for (Identifier sound : sounds) sendStop(level, sound);
	}
	private void stopSound(ServerLevel level, Identifier sound) {
		Set<Identifier> sounds = playedSounds.get(level);
		if (sounds != null) sounds.remove(sound);
		sendStop(level, sound);
	}
	private static void sendStop(ServerLevel level, Identifier sound) {
		var packet = new net.minecraft.network.protocol.game.ClientboundStopSoundPacket(sound, SoundSource.MASTER);
		for (var player : level.players()) player.connection.send(packet);
	}
	public void entityDied(ServerLevel level, Entity entity) {
		for (ActiveRun run : active.values()) if (run.level == level)
		{
			for (ScriptEntityHandle handle : run.handles.values())
				if (handle.uuid().equals(entity.getUUID()) && handle instanceof EntityHandle entityHandle) entityHandle.markDead();
			if (entity instanceof net.minecraft.world.entity.Mob)
			{
				for (String tag : entity.entityTags()) run.kills.merge(tag, 1L, Long::sum);
				run.kills.merge(BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType()).toString(), 1L, Long::sum);
				MobForgeEntityData.template(entity).ifPresent(id -> {
					run.kills.merge(id, 1L, Long::sum);
					run.kills.merge(MobForge.id(id).toString(), 1L, Long::sum);
				});
				MobForgeEntityData.definition(entity).ifPresent(id -> run.kills.merge(id.toString(), 1L, Long::sum));
			}
		}
	}
	public void portalUsed(ServerLevel level, Identifier portalId) {
		for (ActiveRun run : active.values()) if (run.level == level)
			run.portalUses.merge(portalId, 1L, Long::sum);
	}

	public int activeRunCount() { return active.size(); }

	/** True while a run of the script is active (or about to start) in this world. */
	private boolean isRunning(ServerLevel level, String scriptId) {
		for (ActiveRun other : active.values())
			if (other.level == level && other.script.id().equals(scriptId) && !canceled.contains(other.id)) return true;
		for (ActiveRun other : pending.values()) if (other.level == level && other.script.id().equals(scriptId)) return true;
		return false;
	}

	/** stop_script: cancels every run of the script in this world except the calling run. */
	private void stopScript(ServerLevel level, String scriptId, UUID self) {
		for (ActiveRun other : active.values())
			if (other.level == level && other.script.id().equals(scriptId) && !other.id.equals(self)) canceled.add(other.id);
		pending.values().removeIf(other -> other.level == level && other.script.id().equals(scriptId));
	}

	/**
	 * Bound mobs walk back when they stray past their area's edge (and are put back in the middle when far out), and
	 * forget targets outside the area.
	 */
	private void keepInArea() {
		bound.entrySet().removeIf(entry -> {
			Entity entity = entry.getValue().level().getEntity(entry.getKey());
			// A mob in an unloaded chunk keeps its area while its script still runs.
			if (entity == null) return !active.containsKey(entry.getValue().run()) && !pending.containsKey(entry.getValue().run());
			if (!entity.isAlive()) return true;
			if (!(entity instanceof net.minecraft.world.entity.Mob mob)) return false;
			MobScript.AreaStep area = entry.getValue().area();
			if (mob.getTarget() != null && !area.contains(mob.getTarget().position())) mob.setTarget(null);
			if (area.defendRadius() > 0 && (mob.tickCount + mob.getId()) % 60 == 0
					&& mob.getRandom().nextFloat() < DEFEND_CHANCE) {
				// Every 3 seconds, most likely (not always) switch to whoever is at the center, mining what the
				// guards defend.
				Vec3 center = new Vec3(area.center().x(), area.center().y(), area.center().z());
				var intruder = entry.getValue().level().players().stream()
						.filter(player -> !player.isSpectator() && !player.isCreative()
								&& player.position().distanceTo(center) <= area.defendRadius())
						.min(java.util.Comparator.comparingDouble(player -> player.distanceToSqr(mob))).orElse(null);
				if (intruder != null) mob.setTarget(intruder);
			}
			if (!area.contains(mob.position())) {
				double dx = mob.getX() - area.center().x(), dz = mob.getZ() - area.center().z();
				double outside = Math.sqrt(dx * dx + dz * dz) - area.radius();
				if (outside > 8 || Math.abs(mob.getY() - area.center().y()) > area.height() + 8) {
					Vec3 middle = findGround(entry.getValue().level(), area.center().x(), area.center().y(), area.center().z());
					if (middle != null) mob.teleportTo(middle.x, middle.y, middle.z);
				} else {
					mob.getNavigation().moveTo(area.center().x(), area.center().y(), area.center().z(), 1.2);
				}
			}
			return false;
		});
	}

	/** Bound mobs can only be hurt by players (and their projectiles) inside their area. */
	public boolean allowDamage(Entity victim, net.minecraft.world.damagesource.DamageSource source) {
		Bound binding = bound.get(victim.getUUID());
		if (binding == null) return true;
		Entity attacker = source.getEntity();
		if (!(attacker instanceof net.minecraft.world.entity.player.Player player)) return true;
		return binding.area().contains(player.position());
	}

	public int activeRuns(String scriptId) {
		return (int) active.values().stream().filter(run -> run.script.id().equals(scriptId)).count();
	}

	public void tick(MinecraftServer server) {
		clock++;
		keepInArea();
		ticking = true;
		Iterator<ActiveRun> iterator = active.values().iterator();
		while (iterator.hasNext()) {
			ActiveRun run = iterator.next();
			if (canceled.contains(run.id)) { iterator.remove(); continue; }
			try {
				if (advance(run)) {
					iterator.remove();
					MobForge.LOGGER.info("{} MobForge script {} (run {}).", canceled.contains(run.id) ? "Canceled" : "Completed", run.script.id(), run.id);
				}
			} catch (RuntimeException exception) {
				iterator.remove();
				MobForge.LOGGER.warn("Canceled MobForge script {} (run {}) in {} at step {}: {}", run.script.id(), run.id, run.level.dimension().identifier(), run.step, exception.getMessage(), exception);
				ScriptSignals.failed(run.id, run.script.id(), run.level, exception.getMessage());
			}
		}
		ticking = false;
		// A run canceled after its turn this tick (stop_script) must not continue next tick.
		active.keySet().removeAll(canceled);
		canceled.clear();
		active.putAll(pending);
		pending.clear();
	}

	/** How many encounter_end steps a script has; a checkpoint can never skip past the last one. */
	public static int encounterCount(MobScript script) {
		return (int) script.steps().stream().filter(MobScript.EncounterEndStep.class::isInstance).count();
	}

	/** Index of the step right after the given number of encounter_end steps. */
	static int resumeStepIndex(MobScript script, int encounters) {
		int seen = 0;
		for (int index = 0; index < script.steps().size(); index++) {
			if (script.steps().get(index) instanceof MobScript.EncounterEndStep && ++seen == encounters) return index + 1;
		}
		return script.steps().size();
	}

	/**
	 * encounter_start and encounter_end clear what the script manages in its instance: script-spawned mobs,
	 * pasted buildings, script-added portal locations, eventboxes, redstone sensors and their counters.
	 * Variables (including player lists) are kept.
	 */
	private boolean clearScriptManaged(ActiveRun run) {
		long next = ekuzo.crazyworldprogression.buildings.BuildingService.clearInstanceBatch(
				run.level, run.buildingClearIndex, ekuzo.crazyworldprogression.cleanup.TickBudget.Priority.SCRIPT);
		if (next >= 0) {
			run.buildingClearIndex = next;
			run.wakeTick = clock + 1;
			return false;
		}
		run.buildingClearIndex = 0;
		if (run.pocketInstanceId != null) {
			java.util.List<net.minecraft.world.entity.Entity> owned = new java.util.ArrayList<>();
			for (net.minecraft.world.entity.Entity entity : run.level.getAllEntities())
				if (ekuzo.crazyworldprogression.mobforge.entity.MobForgeEntityData.pocket(entity)
						.filter(run.pocketInstanceId::equals).isPresent()) owned.add(entity);
			owned.forEach(net.minecraft.world.entity.Entity::discard);
		}
		PortalService.resetRuntimeLocations(run.level.getServer(), run.level.dimension().identifier());
		run.handles.clear();
		removeVehicles(run, new java.util.ArrayList<>(run.vehicles.keySet()));
		run.boxes.clear(); run.boxPlayers.clear(); run.boxOccupied.clear(); run.boxTriggers.clear();
		clearCharging(run);
		run.redstone.clear(); run.kills.clear(); run.portalUses.clear(); run.watches.clear();
		return true;
	}

	/** Rewards that belong to an already completed encounter and are not repeated after resuming. */
	static boolean rewardStep(MobScript.Step step) {
		return step instanceof MobScript.LootPoolStep || step instanceof MobScript.SkillXpStep
				|| step instanceof MobScript.AchievementStep
				|| step instanceof MobScript.RewardCurrencyStep || step instanceof MobScript.RewardItemStep
				|| step instanceof MobScript.RewardLootStep;
	}

	private boolean advance(ActiveRun run) {
		ScriptCondition.Context context = run.context(clock, script -> isRunning(run.level, script));
		for (var entry : run.boxes.entrySet()) {
			ScriptCondition.Box box = entry.getValue();
			if (box.mode().equals("players") && !box.playerVariable().isEmpty()) {
				Set<UUID> inside = new HashSet<>();
				for (var player : run.level.players()) {
					if (player.isSpectator() || !box.contains(player.position())) continue;
					inside.add(player.getUUID());
					if (!run.boxPlayers.getOrDefault(entry.getKey(), Set.of()).contains(player.getUUID())) {
						run.variables.remove(box.playerVariable());
						run.playerVariables.computeIfAbsent(box.playerVariable(), ignored -> new LinkedHashSet<>())
							.add(player.getUUID());
					}
				}
				run.boxPlayers.put(entry.getKey(), inside);
			}
			long count = box.count(run.level);
			if (!box.countVariable().isEmpty()) {
				run.playerVariables.remove(box.countVariable());
				run.variables.put(box.countVariable(), count);
			}
			boolean occupied = count > 0;
			if (occupied && !run.boxOccupied.getOrDefault(entry.getKey(), false))
				run.boxTriggers.merge(entry.getKey(), 1L, Long::sum);
			run.boxOccupied.put(entry.getKey(), occupied);
		}
		for (Watch watch : run.watches.values()) {
			Long count = ScriptCondition.eventCounter(watch.step.condition(), context);
			if (count != null) {
				long occurrences = Math.max(0L, count - watch.lastCount);
				watch.lastCount = count;
				if (occurrences > 0) changeVariable(run, watch.step.variable(), watch.step.operation(),
						watch.step.value(), occurrences);
				continue;
			}
			boolean current = ScriptCondition.evaluate(watch.step.condition(), run.handles, context);
			if (current && !watch.previous) changeVariable(run, watch.step.variable(), watch.step.operation(), watch.step.value());
			watch.previous = current;
		}
		trackAreas(run);
		tickAuras(run);
		tickCharging(run);
		tickVehicles(run);
		if (run.resumeFrom != null) {
			MobScript.EncounterEndStep checkpoint = run.resumeFrom;
			run.resumeFrom = null;
			if (checkpoint.spawn() != null) RaidService.moveSpawn(run.level, checkpoint.spawn().x(),
					checkpoint.spawn().y(), checkpoint.spawn().z(), true);
			EncounterBanner.show(run.level.players(), EncounterBanner.Kind.RESUMED,
					Integer.toString(run.encountersCompleted + 1));
		}
		if (clock < run.wakeTick) return false;
		if (run.awaiting != null) {
			// run_script(wait=true): continue once the started run has finished.
			if (pending.containsKey(run.awaiting) || active.containsKey(run.awaiting) && !canceled.contains(run.awaiting))
				return false;
			run.awaiting = null;
		}
		if (run.vm != null) return advanceVm(run, context);
		int operations = 0;
		while (run.step < run.script.steps().size()) {
			if (++operations > 256) return false;
			if (canceled.contains(run.id)) return true;
			MobScript.Step step = run.script.steps().get(run.step);
			if (run.suppressRewards && rewardStep(step)) {
				run.step++;
				continue;
			}
			if (step instanceof MobScript.IfStep test) {
				run.step = ScriptCondition.evaluate(test.condition(), run.handles, context)
						? run.step + 1 : run.flow.falseJump.get(run.step);
			} else if (step instanceof MobScript.ElseStep) {
				run.step = run.flow.endJump.get(run.step);
			} else if (step instanceof MobScript.EndIfStep) {
				run.step++;
			} else if (step instanceof MobScript.LoopStep loop) {
				if (!ScriptCondition.evaluate(loop.condition(), run.handles, context)) {
					run.loopCounts.remove(run.step);
					run.step = run.flow.falseJump.get(run.step);
				} else {
					int count = run.loopCounts.merge(run.step, 1, Integer::sum);
					if (count > loop.maxIterations()) throw new IllegalStateException("Loop exceeded max iterations at step " + (run.step + 1));
					run.step++;
				}
			} else if (step instanceof MobScript.EndLoopStep) {
				run.step = run.flow.loopBack.get(run.step);
				run.wakeTick = clock + 1;
				return false;
			} else {
				int index = run.step;
				Outcome outcome = perform(run, step, context, index);
				if (outcome == Outcome.RETRY) return false;
				run.step = index + 1;
				if (outcome == Outcome.PAUSE) return false;
			}
		}
		return run.watches.isEmpty();
	}

	// ---- Python-style scripts (script/lang VM) ----

	/** Instructions a script may run per tick; past it the script continues next tick. */
	private static final int VM_BUDGET = 20_000;
	private final MobScriptYaml commandReader = new MobScriptYaml();

	/**
	 * Runs a Python-style script. Commands run as the same steps old scripts use; a command that has to wait (wait,
	 * wait_until, building batches, run_script(wait=true)) pauses the script until it is done.
	 */
	private boolean advanceVm(ActiveRun run, ScriptCondition.Context context) {
		if (run.retry != null) {
			Outcome outcome = perform(run, run.retry, context, run.retryKey);
			if (outcome == Outcome.RETRY) return false;
			run.retry = null;
			if (outcome == Outcome.PAUSE) return false;
		}
		if (canceled.contains(run.id)) return true;
		run.vmContext = context;
		ScriptRun.Status status;
		try {
			status = run.vm.resume(VM_BUDGET);
		} finally {
			run.vmContext = null;
		}
		return switch (status) {
			case FINISHED, CANCELED -> run.watches.isEmpty();
			case FAILED -> throw new IllegalStateException(run.vm.error().getMessage(), run.vm.error());
			default -> false;
		};
	}

	/** The game's functions for one run: MobForge commands, checks and log(). Null for any other name. */
	private Object vmNative(ActiveRun run, String name) {
		if (ScriptCommands.isCommand(name)) return new Builtin(name, (vm, args) -> vmCommand(run, vm, name, args));
		if (ScriptCommands.isCheck(name)) return new Builtin(name, (vm, args) -> vmCheck(run, name, args));
		if (ScriptCommands.GAME.contains(name)) return new Builtin(name, (vm, args) -> {
			ScriptNatives.Native function = ScriptNatives.get(name);
			if (function == null) throw args.error("is not available (its part of CWP is switched off)");
			try {
				return function.call(host(run), args);
			} catch (ScriptError error) {
				throw error;
			} catch (IllegalArgumentException | IllegalStateException error) {
				throw args.error(error.getMessage());
			}
		});
		if (name.equals("origin")) return new Builtin(name, (vm, args) -> {
			args.allowOnly(0);
			Vec3 origin = run.anchors.get("origin");
			if (origin == null) throw args.error("has no position here: start the script with /mobforge script run or from a dialog");
			// pos() values are moved by the run's offset, so origin() gives the place before that move.
			BlockPos offset = run.script.offset();
			Map<String, Object> position = new java.util.LinkedHashMap<>();
			position.put("x", origin.x - offset.getX());
			position.put("y", origin.y - offset.getY());
			position.put("z", origin.z - offset.getZ());
			return position;
		});
		if (name.equals("log")) return new Builtin(name, (vm, args) -> {
			StringBuilder text = new StringBuilder();
			for (Object value : args.positional()) text.append(text.isEmpty() ? "" : " ").append(Values.str(value));
			MobForge.LOGGER.info("[script {}] {}", run.script.id(), text);
			return null;
		});
		return null;
	}

	/** What game functions (ScriptNatives) see of a run. */
	private ScriptHost host(ActiveRun run) {
		return new ScriptHost() {
			@Override public ServerLevel level() { return run.level; }
			@Override public BlockPos offset() { return run.script.offset(); }
			@Override public String scriptId() { return run.script.id(); }
			@Override public void tag(String tag, Entity entity) {
				if (tag != null && !tag.isBlank()) tagSpawned(run, new ekuzo.crazyworldprogression.api.mobforge.EntityHandle(entity), tag);
			}
			@Override public List<Entity> tagged(String tag) {
				List<Entity> entities = new java.util.ArrayList<>();
				ScriptEntityHandle handle = run.handles.get(tag);
				List<ScriptEntityHandle> members = handle instanceof TagGroup group ? group.living()
						: handle == null ? List.of() : List.of(handle);
				for (ScriptEntityHandle member : members) {
					Entity entity = run.level.getEntity(member.uuid());
					if (entity != null && entity.isAlive()) entities.add(entity);
				}
				return entities;
			}
			@Override public List<ServerPlayer> players(Object spec) { return scriptPlayers(run, spec); }
			@Override public ekuzo.crazyworldprogression.protection.BreakRules.Shape area(String name) {
				MobScript.AreaStep area = run.areas.get(name);
				if (area != null) return ekuzo.crazyworldprogression.protection.BreakRules.Shape.cylinder(area.center().x(),
						area.center().y(), area.center().z(), area.radius(), area.height());
				ScriptCondition.Box box = run.boxes.get(name);
				return box == null ? null : ekuzo.crazyworldprogression.protection.BreakRules.Shape.box(
						BlockPos.containing(box.min().x(), box.min().y(), box.min().z()),
						BlockPos.containing(box.max().x(), box.max().y(), box.max().z()));
			}
			@Override public ServerPlayer speaker() {
				return run.speaker == null ? null : run.level.getServer().getPlayerList().getPlayer(run.speaker);
			}
		};
	}

	/** null: everyone online in the run's world; text: a player list of the run or a name; a list: names or UUIDs. */
	private static List<ServerPlayer> scriptPlayers(ActiveRun run, Object spec) {
		var list = run.level.getServer().getPlayerList();
		if (spec == null) return List.copyOf(run.level.players());
		List<ServerPlayer> players = new java.util.ArrayList<>();
		if (spec instanceof String name && run.playerVariables.containsKey(name)) {
			for (UUID id : run.playerVariables.get(name)) {
				ServerPlayer player = list.getPlayer(id);
				if (player != null) players.add(player);
			}
			return players;
		}
		List<?> names = spec instanceof List<?> items ? items : List.of(spec);
		for (Object item : names) {
			String name = Values.str(item);
			ServerPlayer player = list.getPlayerByName(name);
			if (player == null) {
				try { player = list.getPlayer(UUID.fromString(name)); } catch (IllegalArgumentException ignored) { }
			}
			if (player != null && !players.contains(player)) players.add(player);
		}
		return players;
	}

	private Object vmCommand(ActiveRun run, ScriptRun vm, String name, Arguments args) {
		MobScript.Step step;
		try {
			step = commandReader.command(name, ScriptCommands.inputs(name, args));
		} catch (ScriptError error) {
			throw error;
		} catch (RuntimeException error) {
			throw new ScriptError(args.line(), ScriptCommands.clean(name, error.getMessage()));
		}
		step = ekuzo.crazyworldprogression.portals.PocketEditorService.translate(step, run.script.offset());
		if (run.suppressRewards && rewardStep(step)) return null;
		// Event watchers are keyed by the line that started them, so a watcher in a loop is added once (as before).
		int key = -1 - args.line();
		Outcome outcome = perform(run, step, vmContext(run), key);
		if (outcome == Outcome.RETRY) {
			run.retry = step;
			run.retryKey = key;
			vm.suspend("retry");
		} else if (outcome == Outcome.PAUSE) {
			vm.suspend("wait");
		}
		return null;
	}

	private ScriptCondition.Context vmContext(ActiveRun run) {
		return run.vmContext != null ? run.vmContext : run.context(clock, script -> isRunning(run.level, script));
	}

	/** Checks give their value (a number, true/false, a phase name) for use in any expression. */
	private Object vmCheck(ActiveRun run, String name, Arguments args) {
		ScriptCondition.Context context = vmContext(run);
		if (name.equals("elapsed")) {
			args.allowOnly(0);
			return context.elapsedTicks() / 20;
		}
		if (name.equals("powered") && args.size() == 3) {
			args.allowOnly(3);
			BlockPos pos = new BlockPos((int) args.requireLong(0, "x"), (int) args.requireLong(1, "y"),
					(int) args.requireLong(2, "z")).offset(run.script.offset());
			return ScriptCondition.powered(run.level, pos);
		}
		if (name.equals("blocks")) {
			args.allowOnly(2, "box", "block");
			String box = args.requireString(0, "box");
			Identifier block = Identifier.tryParse(args.requireString(1, "block"));
			if (block == null) throw args.error("needs a block ID such as minecraft:stone");
			return ScriptCondition.countBlocks(context, box, block);
		}
		args.allowOnly(1, "name");
		String key = args.requireString(0, "name");
		return switch (name) {
			case "var" -> run.variables.getOrDefault(key, 0L);
			case "kills" -> run.kills.getOrDefault(key, 0L);
			case "box_triggers" -> run.boxTriggers.getOrDefault(key, 0L);
			case "portal_used" -> {
				Identifier portal = Identifier.tryParse(key);
				if (portal == null) throw args.error("needs a portal ID");
				yield run.portalUses.getOrDefault(portal, 0L);
			}
			case "platform_active" -> run.variables.getOrDefault("platform_active." + key, 0L) != 0L;
			case "powered" -> {
				BlockPos pos = run.redstone.get(key);
				if (pos == null) throw args.error("unknown redstone sensor " + key);
				yield ScriptCondition.powered(run.level, pos);
			}
			case "players_in" -> {
				MobScript.AreaStep area = run.areas.get(key);
				if (area != null) yield run.level.players().stream()
						.filter(player -> !player.isSpectator() && area.contains(player.position())).count();
				ScriptCondition.Box box = run.boxes.get(key);
				if (box == null) throw args.error("unknown area or event box " + key);
				yield box.count(run.level);
			}
			case "count" -> context.listSize().applyAsLong(key);
			case "standing" -> context.standing().applyAsLong(key);
			case "running" -> isRunning(run.level, key);
			case "dead", "alive", "health_percent", "phase" -> {
				ScriptEntityHandle handle = run.handles.get(key);
				if (handle == null) {
					// Nothing spawned under this tag (yet): nothing alive.
					if (name.equals("dead")) yield true;
					if (name.equals("alive")) yield 0L;
					throw args.error("no mob tagged " + key);
				}
				yield switch (name) {
					case "dead" -> !handle.isAlive();
					case "alive" -> (long) (handle instanceof TagGroup group ? group.living().size() : handle.isAlive() ? 1 : 0);
					case "health_percent" -> handle.maxHealth() <= 0 ? 0.0 : (double) handle.health() / handle.maxHealth();
					default -> handle instanceof TagGroup group ? group.phase()
							: handle instanceof MobForgeHandle mob ? mob.phase().orElse("") : "";
				};
			}
			default -> throw args.error("is not available here");
		};
	}

	/** What a step did: finished, finished and the run waits (wait, run_script(wait=true)), or not finished yet. */
	private enum Outcome { DONE, PAUSE, RETRY }

	/**
	 * Runs one command step. {@code key} identifies the step for event watchers; RETRY means the step runs again next
	 * tick (wait_until, building batches, encounter clearing).
	 */
	private Outcome perform(ActiveRun run, MobScript.Step step, ScriptCondition.Context context, int key) {
		if (step instanceof MobScript.WaitDurationStep wait) {
			run.wakeTick = clock + wait.ticks();
			if (wait.ticks() > 0) return Outcome.PAUSE;
		} else if (step instanceof MobScript.SpawnStep spawn) {
			spawn(run, spawn);
		} else if (step instanceof MobScript.SpawnMobsStep spawn) {
			spawnMobs(run, spawn);
		} else if (step instanceof MobScript.SpawnEntityStep spawn) {
			Vec3 position = run.anchors.get(spawn.at());
			if (position == null) throw new IllegalArgumentException("Unknown anchor " + spawn.at() + " in script " + run.script.id());
			if (run.groundSpawns) position = grounded(run, position.x, position.y, position.z);
			SpawnContext spawnContext = new SpawnContext(run.level, position, 0, 0, run.encounterId, run.pocketInstanceId, run.id, Map.of());
			// Deprecated spawn_entity: its save_as name works like a mob_spawn tag.
			tagSpawned(run, EntitySpawnService.spawn(spawn.id(), spawnContext), spawn.saveAs());
		} else if (step instanceof MobScript.WaitUntilStep wait) {
			if (run.waitStartedAt < 0) run.waitStartedAt = clock;
			if (!ScriptCondition.evaluate(wait.condition(), run.handles, context)) {
				if (clock - run.waitStartedAt >= wait.timeoutTicks()) throw new IllegalStateException("wait timed out: " + wait.condition());
				return Outcome.RETRY;
			}
			run.waitStartedAt = -1;
		} else if (step instanceof MobScript.MobCastStep cast) {
			boolean cast_ = false;
			for (MobForgeHandle mob : tagged(run, cast.mob())) cast_ |= mob.castAbility(cast.ability());
			if (!cast_) MobForge.LOGGER.debug("No mob tagged {} could cast {} in script {}", cast.mob(), cast.ability(), run.script.id());
		} else if (step instanceof MobScript.SetPhaseStep phase) {
			for (MobForgeHandle mob : tagged(run, phase.mob())) mob.setPhase(phase.phase());
		} else if (step instanceof MobScript.TriggerStep trigger) {
			ScriptSignals.trigger(run.id, trigger.event(), run.level, run.handles);
		} else if (step instanceof MobScript.RewardCurrencyStep reward) {
			rewardCurrency(run, reward);
		} else if (step instanceof MobScript.RewardItemStep reward) {
			rewardItem(run, reward);
		} else if (step instanceof MobScript.RewardLootStep reward) {
			rewardLoot(run, reward);
		} else if (step instanceof MobScript.LootPoolStep loot) {
			if (run.pocketInstanceId == null && loot.playerId().isBlank())
				throw new IllegalStateException("Outside pocket instances loot() needs player= (for example an area's player list)");
			for (UUID playerId : playerTargets(run, loot.playerId())) {
				var player = run.level.getServer().getPlayerList().getPlayer(playerId);
				if (player == null || player.level() != run.level) continue;
				LootPoolService.roll(run.level.getServer(), player, loot.lootPoolId());
				// A second roll by chance with the player's Dungeoning level.
				if (ekuzo.crazyworldprogression.skills.Skills.bonusRoll(player, ekuzo.crazyworldprogression.skills.Skills.Skill.DUNGEONING))
					LootPoolService.roll(run.level.getServer(), player, loot.lootPoolId());
			}
		} else if (step instanceof MobScript.SkillXpStep xp) {
			var skill = ekuzo.crazyworldprogression.skills.Skills.Skill.parse(xp.skill());
			for (UUID playerId : playerTargets(run, xp.playerId())) {
				var player = run.level.getServer().getPlayerList().getPlayer(playerId);
				if (player != null && player.level() == run.level)
					ekuzo.crazyworldprogression.skills.Skills.add(player, skill, xp.amount());
			}
		} else if (step instanceof MobScript.AchievementStep achievement) {
			var holder = run.level.getServer().getAdvancements().get(achievement.achievementId());
			if (holder == null) throw new IllegalArgumentException("Unknown achievement " + achievement.achievementId());
			for (UUID playerId : playerTargets(run, achievement.playerId())) {
				var player = run.level.getServer().getPlayerList().getPlayer(playerId);
				if (player == null || player.level() != run.level || ekuzo.crazyworldprogression.creative.TestKits.testing(player)) continue;
				for (String criterion : player.getAdvancements().getOrStartProgress(holder).getRemainingCriteria())
					player.getAdvancements().award(holder, criterion);
			}
		} else if (step instanceof MobScript.VariableStep variable) {
			changeVariable(run, variable.name(), variable.operation(), variable.value());
		} else if (step instanceof MobScript.EventStep event) {
			run.watches.putIfAbsent(key, new Watch(event,
					ScriptCondition.eventCounter(event.condition(), context)));
		} else if (step instanceof MobScript.EventBoxStep box) {
			ScriptCondition.Box area = new ScriptCondition.Box(box.min(), box.max(), box.mode(),
					box.mobId(), box.playerVariable(), box.countVariable());
			run.boxes.put(box.name(), area);
			if (!box.countVariable().isEmpty()) run.variables.put(box.countVariable(), area.count(run.level));
			if (box.charging() != null) run.chargers.put(box.name(), new Charger(box.charging()));
			else run.chargers.remove(box.name());
			if (box.delivery() != null) run.deliveries.put(box.name(), box.delivery());
			else run.deliveries.remove(box.name());
		} else if (step instanceof MobScript.RedstoneStep sensor) {
			run.redstone.put(sensor.name(), BlockPos.containing(sensor.position().x(), sensor.position().y(), sensor.position().z()));
		} else if (step instanceof MobScript.PortalLocationStep portal) {
			PortalService.changeLocation(run.level.getServer(), run.level.dimension().identifier(),
					portal.portalId(), portal.action().equals("add") ? "add" : portal.deletesAll() ? "clear" : "remove",
					portal.locationId(),
					new Vec3(portal.position().x(), portal.position().y(), portal.position().z()),
					portal.target() == null ? null : new Vec3(portal.target().x(), portal.target().y(), portal.target().z()));
		} else if (step instanceof MobScript.BuildingStep building) {
			BlockPos origin = BlockPos.containing(building.location().x(), building.location().y(),
					building.location().z());
			if (building.action().equals("add")) {
			long next = BuildingService.clearPreviousBatch(run.level, origin,
					run.buildingClearIndex);
			if (next >= 0) {
				run.buildingClearIndex = next;
				run.wakeTick = clock + 1;
				return Outcome.RETRY;
			}
			run.buildingClearIndex = 0;
				long placed = BuildingService.spawnBatch(run.level, building.buildId(), origin, run.buildingPlaceIndex,
						BuildingService.replaces(building.mode()));
				if (placed >= 0) {
					run.buildingPlaceIndex = placed;
					run.wakeTick = clock + 1;
					return Outcome.RETRY;
				}
				run.buildingPlaceIndex = 0;
				} else {
				long next = BuildingService.clearBatch(run.level, building.buildId(), origin,
						run.buildingClearIndex, BuildingService.replaces(building.mode()));
				if (next >= 0) {
					run.buildingClearIndex = next;
					run.wakeTick = clock + 1;
					return Outcome.RETRY;
				}
				run.buildingClearIndex = 0;
				}
		} else if (step instanceof MobScript.ParticleStep particles) {
			var particle = BuiltInRegistries.PARTICLE_TYPE.getValue(particles.particleId());
			if (!(particle instanceof ParticleOptions options))
				throw new IllegalArgumentException("Particle requires additional data: " + particles.particleId());
			run.level.sendParticles(options, particles.location().x(), particles.location().y(),
					particles.location().z(), particles.count(), particles.offset().x(),
					particles.offset().y(), particles.offset().z(), particles.speed());
		} else if (step instanceof MobScript.ExplosionStep explosion) {
			run.level.explode(null, explosion.location().x(), explosion.location().y(),
					explosion.location().z(), explosion.power(), Level.ExplosionInteraction.NONE);
		} else if (step instanceof MobScript.DistancesStep distances) {
			ekuzo.crazyworldprogression.portals.PortalEnvironmentService.scriptDistances(run.level,
					distances.view(), distances.simulation());
		} else if (step instanceof MobScript.SoundStep sound) {
			var event = BuiltInRegistries.SOUND_EVENT.getValue(sound.soundId());
			if (event == null) throw new IllegalArgumentException("Unknown sound " + sound.soundId());
			playedSounds.computeIfAbsent(run.level, ignored -> new java.util.HashSet<>()).add(sound.soundId());
			if (sound.location() != null) run.level.playSound(null, sound.location().x(), sound.location().y(),
					sound.location().z(), event, SoundSource.MASTER, 1.0F, 1.0F);
			else {
				var holder = BuiltInRegistries.SOUND_EVENT.wrapAsHolder(event);
				long seed = run.level.getRandom().nextLong();
				for (var player : run.level.players())
					player.connection.send(new net.minecraft.network.protocol.game.ClientboundSoundEntityPacket(
							holder, SoundSource.MASTER, player, 1.0F, 1.0F, seed));
			}
		} else if (step instanceof MobScript.StopSoundStep stop) {
			if (stop.soundId() == null) stopSounds(run.level);
			else stopSound(run.level, stop.soundId());
		} else if (step instanceof MobScript.EffectStep effect) {
			var holder = BuiltInRegistries.MOB_EFFECT.get(ResourceKey.create(Registries.MOB_EFFECT,
					effect.effectId())).orElseThrow(() -> new IllegalArgumentException("Unknown effect " + effect.effectId()));
			for (UUID playerId : playerTargets(run, effect.playerId())) {
				var player = run.level.getServer().getPlayerList().getPlayer(playerId);
				if (player == null || player.level() != run.level) continue;
				if (effect.action().equals("remove")) player.removeEffect(holder);
				else player.addEffect(new MobEffectInstance(holder, -1, effect.amplifier()));
			}
		} else if (step instanceof MobScript.FinishInstanceStep finish) {
			MobScript.Position spawn = finish.spawn();
			PortalService.finishInstance(run.level,
					spawn == null ? null : new Vec3(spawn.x(), spawn.y(), spawn.z()));
		} else if (step instanceof MobScript.EncounterStartStep) {
			if (!clearScriptManaged(run)) return Outcome.RETRY;
			run.suppressRewards = false;
			RaidService.start(run.level);
		} else if (step instanceof MobScript.EncounterEndStep end) {
			if (!clearScriptManaged(run)) return Outcome.RETRY;
			run.encountersCompleted++;
			// Store the new spawn first so a clutch clear (wipe pending) respawns everyone there.
			if (end.spawn() != null) RaidService.moveSpawn(run.level, end.spawn().x(), end.spawn().y(),
					end.spawn().z(), false);
			RaidService.complete(run.level);
			RaidCheckpoints.encounterCompleted(run.level, run.encountersCompleted);
			if (ekuzo.crazyworldprogression.config.CwpModule.NPCS.enabled())
				ekuzo.crazyworldprogression.quest.QuestService.encounterCompleted(run.level, run.encountersCompleted);
		} else if (step instanceof MobScript.WipeStep) {
			RaidService.forceWipe(run.level);
		} else if (step instanceof MobScript.AreaStep area) {
			run.areas.put(area.name(), area);
		} else if (step instanceof MobScript.ReplaceBlocksStep replace) {
			replaceBlocks(run, replace);
		} else if (step instanceof MobScript.AuraStep aura) {
			if (aura.action().equals("remove")) run.auras.remove(aura.name());
			else run.auras.put(aura.name(), aura);
		} else if (step instanceof MobScript.MessageStep message) {
			message(run, message);
		} else if (step instanceof MobScript.MobHideStep hide) {
			ScriptEntityHandle handle = run.handles.get(hide.tag());
			List<ScriptEntityHandle> members = handle instanceof TagGroup group ? group.living()
					: handle == null ? List.of() : List.of(handle);
			for (ScriptEntityHandle member : members) {
				Entity entity = run.level.getEntity(member.uuid());
				if (entity == null || !entity.isAlive()) continue;
				run.level.sendParticles(net.minecraft.core.particles.ParticleTypes.POOF, entity.getX(),
						entity.getY() + entity.getBbHeight() / 2, entity.getZ(), 20, 0.4, 0.6, 0.4, 0.02);
				entity.setInvulnerable(hide.hidden());
				entity.setInvisible(hide.hidden());
				entity.setSilent(hide.hidden());
				entity.setNoGravity(hide.hidden());
				if (entity instanceof net.minecraft.world.entity.Mob mob) {
					mob.setNoAi(hide.hidden());
					if (hide.hidden()) mob.setTarget(null);
				}
				entity.setDeltaMovement(Vec3.ZERO);
				if (hide.location() != null)
					entity.teleportTo(hide.location().x(), hide.location().y(), hide.location().z());
			}
		} else if (step instanceof MobScript.DespawnStep despawn) {
			ScriptEntityHandle handle = run.handles.get(despawn.tag());
			List<ScriptEntityHandle> members = handle instanceof TagGroup group ? group.living()
					: handle == null ? List.of() : List.of(handle);
			for (ScriptEntityHandle member : members) {
				Entity entity = run.level.getEntity(member.uuid());
				if (entity == null || !entity.isAlive()) continue;
				run.level.sendParticles(net.minecraft.core.particles.ParticleTypes.POOF, entity.getX(),
						entity.getY() + entity.getBbHeight() / 2, entity.getZ(), 10, 0.3, 0.4, 0.3, 0.02);
				entity.discard();
			}
		} else if (step instanceof MobScript.PlayersStep players) {
			changePlayers(run, players);
		} else if (step instanceof MobScript.TeleportStep teleport) {
			teleport(run, teleport);
		} else if (step instanceof MobScript.SetBlockStep set) {
			if (!BuiltInRegistries.BLOCK.containsKey(set.block()))
				throw new IllegalArgumentException("Unknown block " + set.block());
			BlockPos target = BlockPos.containing(set.location().x(), set.location().y(), set.location().z());
			ekuzo.crazyworldprogression.buildings.BuildingService.recordScriptEdit(run.level, target, target);
			run.level.setBlock(target, BuiltInRegistries.BLOCK.getValue(set.block()).defaultBlockState(), 3);
		} else if (step instanceof MobScript.KillStep kill) {
			for (var player : onlinePlayers(run, kill.playerId()))
				if (player.isAlive() && !player.isSpectator() && !player.isCreative()) player.kill(run.level);
		} else if (step instanceof MobScript.BoatStep boat) {
			if (boat.action().equals("remove")) removeVehicles(run, new java.util.ArrayList<>(playerTargets(run, boat.playerId())));
			else spawnVehicle(run, boat);
		} else if (step instanceof MobScript.RunScriptStep runStep) {
			MobScript child = MobForge.SCRIPTS.get(runStep.script())
					.orElseThrow(() -> new IllegalArgumentException("Unknown script " + runStep.script()));
			if (!run.delta.equals(BlockPos.ZERO))
				child = ekuzo.crazyworldprogression.portals.PocketEditorService.translate(child, run.delta);
			UUID childId = start(child, run.level, run.anchors, run.encounterId, run.pocketInstanceId,
					run.groundSpawns, 0, run.delta, run.variables, run.playerVariables);
			if (runStep.waitForEnd()) {
				run.awaiting = childId;
				return Outcome.PAUSE;
			}
		} else if (step instanceof MobScript.StopScriptStep stop) {
			stopScript(run.level, stop.script(), run.id);
		} else if (step instanceof MobScript.RevivePointStep revive) {
			Vec3 point = revive.location() == null ? null
					: new Vec3(revive.location().x(), revive.location().y(), revive.location().z());
			for (var player : onlinePlayers(run, revive.playerId())) RaidService.setRevivePoint(player, point);
		} else if (step instanceof MobScript.ShuffleStep shuffle) {
			List<Long> values = ScriptRandom.shuffle(shuffle.count(), ThreadLocalRandom.current());
			for (int i = 0; i < values.size(); i++) setNumber(run, shuffle.name() + "_" + (i + 1), values.get(i));
		} else if (step instanceof MobScript.SequenceStep sequence) {
			long answer = run.variables.getOrDefault(sequence.answer(), 0L);
			if (answer < 1 || answer > sequence.options())
				throw new IllegalStateException("sequence answer variable " + sequence.answer() + " must hold 1 to "
						+ sequence.options() + ", not " + answer);
			List<Long> values = ScriptRandom.sequence(sequence.length(), sequence.options(), answer,
					sequence.hits(), ThreadLocalRandom.current());
			for (int i = 0; i < values.size(); i++) setNumber(run, sequence.name() + "_" + (i + 1), values.get(i));
		} else {
			throw new IllegalStateException("Unsupported script step " + step.getClass().getSimpleName());
		}
		return Outcome.DONE;
	}
	/**
	 * Players inside an area join its player list; someone on the list who is outside gets a countdown in the action
	 * bar and is taken off the list when the grace time runs out.
	 */
	private void trackAreas(ActiveRun run) {
		for (MobScript.AreaStep area : run.areas.values()) {
			Set<UUID> listed = area.playerVariable().isEmpty() ? new LinkedHashSet<>()
					: run.playerVariables.computeIfAbsent(area.playerVariable(), ignored -> new LinkedHashSet<>());
			Map<UUID, Long> left = run.areaLeft.computeIfAbsent(area.name(), ignored -> new HashMap<>());
			for (var player : run.level.players()) {
				if (player.isSpectator() || !area.contains(player.position())) continue;
				if (!area.playerVariable().isEmpty()) {
					run.variables.remove(area.playerVariable());
					if (listed.add(player.getUUID())) player.sendSystemMessage(net.minecraft.network.chat.Component
							.literal("You joined the event. Stay in the area to keep your reward.")
							.withStyle(net.minecraft.ChatFormatting.GOLD));
				}
				if (left.remove(player.getUUID()) != null)
					player.sendOverlayMessage(net.minecraft.network.chat.Component.literal("Back in the event area")
							.withStyle(net.minecraft.ChatFormatting.GREEN));
			}
			for (Iterator<UUID> iterator = listed.iterator(); iterator.hasNext(); ) {
				UUID id = iterator.next();
				var player = run.level.getServer().getPlayerList().getPlayer(id);
				boolean inside = player != null && player.level() == run.level && !player.isSpectator()
						&& area.contains(player.position());
				if (inside) continue;
				long since = left.computeIfAbsent(id, ignored -> clock);
				long remaining = area.graceTicks() - (clock - since);
				if (remaining <= 0) {
					iterator.remove();
					left.remove(id);
					if (player != null) player.sendSystemMessage(net.minecraft.network.chat.Component
							.literal("You left the event area and no longer take part.")
							.withStyle(net.minecraft.ChatFormatting.RED));
				} else if (player != null && (clock - since) % 20 == 0) {
					player.sendOverlayMessage(net.minecraft.network.chat.Component.literal("Return to the event area: "
							+ ((remaining + 19) / 20) + "s").withStyle(net.minecraft.ChatFormatting.RED));
				}
			}
			if (!area.countVariable().isEmpty()) {
				run.playerVariables.remove(area.countVariable());
				run.variables.put(area.countVariable(), (long) listed.size());
			}
		}
	}

	/**
	 * Charging platforms, delivery boxes and running charge effects (see {@link MobScript.Charging} and
	 * {@link MobScript.Delivery}). Creative and spectator players take no part.
	 */
	private void tickCharging(ActiveRun run) {
		Set<String> stackIds = new HashSet<>();
		Map<String, MobScript.Charging> stackOptions = new HashMap<>();
		Map<String, Set<UUID>> onPlatforms = new HashMap<>();
		for (var entry : run.chargers.entrySet()) {
			ScriptCondition.Box box = run.boxes.get(entry.getKey());
			if (box == null) continue;
			Charger charger = entry.getValue();
			MobScript.Charging options = charger.options;
			stackIds.add(options.stackId());
			stackOptions.putIfAbsent(options.stackId(), options);
			List<net.minecraft.server.level.ServerPlayer> inside = run.level.players().stream()
					.filter(player -> !player.isSpectator() && !player.isCreative() && box.contains(player.position()))
					.toList();
			inside.forEach(player -> onPlatforms.computeIfAbsent(options.stackId(), id -> new HashSet<>()).add(player.getUUID()));
			Vec3 center = new Vec3((box.min().x() + box.max().x() + 1) / 2, box.min().y(), (box.min().z() + box.max().z() + 1) / 2);
			if (!inside.isEmpty() && !charger.activated) {
				charger.activated = true;
				charger.lastStack = clock;
				run.level.playSound(null, center.x, center.y, center.z, net.minecraft.sounds.SoundEvents.BEACON_ACTIVATE,
						SoundSource.HOSTILE, 2.0F, 1.0F);
			}
			run.variables.put("platform_active." + entry.getKey(), charger.activated ? 1L : 0L);
			if (!inside.isEmpty() && clock - charger.lastStack >= options.intervalTicks()) {
				charger.lastStack = clock;
				Map<UUID, Integer> stacks = run.stacks.computeIfAbsent(options.stackId(), ignored -> new HashMap<>());
				for (var player : inside) {
					int count = stacks.merge(player.getUUID(), 1, Integer::sum);
					if (count < options.maxStacks()) {
						showStacks(player, options, count);
						player.level().playSound(null, player.getX(), player.getY(), player.getZ(),
								net.minecraft.sounds.SoundEvents.EXPERIENCE_ORB_PICKUP, SoundSource.PLAYERS, 0.6F,
								0.6F + count / (float) options.maxStacks());
						continue;
					}
					stacks.remove(player.getUUID());
					showStacks(player, options, 0);
					if (charger.chargesLeft > 0) {
						charger.chargesLeft--;
						charge(run, player, options);
					} else {
						player.sendSystemMessage(net.minecraft.network.chat.Component.translatable(
								"message.crazy-world-progression.script.no_charge").withStyle(net.minecraft.ChatFormatting.RED));
						run.level.playSound(null, player.getX(), player.getY(), player.getZ(),
								net.minecraft.sounds.SoundEvents.LIGHTNING_BOLT_THUNDER, SoundSource.HOSTILE, 1.0F, 1.2F);
						player.kill(run.level);
					}
				}
			}
			if (options.abandonTicks() <= 0 || !charger.activated) continue;
			int before = (int) (charger.danger / 20);
			charger.danger = inside.isEmpty() ? charger.danger + 1 : Math.max(0, charger.danger - options.abandonRecover());
			if (charger.danger >= options.abandonTicks()) {
				charger.danger = 0;
				charger.activated = false;
				run.level.explode(null, center.x, center.y + 0.5, center.z, 4.0F, Level.ExplosionInteraction.NONE);
				RaidService.forceWipe(run.level);
				continue;
			}
			int now = (int) (charger.danger / 20);
			if (inside.isEmpty() && now > before)
				// Each death-value step a deeper warning; the last one before the wipe rings a bell.
				run.level.playSound(null, center.x, center.y, center.z, now >= options.abandonTicks() / 20 - 1
								? net.minecraft.sounds.SoundEvents.NOTE_BLOCK_BELL : net.minecraft.sounds.SoundEvents.NOTE_BLOCK_BASS,
						SoundSource.HOSTILE, 3.0F, 0.5F + 0.25F * now);
			if (charger.danger > 0 && clock % 5 == 0) {
				var message = net.minecraft.network.chat.Component.translatable("message.crazy-world-progression.script.abandoned",
						entry.getKey(), (int) Math.ceil(charger.danger / 20), (int) Math.ceil(options.abandonTicks() / 20.0))
						.withStyle(inside.isEmpty() ? net.minecraft.ChatFormatting.RED : net.minecraft.ChatFormatting.GOLD);
				for (var player : run.level.players())
					if (!player.isSpectator() && player.position().distanceTo(center) <= 48 && !box.contains(player.position()))
						player.sendOverlayMessage(message);
			}
		}
		// Stacks fade for players on no platform of their stack, and vanish with the last platform of a stack.
		for (var stack : List.copyOf(run.stacks.entrySet())) {
			MobScript.Charging options = stackOptions.get(stack.getKey());
			if (options == null) {
				for (UUID id : stack.getValue().keySet()) clearStackEffect(run, id, run.stackEffects.get(stack.getKey()));
				run.stacks.remove(stack.getKey());
				continue;
			}
			if (options.decayTicks() <= 0 || clock % options.decayTicks() != 0) continue;
			Set<UUID> standing = onPlatforms.getOrDefault(stack.getKey(), Set.of());
			for (var player : List.copyOf(stack.getValue().entrySet())) {
				if (standing.contains(player.getKey())) continue;
				int count = player.getValue() - 1;
				if (count <= 0) stack.getValue().remove(player.getKey());
				else stack.getValue().put(player.getKey(), count);
				var online = run.level.getServer().getPlayerList().getPlayer(player.getKey());
				if (online != null) showStacks(online, options, Math.max(0, count));
			}
		}
		stackOptions.forEach((id, options) -> run.stackEffects.put(id, options.stackEffect()));
		run.variables.keySet().removeIf(name -> name.startsWith("platform_active.")
				&& !run.chargers.containsKey(name.substring("platform_active.".length())));
		for (var entry : run.deliveries.entrySet()) {
			ScriptCondition.Box box = run.boxes.get(entry.getKey());
			if (box == null) continue;
			var effect = effect(entry.getValue().removeEffect());
			for (var player : run.level.players()) {
				if (player.isSpectator() || !box.contains(player.position())) continue;
				boolean carried = run.charged.remove(player.getUUID()) != null;
				if (!player.removeEffect(effect) && !carried) continue;
				run.level.playSound(null, player.getX(), player.getY(), player.getZ(),
						net.minecraft.sounds.SoundEvents.BEACON_POWER_SELECT, SoundSource.PLAYERS, 2.0F, 1.2F);
				run.level.playSound(null, player.getX(), player.getY(), player.getZ(),
						net.minecraft.sounds.SoundEvents.AMETHYST_BLOCK_CHIME, SoundSource.PLAYERS, 2.0F, 1.0F);
				if (!entry.getValue().variable().isEmpty()) changeVariable(run, entry.getValue().variable(), "increment", "1");
			}
		}
		for (Iterator<Map.Entry<UUID, Charge>> charges = run.charged.entrySet().iterator(); charges.hasNext(); ) {
			var charge = charges.next();
			var player = run.level.getServer().getPlayerList().getPlayer(charge.getKey());
			long left = charge.getValue().expiresAt() - clock;
			if (left > 0) {
				// Ticks like a fuse, faster towards the end.
				long every = left <= 100 ? 5 : left <= 200 ? 10 : left <= 400 ? 20 : 40;
				if (player != null && player.level() == run.level && left % every == 0)
					run.level.playSound(null, player.getX(), player.getY(), player.getZ(),
							net.minecraft.sounds.SoundEvents.NOTE_BLOCK_HAT, SoundSource.PLAYERS, 1.5F,
							left <= 100 ? 2.0F : left <= 200 ? 1.6F : 1.2F);
				continue;
			}
			charges.remove();
			if (player == null || player.level() != run.level || player.isSpectator()) continue;
			player.removeEffect(effect(charge.getValue().effect()));
			run.level.explode(null, player.getX(), player.getY() + 0.5, player.getZ(), 3.0F, Level.ExplosionInteraction.NONE);
			// Always fatal, whatever the player's health, armour or totems.
			if (player.isAlive()) player.kill(run.level);
		}
	}

	/** The stack count as the level of the platform's stack_effect (shown on the left for stacked effects). */
	private static void showStacks(net.minecraft.server.level.ServerPlayer player, MobScript.Charging options, int count) {
		if (options.stackEffect() == null) {
			if (count > 0) player.sendOverlayMessage(net.minecraft.network.chat.Component.translatable(
					"message.crazy-world-progression.script.stacks", count, options.maxStacks()));
			return;
		}
		var effect = effect(options.stackEffect());
		player.removeEffect(effect);
		boolean stacked = ekuzo.crazyworldprogression.progression.equipment.StackedEffects.contains(options.stackEffect());
		if (count > 0) player.addEffect(new MobEffectInstance(effect, MobEffectInstance.INFINITE_DURATION, count - 1,
				false, !stacked, !stacked));
	}

	private static void clearStackEffect(ActiveRun run, UUID id, Identifier effect) {
		var player = run.level.getServer().getPlayerList().getPlayer(id);
		if (player == null || effect == null) return;
		try { player.removeEffect(effect(effect)); }
		catch (IllegalArgumentException ignored) { }
	}

	/** Turns full stacks into the platform's effect, timed when it has a duration. */
	private void charge(ActiveRun run, net.minecraft.server.level.ServerPlayer player, MobScript.Charging options) {
		int duration = options.onMaxTicks() > 0 ? (int) Math.min(Integer.MAX_VALUE, options.onMaxTicks())
				: MobEffectInstance.INFINITE_DURATION;
		boolean stacked = ekuzo.crazyworldprogression.progression.equipment.StackedEffects.contains(options.onMax());
		player.addEffect(new MobEffectInstance(effect(options.onMax()), duration, 0, false, !stacked, !stacked));
		run.level.playSound(null, player.getX(), player.getY(), player.getZ(),
				net.minecraft.sounds.SoundEvents.RESPAWN_ANCHOR_CHARGE, SoundSource.PLAYERS, 2.0F, 0.8F);
		player.sendSystemMessage(net.minecraft.network.chat.Component.translatable(
				"message.crazy-world-progression.script.charged").withStyle(net.minecraft.ChatFormatting.GOLD));
		if (options.onExpire().equals("explode"))
			run.charged.put(player.getUUID(), new Charge(options.onMax(), clock + options.onMaxTicks()));
	}

	private static net.minecraft.core.Holder<net.minecraft.world.effect.MobEffect> effect(Identifier id) {
		return BuiltInRegistries.MOB_EFFECT.get(ResourceKey.create(Registries.MOB_EFFECT, id))
				.orElseThrow(() -> new IllegalArgumentException("Unknown effect " + id));
	}

	/** Forget platforms, deliveries and stacks; a timed charge is taken off its carrier without exploding. */
	private static void clearCharging(ActiveRun run) {
		for (var charge : run.charged.entrySet()) {
			var player = run.level.getServer().getPlayerList().getPlayer(charge.getKey());
			if (player != null) {
				try { player.removeEffect(effect(charge.getValue().effect())); }
				catch (IllegalArgumentException ignored) { }
			}
		}
		for (var stack : run.stacks.entrySet())
			for (UUID id : stack.getValue().keySet()) clearStackEffect(run, id, run.stackEffects.get(stack.getKey()));
		run.variables.keySet().removeIf(name -> name.startsWith("platform_active."));
		run.chargers.clear(); run.deliveries.clear(); run.stacks.clear(); run.charged.clear();
	}

	/** One charging platform of a run. */
	private static final class Charger {
		private final MobScript.Charging options;
		private int chargesLeft;
		private boolean activated;
		private double danger;
		private long lastStack = Long.MIN_VALUE / 2;
		private Charger(MobScript.Charging options) { this.options = options; this.chargesLeft = options.charges(); }
	}

	/** A charge effect that explodes its carrier at {@code expiresAt} unless it is delivered first. */
	private record Charge(Identifier effect, long expiresAt) { }

	/** Every interval, one more level of each aura's effect for players near it. */
	private void tickAuras(ActiveRun run) {
		for (MobScript.AuraStep aura : run.auras.values()) {
			if (aura.intervalTicks() <= 0 || clock % aura.intervalTicks() != 0) continue;
			var effect = BuiltInRegistries.MOB_EFFECT.get(ResourceKey.create(Registries.MOB_EFFECT, aura.effectId()))
					.orElseThrow(() -> new IllegalArgumentException("Unknown effect " + aura.effectId()));
			Vec3 center = new Vec3(aura.center().x(), aura.center().y(), aura.center().z());
			for (var player : run.level.players()) {
				if (player.isSpectator() || player.isCreative() || player.position().distanceTo(center) > aura.radius()) continue;
				MobEffectInstance current = player.getEffect(effect);
				int level = current == null ? 0 : Math.min(aura.maxStacks() - 1, current.getAmplifier() + 1);
				// Stacked effects show on the left side as stacks, not as a vanilla icon.
				boolean stacked = ekuzo.crazyworldprogression.progression.equipment.StackedEffects.contains(aura.effectId());
				player.addEffect(new MobEffectInstance(effect, (int) Math.max(1, aura.durationTicks()), level, false, !stacked, !stacked));
			}
		}
	}

	private static void replaceBlocks(ActiveRun run, MobScript.ReplaceBlocksStep replace) {
		var from = BuiltInRegistries.BLOCK.getValue(replace.from());
		var to = BuiltInRegistries.BLOCK.getValue(replace.to());
		if (from == null || to == null || replace.from().equals(BuiltInRegistries.BLOCK.getDefaultKey()) && !replace.from().getPath().equals("air"))
			throw new IllegalArgumentException("Unknown block in replace_blocks");
		BlockPos min, max;
		MobScript.AreaStep area = replace.area().isEmpty() ? null : run.areas.get(replace.area());
		if (!replace.area().isEmpty()) {
			if (area != null) {
				min = BlockPos.containing(area.center().x() - area.radius(), area.center().y() - area.height(), area.center().z() - area.radius());
				max = BlockPos.containing(area.center().x() + area.radius(), area.center().y() + area.height(), area.center().z() + area.radius());
			} else {
				ScriptCondition.Box box = run.boxes.get(replace.area());
				if (box == null) throw new IllegalArgumentException("Unknown area or event box " + replace.area());
				min = BlockPos.containing(box.min().x(), box.min().y(), box.min().z());
				max = BlockPos.containing(box.max().x(), box.max().y(), box.max().z());
			}
		} else {
			min = BlockPos.containing(replace.min().x(), replace.min().y(), replace.min().z());
			max = BlockPos.containing(replace.max().x(), replace.max().y(), replace.max().z());
		}
		long volume = (long) (max.getX() - min.getX() + 1) * (max.getY() - min.getY() + 1) * (max.getZ() - min.getZ() + 1);
		if (volume > 4_000_000) throw new IllegalArgumentException("replace_blocks covers too many blocks (max 4 million)");
		var state = to.defaultBlockState();
		ekuzo.crazyworldprogression.buildings.BuildingService.recordScriptEdit(run.level, min, max);
		for (BlockPos pos : BlockPos.betweenClosed(min, max)) {
			if (area != null && !area.contains(Vec3.atCenterOf(pos))) continue;
			if (run.level.getBlockState(pos).is(from)) run.level.setBlock(pos, state, 3);
		}
	}

	private static void message(ActiveRun run, MobScript.MessageStep message) {
		var text = net.minecraft.network.chat.Component.literal(message.text())
				.withStyle(java.util.Objects.requireNonNullElse(MobScriptYaml.color(message.color()),
						net.minecraft.ChatFormatting.WHITE));
		for (UUID playerId : playerTargets(run, message.playerId())) {
			var player = run.level.getServer().getPlayerList().getPlayer(playerId);
			if (player == null || player.level() != run.level) continue;
			switch (message.style()) {
				case "actionbar" -> player.sendOverlayMessage(text);
				case "title" -> {
					player.connection.send(new net.minecraft.network.protocol.game.ClientboundSetTitlesAnimationPacket(5, 40, 10));
					player.connection.send(new net.minecraft.network.protocol.game.ClientboundSetTitleTextPacket(text));
				}
				default -> player.sendSystemMessage(text);
			}
		}
	}

	/** The players of a list (or everyone in the world for a blank list) who are online in the run's world. */
	private static List<net.minecraft.server.level.ServerPlayer> onlinePlayers(ActiveRun run, String playerId) {
		List<net.minecraft.server.level.ServerPlayer> result = new java.util.ArrayList<>();
		for (UUID id : playerTargets(run, playerId)) {
			var player = run.level.getServer().getPlayerList().getPlayer(id);
			if (player != null && player.level() == run.level) result.add(player);
		}
		return result;
	}

	/** players(...): set, add, remove, take or clear the players of a list. */
	private static void changePlayers(ActiveRun run, MobScript.PlayersStep step) {
		Set<UUID> source;
		if (step.from().isEmpty()) {
			source = new LinkedHashSet<>();
			for (var player : run.level.players()) if (!player.isSpectator()) source.add(player.getUUID());
		} else source = run.playerVariables.getOrDefault(step.from(), new LinkedHashSet<>());
		run.variables.remove(step.list());
		Set<UUID> list = run.playerVariables.computeIfAbsent(step.list(), ignored -> new LinkedHashSet<>());
		switch (step.action()) {
			case "set" -> { list.clear(); list.addAll(source); }
			case "add" -> list.addAll(source);
			case "remove" -> list.removeAll(source);
			case "keep" -> list.retainAll(source);
			case "clear" -> list.clear();
			case "take" -> {
				List<UUID> candidates = new java.util.ArrayList<>(source);
				candidates.removeAll(list);
				java.util.Collections.shuffle(candidates);
				for (UUID id : candidates.subList(0, Math.min(step.count(), candidates.size()))) {
					list.add(id);
					if (!step.from().isEmpty()) source.remove(id);
				}
			}
			default -> throw new IllegalArgumentException("Unknown players action " + step.action());
		}
	}

	/** teleport(...): players riding something take the whole vehicle, with everyone on it, along. */
	private static void teleport(ActiveRun run, MobScript.TeleportStep step) {
		Vec3 target = new Vec3(step.location().x(), step.location().y(), step.location().z());
		Set<Entity> moved = new HashSet<>();
		for (var player : onlinePlayers(run, step.playerId())) {
			if (player.isSpectator()) continue;
			float yaw = step.yaw() == null ? player.getYRot() : step.yaw().floatValue();
			float pitch = step.pitch() == null ? player.getXRot() : step.pitch().floatValue();
			Entity vehicle = player.getRootVehicle();
			if (vehicle != player) {
				if (!moved.add(vehicle)) continue;
				vehicle.teleport(new net.minecraft.world.level.portal.TeleportTransition(run.level, target, Vec3.ZERO,
						yaw, vehicle.getXRot(), net.minecraft.world.level.portal.TeleportTransition.DO_NOTHING));
				vehicle.resetFallDistance();
				for (Entity passenger : vehicle.getIndirectPassengers()) passenger.resetFallDistance();
			} else {
				player.teleportTo(run.level, target.x, target.y, target.z, java.util.Set.of(), yaw, pitch, false);
				player.resetFallDistance();
			}
		}
	}

	/** boat(...): a new vehicle at the location with the list's players on it; it replaces their previous one. */
	private static void spawnVehicle(ActiveRun run, MobScript.BoatStep step) {
		List<net.minecraft.server.level.ServerPlayer> riders = new java.util.ArrayList<>();
		for (var player : onlinePlayers(run, step.playerId())) if (!player.isSpectator()) riders.add(player);
		removeVehicles(run, riders.stream().map(Entity::getUUID).toList());
		Vec3 at = new Vec3(step.location().x(), step.location().y(), step.location().z());
		float yaw = step.yaw() != null ? step.yaw().floatValue() : riders.isEmpty() ? 0F : riders.get(0).getYRot();
		ScriptEntityHandle handle = EntitySpawnService.spawn(step.type(), new SpawnContext(run.level, at, yaw, 0,
				run.encounterId, run.pocketInstanceId, run.id, Map.of()));
		Entity vehicle = run.level.getEntity(handle.uuid());
		if (!(vehicle instanceof net.minecraft.world.entity.vehicle.VehicleEntity)) {
			if (vehicle != null) vehicle.discard();
			throw new IllegalArgumentException(step.type() + " is not a boat or other vehicle");
		}
		for (var rider : riders) {
			rider.stopRiding();
			rider.teleportTo(run.level, at.x, at.y, at.z, java.util.Set.of(), yaw, rider.getXRot(), false);
			if (!rider.startRiding(vehicle)) continue;
			run.vehicles.put(rider.getUUID(), vehicle.getUUID());
			if (step.locked()) run.lockedRiders.add(rider.getUUID());
		}
	}

	/** Takes these riders off the run's vehicles; a vehicle none of the run's riders use any more is removed. */
	private static void removeVehicles(ActiveRun run, java.util.Collection<UUID> riders) {
		for (UUID rider : riders) {
			run.lockedRiders.remove(rider);
			UUID vehicleId = run.vehicles.remove(rider);
			if (vehicleId == null || run.vehicles.containsValue(vehicleId)) continue;
			Entity vehicle = run.level.getEntity(vehicleId);
			if (vehicle != null) {
				vehicle.ejectPassengers();
				vehicle.discard();
			}
		}
	}

	/**
	 * Locked riders who got off are put back on. Riders who are gone, down, or (unlocked) got off are let go, and a
	 * vehicle nobody of the run is on any more is removed.
	 */
	private static void tickVehicles(ActiveRun run) {
		if (run.vehicles.isEmpty()) return;
		List<UUID> released = new java.util.ArrayList<>();
		for (var entry : run.vehicles.entrySet()) {
			Entity vehicle = run.level.getEntity(entry.getValue());
			var rider = run.level.getServer().getPlayerList().getPlayer(entry.getKey());
			if (vehicle == null || !vehicle.isAlive() || rider == null || rider.level() != run.level
					|| !rider.isAlive() || rider.isSpectator()) {
				released.add(entry.getKey());
				continue;
			}
			if (rider.getVehicle() == vehicle) continue;
			if (run.lockedRiders.contains(rider.getUUID()) && rider.getVehicle() == null && rider.distanceTo(vehicle) < 8
					&& rider.startRiding(vehicle)) continue;
			released.add(entry.getKey());
		}
		if (!released.isEmpty()) removeVehicles(run, released);
	}

	private static Set<UUID> playerTargets(ActiveRun run, String playerId) {
		Set<UUID> targets = new LinkedHashSet<>();
		if (playerId.isBlank()) {
			for (var player : run.level.players()) targets.add(player.getUUID());
			return targets;
		}
		String reference = playerId;
		if (reference.startsWith("${") && reference.endsWith("}"))
			reference = reference.substring(2, reference.length() - 1);
		Set<UUID> saved = run.playerVariables.get(reference);
		if (saved != null) return saved;
		try { targets.add(UUID.fromString(reference)); }
		catch (IllegalArgumentException exception) {
			throw new IllegalArgumentException("Unknown player variable or UUID " + playerId);
		}
		return targets;
	}
	private static void setNumber(ActiveRun run, String name, long value) {
		run.playerVariables.remove(name);
		run.variables.put(name, value);
	}
	private static void changeVariable(ActiveRun run, String name, String operation, String value) {
		changeVariable(run, name, operation, value, 1L);
	}
	private static void changeVariable(ActiveRun run, String name, String operation, String value, long occurrences) {
		if (operation.equals("copy")) {
			setNumber(run, name, run.variables.getOrDefault(value, 0L));
			return;
		}
		if (operation.equals("random")) {
			long[] range = MobScriptYaml.randomRange(value);
			run.playerVariables.remove(name);
			run.variables.put(name, ThreadLocalRandom.current().nextLong(range[0], range[1] + 1));
			return;
		}
		long number = value.equals("true") ? 1L : value.equals("false") ? 0L : Long.parseLong(value);
		run.playerVariables.remove(name);
		if (operation.equals("set")) run.variables.put(name, number);
		else run.variables.put(name, Math.addExact(run.variables.getOrDefault(name, 0L),
				Math.multiplyExact(number, occurrences)));
	}
	private static final class Watch {
		private final MobScript.EventStep step;
		private boolean previous;
		private long lastCount;
		private Watch(MobScript.EventStep step, Long count) { this.step = step; this.lastCount = count == null ? 0L : count; }
	}

	private static void rewardCurrency(ActiveRun run, MobScript.RewardCurrencyStep reward) {
		if (run.pocketInstanceId == null) throw new IllegalStateException("Player rewards require a pocket instance");
		CurrencyDefinition definition = CurrencyRegistry.require(reward.currency());
		if (definition.scope() != CurrencyDefinition.CurrencyScope.PLAYER) {
			throw new IllegalArgumentException("Reward currency must be player scoped: " + reward.currency());
		}
		var players = java.util.List.copyOf(run.level.players());
		for (var player : players) {
			Math.addExact(CurrencyService.getBalance(run.level.getServer(), player.getUUID(), reward.currency()),
					reward.amount());
		}
		for (var player : players) {
			CurrencyService.credit(run.level.getServer(), player.getUUID(), reward.currency(), reward.amount());
		}
	}

	private static void rewardItem(ActiveRun run, MobScript.RewardItemStep reward) {
		if (run.pocketInstanceId == null) throw new IllegalStateException("Player rewards require a pocket instance");
		Item item = BuiltInRegistries.ITEM.getValue(reward.item());
		if (item == null || item == Items.AIR) throw new IllegalArgumentException("Unknown reward item: " + reward.item());
		for (var player : run.level.players()) {
			int remaining = reward.count();
			while (remaining > 0) {
				int count = Math.min(remaining, item.getDefaultMaxStackSize());
				give(player, new ItemStack(item, count));
				remaining -= count;
			}
		}
	}

	private static void rewardLoot(ActiveRun run, MobScript.RewardLootStep reward) {
		if (run.pocketInstanceId == null) throw new IllegalStateException("Player rewards require a pocket instance");
		ResourceKey<LootTable> key = ResourceKey.create(Registries.LOOT_TABLE, reward.lootTable());
		LootTable table = run.level.getServer().reloadableRegistries().getLootTable(key);
		if (table == LootTable.EMPTY) throw new IllegalArgumentException("Unknown or empty loot table: " + reward.lootTable());
		for (var player : run.level.players()) {
			LootParams params = new LootParams.Builder(run.level)
					.withParameter(LootContextParams.ORIGIN, player.position())
					.withLuck(player.getLuck()).create(LootContextParamSets.CHEST);
			for (int roll = 0; roll < reward.rolls(); roll++) {
				for (ItemStack stack : table.getRandomItems(params)) give(player, stack);
			}
		}
	}

	private static void give(net.minecraft.server.level.ServerPlayer player, ItemStack stack) {
		if (!player.addItem(stack) && !stack.isEmpty()) player.drop(stack, false);
	}
	/** Living MobForge mobs with this tag (mob_cast and mob_phase act on all of them). */
	private static List<MobForgeHandle> tagged(ActiveRun run, String expression) {
		ScriptEntityHandle handle = run.handles.get(ScriptCondition.reference(expression));
		if (handle instanceof TagGroup group) return group.livingMobForge();
		MobForgeHandle mob = handle != null && handle.isAlive() ? asCaster(handle) : null;
		return mob == null ? List.of() : List.of(mob);
	}

	/** Any living tagged entity can cast abilities and hold a phase, registered MobForge mob or not. */
	static MobForgeHandle asCaster(ScriptEntityHandle handle) {
		if (handle instanceof MobForgeHandle mob) return mob;
		Entity entity = handle.world().getEntity(handle.uuid());
		return entity instanceof net.minecraft.world.entity.Mob ? ekuzo.crazyworldprogression.api.mobforge.MobAbilities.handle(entity) : null;
	}

	/** Adds the script tag to a spawned mob (used by kills()) and to the tag's group (dead, health_percent, phase). */
	private static void tagSpawned(ActiveRun run, ScriptEntityHandle handle, String tag) {
		if (handle == null || tag == null || tag.isEmpty()) return;
		Entity entity = run.level.getEntity(handle.uuid());
		if (entity != null) entity.addTag(tag);
		ScriptEntityHandle existing = run.handles.get(tag);
		TagGroup group = existing instanceof TagGroup current ? current : new TagGroup();
		group.add(handle);
		run.handles.put(tag, group);
	}

	private void spawn(ActiveRun run, MobScript.SpawnStep step) {
		if (MobForge.TEMPLATES.get(step.template()).isEmpty()) throw new IllegalStateException("template disappeared after reload: " + step.template());
		ThreadLocalRandom random = ThreadLocalRandom.current();
		for (int i = 0; i < step.count(); i++) {
			double x = step.location().x() + spread(random, step.offset().x());
			double y = step.location().y() + spread(random, step.offset().y());
			double z = step.location().z() + spread(random, step.offset().z());
			if (run.groundSpawns) {
				Vec3 grounded = grounded(run, x, y, z);
				x = grounded.x; y = grounded.y; z = grounded.z;
			}
			ScriptEntityHandle handle = EntitySpawnService.spawn(Identifier.fromNamespaceAndPath(CrazyWorldProgression.MOD_ID, step.template()),
					new SpawnContext(run.level, new Vec3(x, y, z), 0, 0, run.encounterId, run.pocketInstanceId, run.id, Map.of()));
			Entity entity = run.level.getEntity(handle.uuid());
			MobForgeEntityData.setScript(entity, run.script.id(), run.id.toString());
			if (step.aiOverride() != null) MobForgeEntityData.setAi(entity, step.aiOverride());
			tagSpawned(run, handle, step.tag());
		}
	}

	private void spawnMobs(ActiveRun run, MobScript.SpawnMobsStep step) {
		ThreadLocalRandom random = ThreadLocalRandom.current();
		MobScript.AreaStep area = step.area().isEmpty() ? null : run.areas.get(step.area());
		if (!step.area().isEmpty() && area == null) throw new IllegalArgumentException("Unknown area " + step.area());
		int count = step.count();
		if (area != null && step.perPlayer() > 0) {
			long players = run.level.players().stream().filter(player -> !player.isSpectator() && area.contains(player.position())).count();
			count += step.perPlayer() * (int) Math.max(0, players - 1);
		}
		if (step.maxCount() > 0) count = Math.min(count, Math.max(step.count(), step.maxCount()));
		if (step.cap() > 0) {
			long players = area != null
					? run.level.players().stream().filter(player -> !player.isSpectator() && area.contains(player.position())).count()
					: run.level.players().size();
			int limit = step.cap() + step.capPerPlayer() * (int) Math.max(0, players - step.capAfter());
			if (step.capMax() > 0) limit = Math.min(limit, step.capMax());
			ScriptEntityHandle tagged = run.handles.get(step.tag());
			int living = tagged instanceof TagGroup group ? group.living().size() : tagged != null && tagged.isAlive() ? 1 : 0;
			count = Math.min(count, Math.max(0, limit - living));
		}
		for (int i = 0; i < count; i++) {
			Vec3 position = new Vec3(step.location().x() + spread(random, step.offset().x()),
					step.location().y() + spread(random, step.offset().y()),
					step.location().z() + spread(random, step.offset().z()));
			if (run.groundSpawns) position = grounded(run, position.x, position.y, position.z);
			ScriptEntityHandle handle = EntitySpawnService.spawn(step.mobId(), new SpawnContext(run.level,
					position, 0, 0, run.encounterId, run.pocketInstanceId, run.id, Map.of()));
			Entity entity = run.level.getEntity(handle.uuid());
			if (entity != null) MobForgeEntityData.setScript(entity, run.script.id(), run.id.toString());
			if (entity instanceof net.minecraft.world.entity.Mob mob) {
				mob.setPersistenceRequired();
				boost(mob, net.minecraft.world.entity.ai.attributes.Attributes.MAX_HEALTH, step.health());
				boost(mob, net.minecraft.world.entity.ai.attributes.Attributes.ATTACK_DAMAGE, step.damage());
				mob.setHealth(mob.getMaxHealth());
				if (step.fireproof()) mob.addEffect(new MobEffectInstance(net.minecraft.world.effect.MobEffects.FIRE_RESISTANCE, -1, 0, false, false));
				if (area != null) bound.put(mob.getUUID(), new Bound(run.level, area, run.id));
			}
			tagSpawned(run, handle, step.tag());
		}
	}

	private static void boost(net.minecraft.world.entity.Mob mob,
	                          net.minecraft.core.Holder<net.minecraft.world.entity.ai.attributes.Attribute> attribute, double factor) {
		var instance = mob.getAttribute(attribute);
		if (instance == null || factor == 1) return;
		instance.addPermanentModifier(new net.minecraft.world.entity.ai.attributes.AttributeModifier(
				Identifier.fromNamespaceAndPath(CrazyWorldProgression.MOD_ID, "script_boost"), factor - 1,
				net.minecraft.world.entity.ai.attributes.AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL));
	}

	private static double spread(ThreadLocalRandom random, double offset) { return offset == 0 ? 0 : random.nextDouble(-offset, offset); }

	private static Vec3 grounded(ActiveRun run, double x, double y, double z) {
		Vec3 nearby = findGround(run.level, x, y, z);
		if (nearby != null) return nearby;
		Vec3 fallback = run.anchors.get("pocket_spawn");
		if (fallback != null) {
			Vec3 safe = findGround(run.level, fallback.x, fallback.y, fallback.z);
			if (safe != null) return safe;
		}
		throw new IllegalStateException("No safe floor near pocket mob spawn " + x + ", " + y + ", " + z);
	}

	private static Vec3 findGround(ServerLevel level, double x, double y, double z) {
		int minY = level.getMinY() + 1;
		int maxY = level.getMinY() + level.getLogicalHeight() - 2;
		int wantedY = Math.max(minY, Math.min(maxY, (int) Math.floor(y)));
		int blockX = (int) Math.floor(x), blockZ = (int) Math.floor(z);
		Vec3 nearest = null;
		long bestDistance = Long.MAX_VALUE;
		for (int radius = 0; radius <= 2; radius++) {
			for (int dx = -radius; dx <= radius; dx++) for (int dz = -radius; dz <= radius; dz++) {
				if (Math.max(Math.abs(dx), Math.abs(dz)) != radius) continue;
				for (int feetY = minY; feetY <= Math.min(maxY, wantedY + 24); feetY++) {
					BlockPos feet = new BlockPos(blockX + dx, feetY, blockZ + dz);
					if (!supported(level, feet)) continue;
					long vertical = (long) feetY - wantedY;
					long distance = 4 * vertical * vertical + dx * dx + dz * dz;
					if (distance < bestDistance) {
						bestDistance = distance;
						nearest = new Vec3(feet.getX() + 0.5, feetY, feet.getZ() + 0.5);
					}
				}
			}
		}
		return nearest;
	}

	private static boolean supported(ServerLevel level, BlockPos feet) {
		return level.getBlockState(feet).isAir() && level.getBlockState(feet.above()).isAir()
				&& level.getBlockState(feet.below()).isFaceSturdy(level, feet.below(), Direction.UP);
	}

	private static final class ActiveRun {
		private final UUID id;
		private final MobScript script;
		private final ServerLevel level;
		private final Map<String, Vec3> anchors;
		private final UUID encounterId;
		private final UUID pocketInstanceId;
		private final boolean groundSpawns;
		private final Map<String, ScriptEntityHandle> handles = new HashMap<>();
		private final MobScriptFlow flow;
		/** Shared with the runs this run started with run_script (and with the run that started this one). */
		private final Map<String, Long> variables;
		private final Map<String, Set<UUID>> playerVariables;
		/** How far the script was moved from where it was written; run_script moves its scripts the same way. */
		private final BlockPos delta;
		/** A run started with run_script(wait=true) that this run waits for. */
		private UUID awaiting;
		/** boat(...): each rider's vehicle, and the riders who are put back on when they get off. */
		private final Map<UUID, UUID> vehicles = new LinkedHashMap<>();
		private final Set<UUID> lockedRiders = new HashSet<>();
		private final Map<String, ScriptCondition.Box> boxes = new HashMap<>();
		private final Map<String, Set<UUID>> boxPlayers = new HashMap<>();
		private final Map<String, Boolean> boxOccupied = new HashMap<>();
		private final Map<String, Long> boxTriggers = new HashMap<>();
		private final Map<String, BlockPos> redstone = new HashMap<>();
		private final Map<String, Long> kills = new HashMap<>();
		private final Map<Identifier, Long> portalUses = new HashMap<>();
		private final Map<Integer, Integer> loopCounts = new HashMap<>();
		private final Map<Integer, Watch> watches = new HashMap<>();
		private final Map<String, MobScript.AreaStep> areas = new LinkedHashMap<>();
		/** Per area: players on its list who are outside, and the tick they left. */
		private final Map<String, Map<UUID, Long>> areaLeft = new HashMap<>();
		private final Map<String, MobScript.AuraStep> auras = new LinkedHashMap<>();
		private final Map<String, Charger> chargers = new LinkedHashMap<>();
		private final Map<String, MobScript.Delivery> deliveries = new LinkedHashMap<>();
		/** Per stack ID, each player's stacks. */
		private final Map<String, Map<UUID, Integer>> stacks = new HashMap<>();
		private final Map<UUID, Charge> charged = new HashMap<>();
		/** Per stack ID, the effect that shows the stacks (to take it off again). */
		private final Map<String, Identifier> stackEffects = new HashMap<>();
		private long startClock = -1;
		private int step;
		private MobScript.EncounterEndStep resumeFrom;
		private int encountersCompleted;
		private boolean suppressRewards;
		private long wakeTick;
		private long waitStartedAt = -1;
		private long buildingClearIndex;
		private long buildingPlaceIndex;
		/** Python-style scripts: the running program, the command it repeats next tick, and this tick's checks. */
		private ScriptRun vm;
		private MobScript.Step retry;
		private int retryKey;
		private ScriptCondition.Context vmContext;
		/** The player whose dialog started this run (call: in a dialog option), or null. */
		private UUID speaker;
		private ActiveRun(UUID id, MobScript script, ServerLevel level, Map<String, Vec3> anchors,
		                  UUID encounterId, UUID pocketInstanceId, boolean groundSpawns, BlockPos delta,
		                  Map<String, Long> variables, Map<String, Set<UUID>> playerVariables) {
			this.id = id; this.script = script; this.level = level; this.anchors = anchors; this.encounterId = encounterId;
			this.pocketInstanceId = pocketInstanceId; this.groundSpawns = groundSpawns; this.delta = delta;
			this.variables = variables == null ? new HashMap<>() : variables;
			this.playerVariables = playerVariables == null ? new HashMap<>() : playerVariables;
			this.flow = MobScriptFlow.compile(script.steps());
		}
		private ScriptCondition.Context context(long clock, java.util.function.Predicate<String> running) {
			if (startClock < 0) startClock = clock;
			return new ScriptCondition.Context(level, variables, boxes, redstone, kills, portalUses, boxTriggers, areas,
					clock - startClock, list -> {
						Set<UUID> players = playerVariables.get(list);
						return players == null ? 0L : players.size();
					}, running, list -> {
						Set<UUID> players = playerVariables.get(list);
						if (players == null) return 0L;
						long standing = 0;
						for (UUID id : players) {
							var player = level.getServer().getPlayerList().getPlayer(id);
							if (player != null && player.level() == level && player.isAlive() && !player.isSpectator()) standing++;
						}
						return standing;
					});
		}
		private void clearState() {
			areas.clear(); areaLeft.clear(); auras.clear();
			chargers.clear(); deliveries.clear(); stacks.clear(); charged.clear();
			variables.clear(); playerVariables.clear(); boxes.clear(); boxPlayers.clear();
			boxOccupied.clear(); boxTriggers.clear(); kills.clear(); portalUses.clear(); watches.clear();
		}
	}
}
