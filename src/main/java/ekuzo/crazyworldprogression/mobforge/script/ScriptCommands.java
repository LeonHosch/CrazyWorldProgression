package ekuzo.crazyworldprogression.mobforge.script;

import ekuzo.crazyworldprogression.script.lang.Arguments;
import ekuzo.crazyworldprogression.script.lang.Ast;
import ekuzo.crazyworldprogression.script.lang.Builtins;
import ekuzo.crazyworldprogression.script.lang.Program;
import ekuzo.crazyworldprogression.script.lang.ScriptError;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The game functions Python-style scripts can call: every MobForge command (mob_spawn, wait, message, ...), the
 * checks known from conditions (kills, dead, players_in, ...) and log. Also checks a program on load: unknown
 * function names and commands whose inputs are all written out are reported with their line.
 */
public final class ScriptCommands {
	/** MobForge commands, including older names that still load. */
	public static final Set<String> COMMANDS = Set.of("mob_spawn", "spawn", "spawn_mobs", "spawn_entity", "wait",
			"wait_until", "mob_cast", "mob_phase", "set_phase", "trigger", "reward_currency", "reward_item", "reward_loot",
			"loot", "skill_xp", "achievement", "variable", "event", "eventbox", "event_box", "mob_hide", "redstone_sensor",
			"portal", "portal_location", "building", "particles", "explosion", "distances", "sound", "sound_stop", "effect",
			"finish_instance", "encounter_start", "wipe", "encounter_end", "area", "replace_blocks", "aura", "message",
			"mob_despawn", "players", "teleport", "set_block", "kill", "boat", "run_script", "revive_point", "shuffle",
			"sequence", "stop_script");
	/** Checks that return a value: numbers for counts, True/False for states, text for phase(). */
	public static final Set<String> CHECKS = Set.of("kills", "portal_used", "players_in", "platform_active",
			"box_triggers", "powered", "var", "dead", "health_percent", "phase", "blocks", "elapsed", "alive", "count",
			"standing", "running");
	/** log(...) writes to the server log; origin() is where the run was started (the player for commands and dialogs). */
	public static final Set<String> OTHER = Set.of("log", "origin");
	/**
	 * Functions other parts of CWP add through {@link ScriptNatives}: NPCs, quests, reputation, server stats and
	 * exceptions to block protection.
	 */
	public static final Set<String> GAME = Set.of("npc_spawn", "npc_mode", "npc_set", "npc_despawn", "npc_downed",
			"npc_arrived", "npc_pos", "quest_progress", "quest_players", "quest_start", "quest_set_step", "quest_fail", "quest_step",
			"quest_active", "quest_done", "quest_complete", "quest_deliver", "skill", "has_advancement", "has_achievement", "stat",
			"set_stat", "reputation", "add_reputation", "allow_break", "allow_place", "deny_break", "deny_place", "play_effect");
	/** The input a command's single input without a name stands for, as in wait("2s") or message("Hallo"). */
	private static final Map<String, String> FIRST_INPUT = Map.ofEntries(
			Map.entry("wait", "duration"), Map.entry("message", "text"), Map.entry("mob_despawn", "mob"),
			Map.entry("run_script", "script"), Map.entry("stop_script", "script"), Map.entry("sound", "sound_id"),
			Map.entry("sound_stop", "sound_id"), Map.entry("trigger", "event"), Map.entry("wipe", ""),
			Map.entry("area", "name"), Map.entry("eventbox", "name"), Map.entry("event_box", "name"),
			Map.entry("kill", "player"), Map.entry("set_block", "block"));

	private ScriptCommands() { }

	/** The input a command takes without its name ({@code wait("2s")}), or "" when it has none. */
	public static String firstInput(String name) { return FIRST_INPUT.getOrDefault(name, ""); }

	public static boolean isCommand(String name) { return COMMANDS.contains(name); }
	public static boolean isCheck(String name) { return CHECKS.contains(name); }

	/** Every name a script can call besides its own functions, for editor completion. */
	public static Set<String> callable() {
		Set<String> names = new HashSet<>(COMMANDS);
		names.addAll(CHECKS);
		names.addAll(OTHER);
		names.addAll(GAME);
		names.addAll(Builtins.names());
		return names;
	}

	/** The command's inputs by name, in the form the step reader expects. */
	public static Map<String, Object> inputs(String name, Arguments args) {
		Map<String, Object> inputs = new LinkedHashMap<>();
		if (args.size() > 1 || args.size() == 1 && FIRST_INPUT.getOrDefault(name, "").isEmpty())
			throw args.error("needs named inputs, for example " + example(name));
		if (args.size() == 1) {
			String key = FIRST_INPUT.get(name);
			if (args.has(key)) throw args.error("input " + key + " is given twice");
			inputs.put(key, plain(args.positional().get(0)));
		}
		args.named().forEach((key, value) -> inputs.put(key, plain(value)));
		inputs.values().removeIf(java.util.Objects::isNull);
		return inputs;
	}

