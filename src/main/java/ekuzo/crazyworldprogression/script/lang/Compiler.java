package ekuzo.crazyworldprogression.script.lang;

import ekuzo.crazyworldprogression.script.lang.Ast.*;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static ekuzo.crazyworldprogression.script.lang.Code.*;

/** Compiles the syntax tree to bytecode. Function locals are found statically, as in Python. */
final class Compiler {
	private final String name;
	private final boolean function;
	private final Set<String> globals;
	private final List<String> locals = new ArrayList<>();
	private final Map<String, Integer> localIndex = new HashMap<>();
	private final List<Integer> code = new ArrayList<>();
	private final List<Integer> lines = new ArrayList<>();
	private final List<Object> constants = new ArrayList<>();
	private final List<String> names = new ArrayList<>();
	private final List<CallShape> calls = new ArrayList<>();
	private final Deque<Loop> loops = new ArrayDeque<>();
	private int loopSlots;
	private int line;

	private record Loop(boolean hasIterator, List<Integer> breaks, List<Integer> continues) { }

	private Compiler(String name, boolean function, Set<String> globals) {
		this.name = name;
		this.function = function;
		this.globals = globals;
	}

	static Code module(ScriptModule module) {
		Compiler compiler = new Compiler(module.id().isEmpty() ? "<script>" : module.id(), false, Set.of());
		compiler.line = module.body().isEmpty() ? 1 : module.body().get(0).line();
		compiler.block(module.body());
		compiler.emit(CONST, compiler.constant(null));
		compiler.emit(RETURN, 0);
		return compiler.finish(0, compiler.line);
	}

	private static Code function(Def def) {
		Set<String> declaredGlobal = new LinkedHashSet<>();
		Set<String> assigned = new LinkedHashSet<>();
		collect(def.body(), declaredGlobal, assigned);
		Compiler compiler = new Compiler(def.name(), true, declaredGlobal);
		for (String param : def.params()) {
			if (declaredGlobal.contains(param)) throw new ScriptError(def.line(), param + " is a parameter and global");
			compiler.local(param);
		}
		for (String name : assigned) if (!declaredGlobal.contains(name)) compiler.local(name);
		compiler.line = def.line();
		compiler.block(def.body());
		compiler.emit(CONST, compiler.constant(null));
		compiler.emit(RETURN, 0);
		return compiler.finish(def.params().size(), def.line());
	}

	/** Names assigned anywhere in a function body (its locals) and names declared global. */
	private static void collect(List<Stmt> body, Set<String> declaredGlobal, Set<String> assigned) {
		for (Stmt stmt : body) {
			switch (stmt) {
				case Assign assign -> { for (Expr target : assign.targets()) if (target instanceof Name n) assigned.add(n.id()); collectExpr(assign.value(), assigned); }
				case AugAssign aug -> { if (aug.target() instanceof Name n) assigned.add(n.id()); collectExpr(aug.value(), assigned); }
				case For loop -> { assigned.addAll(loop.targets()); collectExpr(loop.iterable(), assigned); collect(loop.body(), declaredGlobal, assigned); }
				case If test -> { collectExpr(test.condition(), assigned); collect(test.body(), declaredGlobal, assigned); collect(test.otherwise(), declaredGlobal, assigned); }
				case While loop -> { collectExpr(loop.condition(), assigned); collect(loop.body(), declaredGlobal, assigned); }
				case Global global -> declaredGlobal.addAll(global.names());
				case ExprStmt expr -> collectExpr(expr.expr(), assigned);
				case Return ret -> { if (ret.value() != null) collectExpr(ret.value(), assigned); }
				default -> { }
			}
		}
	}

	/** Comprehension variables are locals of the function they appear in. */
	private static void collectExpr(Expr expr, Set<String> assigned) {
		switch (expr) {
			case ListComp comp -> { assigned.addAll(comp.targets()); collectExpr(comp.element(), assigned); collectExpr(comp.iterable(), assigned); if (comp.condition() != null) collectExpr(comp.condition(), assigned); }
			case Binary b -> { collectExpr(b.left(), assigned); collectExpr(b.right(), assigned); }
			case Unary u -> collectExpr(u.operand(), assigned);
			case Not n -> collectExpr(n.operand(), assigned);
			case BoolOp b -> b.values().forEach(v -> collectExpr(v, assigned));
			case Compare c -> { collectExpr(c.left(), assigned); c.rights().forEach(v -> collectExpr(v, assigned)); }
			case Call c -> { collectExpr(c.function(), assigned); c.args().forEach(v -> collectExpr(v, assigned)); c.keywordValues().forEach(v -> collectExpr(v, assigned)); }
			case Index i -> { collectExpr(i.target(), assigned); collectExpr(i.index(), assigned); }
			case Attr a -> collectExpr(a.target(), assigned);
			case ListLit l -> l.items().forEach(v -> collectExpr(v, assigned));
			case DictLit d -> { d.keys().forEach(v -> collectExpr(v, assigned)); d.values().forEach(v -> collectExpr(v, assigned)); }
			case IfExpr i -> { collectExpr(i.condition(), assigned); collectExpr(i.then(), assigned); collectExpr(i.otherwise(), assigned); }
			default -> { }
		}
	}

	private Code finish(int params, int firstLine) {
		int[] codeArray = code.stream().mapToInt(Integer::intValue).toArray();
		int[] lineArray = lines.stream().mapToInt(Integer::intValue).toArray();
		return new Code(name, codeArray, lineArray, constants.toArray(), names.toArray(String[]::new),
				locals.toArray(String[]::new), params, calls.toArray(CallShape[]::new), loopSlots, firstLine);
	}

	// ---- statements ----

	private void block(List<Stmt> body) { for (Stmt stmt : body) statement(stmt); }

	private void statement(Stmt stmt) {
		line = stmt.line();
		switch (stmt) {
			case ExprStmt expr -> { expression(expr.expr()); emit(POP, 0); }
			case Assign assign -> {
				expression(assign.value());
				if (assign.targets().size() == 1) store(assign.targets().get(0));
				else {
					emit(UNPACK, assign.targets().size());
					for (Expr target : assign.targets()) store(target);
				}
			}
			case AugAssign aug -> {
				if (aug.target() instanceof Index)
					throw new ScriptError(aug.line(), "Write x[i] = x[i] " + aug.op() + " value; " + aug.op() + "= on a list or dict item is not supported");
				expression(aug.target());
				expression(aug.value());
				emit(BINARY, indexOf(BINARY_OPS, aug.op()));
				store(aug.target());
			}
			case If test -> {
				expression(test.condition());
				int toElse = emitJump(JUMP_IF_FALSE);
				block(test.body());
				if (test.otherwise().isEmpty()) patch(toElse, here());
				else {
					int toEnd = emitJump(JUMP);
					patch(toElse, here());
					block(test.otherwise());
					patch(toEnd, here());
				}
			}
			case While loop -> whileLoop(loop);
			case For loop -> forLoop(loop);
			case Def def -> {
				for (Expr decorator : def.decorators()) expression(decorator);
				for (Expr value : def.defaults()) expression(value);
				Code body = function(def);
				line = def.line();
				emit(CONST, constant(body));
				emit(MAKE_FUNCTION, def.defaults().size());
				for (int i = 0; i < def.decorators().size(); i++) emit(CALL, callShape(1, new String[0]));
				storeName(def.name());
			}
			case Return ret -> {
				if (ret.value() == null) emit(CONST, constant(null)); else expression(ret.value());
				emit(RETURN, 0);
			}
			case Break brk -> {
				Loop loop = loops.peek();
				if (loop.hasIterator) emit(POP, 0);
				loop.breaks.add(emitJump(JUMP));
			}
			case Continue cont -> loops.peek().continues.add(emitJump(JUMP));
			case Pass pass -> { }
			case Global global -> {
				if (!function) throw new ScriptError(global.line(), "global is only needed inside a function");
			}
		}
	}