	private static String example(String name) {
		return switch (name) {
			case "mob_spawn" -> "mob_spawn(template=\"raid_zombie\", location=pos(0, 64, 0), count=3)";
			default -> name + "(name=value)";
		};
	}

	/** Script values as plain maps, lists, numbers and text (dict keys become text). */
	static Object plain(Object value) {
		if (value instanceof Map<?, ?> map) {
			Map<String, Object> out = new LinkedHashMap<>();
			map.forEach((key, item) -> out.put(String.valueOf(key), plain(item)));
			return out;
		}
		if (value instanceof List<?> list) {
			List<Object> out = new ArrayList<>();
			for (Object item : list) out.add(plain(item));
			return out;
		}
		return value;
	}

	/** The step reader's message without its doubled command prefix. */
	static String clean(String name, String message) {
		if (message == null) return name + "() has an invalid input";
		return message.replace(name + "." + name + ".", name + "() ").replace(name + "." + name, name + "()")
				.replace(name + ".", name + "() ");
	}

	// ---- load-time check ----

	private static final Object NOT_CONSTANT = new Object();

	/**
	 * Fails with the line of the first call to an unknown name, or of the first command whose written-out inputs are
	 * invalid.
	 */
	/**
	 * A command written out in full in the source, as the step it runs. {@code wholeLine} is true when the call is a
	 * statement of its own (it can then be rewritten in place, for example by the workshop helpers).
	 */
	public record Placed(MobScript.Step step, int line, boolean wholeLine) { }

	public static List<Placed> check(Program program, MobScriptYaml reader) {
		Set<String> bound = new HashSet<>();
		List<Ast.Call> calls = new ArrayList<>();
		Set<Ast.Call> statements = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
		collect(program.module().body(), bound, calls, statements);
		List<Placed> placed = new ArrayList<>();
		for (Ast.Call call : calls) {
			if (!(call.function() instanceof Ast.Name name)) continue;
			String id = name.id();
			if (!bound.contains(id)) checkEffect(call, id);
			if (bound.contains(id) || CHECKS.contains(id) || OTHER.contains(id) || GAME.contains(id)
					|| Builtins.names().contains(id)) continue;
			if (!COMMANDS.contains(id)) throw new ScriptError(call.line(), "unknown command " + id);
			List<Object> positional = new ArrayList<>();
			Map<String, Object> named = new LinkedHashMap<>();
			boolean constant = true;
			for (Ast.Expr arg : call.args()) {
				Object value = constant(arg);
				if (value == NOT_CONSTANT) constant = false; else positional.add(value);
			}
			for (int i = 0; i < call.keywords().size(); i++) {
				Object value = constant(call.keywordValues().get(i));
				if (value == NOT_CONSTANT) constant = false; else named.put(call.keywords().get(i), value);
			}
			Arguments args = new Arguments(id, positional, named, call.line());
			if (call.args().size() > 1 || call.args().size() == 1 && FIRST_INPUT.getOrDefault(id, "").isEmpty())
				throw args.error("needs named inputs, for example " + example(id));
			if (!constant) continue;
			try {
				placed.add(new Placed(reader.command(id, inputs(id, args)), call.line(), statements.contains(call)));
			} catch (IllegalArgumentException exception) {
				throw new ScriptError(call.line(), clean(id, exception.getMessage()));
			}
		}
		return placed;
	}

	/** Effect ids written out in npc_spawn/npc_despawn (effect=) and play_effect must exist. */
	private static void checkEffect(Ast.Call call, String id) {
		Ast.Expr effect = null;
		if (id.equals("play_effect") && !call.args().isEmpty()) effect = call.args().getFirst();
		if (id.equals("npc_spawn") || id.equals("npc_despawn") || id.equals("play_effect"))
			for (int i = 0; i < call.keywords().size(); i++)
				if (call.keywords().get(i).equals("effect")) effect = call.keywordValues().get(i);
		if (effect == null) return;
		Object value = constant(effect);
		if (value == NOT_CONSTANT) return;
		try {
			ekuzo.crazyworldprogression.api.effects.VisualEffects.check(value);
		} catch (IllegalArgumentException exception) {
			throw new ScriptError(call.line(), id + "() " + exception.getMessage());
		}
	}