	private void whileLoop(While loop) {
		boolean legacy = loop.maxIterations() != null;
		int slot = -1;
		if (legacy) {
			slot = loopSlots++;
			expression(loop.maxIterations());
			emit(LOOP_INIT, slot);
		}
		int top = here();
		expression(loop.condition());
		int toEnd = emitJump(JUMP_IF_FALSE);
		if (legacy) emit(LOOP_COUNT, slot);
		Loop context = new Loop(false, new ArrayList<>(), new ArrayList<>());
		loops.push(context);
		block(loop.body());
		loops.pop();
		int next = here();
		if (legacy) emit(LOOP_YIELD, 0);
		emit(JUMP, top);
		int end = here();
		patch(toEnd, end);
		for (int jump : context.breaks) patch(jump, end);
		for (int jump : context.continues) patch(jump, next);
	}

	private void forLoop(For loop) {
		expression(loop.iterable());
		emit(GET_ITER, 0);
		int top = here();
		int toEnd = emitJump(FOR_ITER);
		storeTargets(loop.targets());
		Loop context = new Loop(true, new ArrayList<>(), new ArrayList<>());
		loops.push(context);
		block(loop.body());
		loops.pop();
		emit(JUMP, top);
		int end = here();
		patch(toEnd, end);
		for (int jump : context.breaks) patch(jump, end);
		for (int jump : context.continues) patch(jump, top);
	}

	private void storeTargets(List<String> targets) {
		if (targets.size() == 1) storeName(targets.get(0));
		else {
			emit(UNPACK, targets.size());
			for (String target : targets) storeName(target);
		}
	}

	private void store(Expr target) {
		switch (target) {
			case Name n -> storeName(n.id());
			case Index index -> {
				// value is on the stack: value obj idx -> STORE_INDEX
				expression(index.target());
				expression(index.index());
				emit(STORE_INDEX, 0);
			}
			default -> throw new ScriptError(target.line(), "Cannot assign to this expression");
		}
	}

	private void storeName(String id) {
		Integer slot = localIndex.get(id);
		if (slot != null) emit(STORE_LOCAL, slot);
		else emit(STORE_GLOBAL, name(id));
	}

	// ---- expressions ----

	private void expression(Expr expr) {
		int saved = line;
		line = expr.line() > 0 ? expr.line() : line;
		switch (expr) {
			case Const c -> emit(CONST, constant(c.value()));
			case Name n -> {
				Integer slot = localIndex.get(n.id());
				if (slot != null) emit(LOAD_LOCAL, slot);
				else emit(LOAD_GLOBAL, name(n.id()));
			}
			case Binary b -> { expression(b.left()); expression(b.right()); emit(BINARY, indexOf(BINARY_OPS, b.op())); }
			case Unary u -> { expression(u.operand()); emit(u.op().equals("-") ? NEG : POS, 0); }
			case Not n -> { expression(n.operand()); emit(NOT, 0); }
			case BoolOp b -> {
				List<Integer> jumps = new ArrayList<>();
				for (int i = 0; i < b.values().size(); i++) {
					expression(b.values().get(i));
					if (i < b.values().size() - 1) jumps.add(emitJump(b.and() ? JUMP_IF_FALSE_OR_POP : JUMP_IF_TRUE_OR_POP));
				}
				for (int jump : jumps) patch(jump, here());
			}
			case Compare c -> compare(c);
			case Call c -> {
				expression(c.function());
				for (Expr arg : c.args()) expression(arg);
				for (Expr value : c.keywordValues()) expression(value);
				emit(CALL, callShape(c.args().size(), c.keywords().toArray(String[]::new)));
			}
			case Index i -> { expression(i.target()); expression(i.index()); emit(INDEX, 0); }
			case Attr a -> { expression(a.target()); emit(ATTR, name(a.name())); }
			case ListLit l -> { for (Expr item : l.items()) expression(item); emit(BUILD_LIST, l.items().size()); }
			case DictLit d -> {
				for (int i = 0; i < d.keys().size(); i++) { expression(d.keys().get(i)); expression(d.values().get(i)); }
				emit(BUILD_DICT, d.keys().size());
			}
			case ListComp comp -> {
				// The loop variables get fresh slots that exist only inside the expression, as in Python 3.
				Map<String, Integer> shadowed = new HashMap<>();
				for (String target : comp.targets()) {
					shadowed.put(target, localIndex.get(target));
					local(target);
				}
				emit(BUILD_LIST, 0);
				expression(comp.iterable());
				emit(GET_ITER, 0);
				int top = here();
				int toEnd = emitJump(FOR_ITER);
				storeTargets(comp.targets());
				if (comp.condition() != null) {
					expression(comp.condition());
					int skip = emitJump(JUMP_IF_FALSE);
					expression(comp.element());
					emit(LIST_APPEND, 2);
					patch(skip, here());
				} else {
					expression(comp.element());
					emit(LIST_APPEND, 2);
				}
				emit(JUMP, top);
				patch(toEnd, here());
				for (var entry : shadowed.entrySet()) {
					if (entry.getValue() == null) localIndex.remove(entry.getKey());
					else localIndex.put(entry.getKey(), entry.getValue());
				}
			}
			case IfExpr i -> {
				expression(i.condition());
				int toElse = emitJump(JUMP_IF_FALSE);
				expression(i.then());
				int toEnd = emitJump(JUMP);
				patch(toElse, here());
				expression(i.otherwise());
				patch(toEnd, here());
			}
		}
		line = saved;
	}