	/** A value written out in full (numbers, text, lists, dicts, pos(...)), else NOT_CONSTANT. */
	private static Object constant(Ast.Expr expr) {
		if (expr instanceof Ast.Const constant) return constant.value();
		if (expr instanceof Ast.ListLit list) {
			List<Object> out = new ArrayList<>();
			for (Ast.Expr item : list.items()) {
				Object value = constant(item);
				if (value == NOT_CONSTANT) return NOT_CONSTANT;
				out.add(value);
			}
			return out;
		}
		if (expr instanceof Ast.DictLit dict) {
			Map<String, Object> out = new LinkedHashMap<>();
			for (int i = 0; i < dict.keys().size(); i++) {
				Object key = constant(dict.keys().get(i)), value = constant(dict.values().get(i));
				if (key == NOT_CONSTANT || value == NOT_CONSTANT) return NOT_CONSTANT;
				out.put(String.valueOf(key), value);
			}
			return out;
		}
		if (expr instanceof Ast.Call call && call.function() instanceof Ast.Name name && name.id().equals("pos")
				&& call.args().size() == 3 && call.keywords().isEmpty()) {
			Map<String, Object> out = new LinkedHashMap<>();
			String[] axes = {"x", "y", "z"};
			for (int i = 0; i < 3; i++) {
				Object value = constant(call.args().get(i));
				if (!(value instanceof Number)) return NOT_CONSTANT;
				out.put(axes[i], value);
			}
			return out;
		}
		return NOT_CONSTANT;
	}

	/** Names a script binds anywhere (functions, variables, parameters, loop variables) and every call in it. */
	private static void collect(List<Ast.Stmt> body, Set<String> bound, List<Ast.Call> calls, Set<Ast.Call> statements) {
		for (Ast.Stmt stmt : body) {
			switch (stmt) {
				case Ast.ExprStmt s -> {
					if (s.expr() instanceof Ast.Call call) statements.add(call);
					expr(s.expr(), bound, calls);
				}
				case Ast.Assign s -> {
					for (Ast.Expr target : s.targets()) { if (target instanceof Ast.Name n) bound.add(n.id()); else expr(target, bound, calls); }
					expr(s.value(), bound, calls);
				}
				case Ast.AugAssign s -> { if (s.target() instanceof Ast.Name n) bound.add(n.id()); expr(s.value(), bound, calls); }
				case Ast.If s -> { expr(s.condition(), bound, calls); collect(s.body(), bound, calls, statements); collect(s.otherwise(), bound, calls, statements); }
				case Ast.While s -> { expr(s.condition(), bound, calls); if (s.maxIterations() != null) expr(s.maxIterations(), bound, calls); collect(s.body(), bound, calls, statements); }
				case Ast.For s -> { bound.addAll(s.targets()); expr(s.iterable(), bound, calls); collect(s.body(), bound, calls, statements); }
				case Ast.Def s -> {
					bound.add(s.name());
					bound.addAll(s.params());
					s.defaults().forEach(e -> expr(e, bound, calls));
					s.decorators().forEach(e -> expr(e, bound, calls));
					collect(s.body(), bound, calls, statements);
				}
				case Ast.Return s -> { if (s.value() != null) expr(s.value(), bound, calls); }
				default -> { }
			}
		}
	}

	private static void expr(Ast.Expr expr, Set<String> bound, List<Ast.Call> calls) {
		switch (expr) {
			case Ast.Call c -> {
				calls.add(c);
				expr(c.function(), bound, calls);
				c.args().forEach(e -> expr(e, bound, calls));
				c.keywordValues().forEach(e -> expr(e, bound, calls));
			}
			case Ast.Binary b -> { expr(b.left(), bound, calls); expr(b.right(), bound, calls); }
			case Ast.Unary u -> expr(u.operand(), bound, calls);
			case Ast.Not n -> expr(n.operand(), bound, calls);
			case Ast.BoolOp b -> b.values().forEach(e -> expr(e, bound, calls));
			case Ast.Compare c -> { expr(c.left(), bound, calls); c.rights().forEach(e -> expr(e, bound, calls)); }
			case Ast.Index i -> { expr(i.target(), bound, calls); expr(i.index(), bound, calls); }
			case Ast.Attr a -> expr(a.target(), bound, calls);
			case Ast.ListLit l -> l.items().forEach(e -> expr(e, bound, calls));
			case Ast.DictLit d -> { d.keys().forEach(e -> expr(e, bound, calls)); d.values().forEach(e -> expr(e, bound, calls)); }
			case Ast.ListComp c -> { bound.addAll(c.targets()); expr(c.element(), bound, calls); expr(c.iterable(), bound, calls); if (c.condition() != null) expr(c.condition(), bound, calls); }
			case Ast.IfExpr i -> { expr(i.condition(), bound, calls); expr(i.then(), bound, calls); expr(i.otherwise(), bound, calls); }
			default -> { }
		}
	}
}