	/** {@code a < b < c} evaluates b once and stops at the first false comparison, as in Python. */
	private void compare(Compare c) {
		expression(c.left());
		List<Integer> cleanups = new ArrayList<>();
		for (int i = 0; i < c.ops().size(); i++) {
			expression(c.rights().get(i));
			boolean last = i == c.ops().size() - 1;
			if (!last) {
				emit(DUP, 0);   // a b b
				emit(ROT3, 0);  // b a b
			}
			emit(COMPARE, indexOf(COMPARE_OPS, c.ops().get(i)));
			if (!last) cleanups.add(emitJump(JUMP_IF_FALSE_OR_POP));
		}
		if (!cleanups.isEmpty()) {
			int toEnd = emitJump(JUMP);
			int cleanup = here();
			for (int jump : cleanups) patch(jump, cleanup);
			emit(ROT2, 0); // b False -> False b
			emit(POP, 0);
			patch(toEnd, here());
		}
	}

	// ---- emit helpers ----

	private void local(String id) {
		// A parameter the body assigns to keeps its slot (it would otherwise get a second, empty one).
		if (localIndex.containsKey(id)) return;
		localIndex.put(id, locals.size());
		locals.add(id);
	}

	private int here() { return code.size() / 2; }

	private void emit(int op, int arg) {
		code.add(op);
		code.add(arg);
		lines.add(line);
	}

	private int emitJump(int op) {
		emit(op, -1);
		return here() - 1;
	}

	private void patch(int instruction, int target) { code.set(instruction * 2 + 1, target); }

	private int constant(Object value) {
		for (int i = 0; i < constants.size(); i++) {
			Object existing = constants.get(i);
			if (existing == value || value != null && !(value instanceof Code) && value.equals(existing)
					&& existing.getClass() == value.getClass()) return i;
		}
		constants.add(value);
		return constants.size() - 1;
	}

	private int name(String id) {
		int index = names.indexOf(id);
		if (index >= 0) return index;
		names.add(id);
		return names.size() - 1;
	}

	private int callShape(int positional, String[] keywords) {
		for (int i = 0; i < calls.size(); i++) {
			CallShape shape = calls.get(i);
			if (shape.positional() == positional && Arrays.equals(shape.keywords(), keywords)) return i;
		}
		calls.add(new CallShape(positional, keywords));
		return calls.size() - 1;
	}

	private static int indexOf(String[] options, String value) {
		for (int i = 0; i < options.length; i++) if (options[i].equals(value)) return i;
		throw new IllegalStateException("Unknown operator " + value);
	}
}
