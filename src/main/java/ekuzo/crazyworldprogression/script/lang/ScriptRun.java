package ekuzo.crazyworldprogression.script.lang;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static ekuzo.crazyworldprogression.script.lang.Code.*;

/**
 * One execution of script code: a stack of frames that can stop after any instruction and continue later. The host
 * calls {@link #resume(int)} once per server tick with an instruction budget; the run continues until it finishes,
 * spends its budget, yields for the tick (older {@code while ..., max_iterations=} loops), or a native function
 * suspends it (for example {@code wait}).
 */
public final class ScriptRun {
	public static final int MAX_DEPTH = 64;

	public enum Status { READY, RUNNING, YIELDED, SUSPENDED, FINISHED, FAILED, CANCELED }

	private final ScriptInstance instance;
	private final ArrayList<Frame> frames = new ArrayList<>();
	private Status status = Status.READY;
	private Object suspendReason;
	private boolean suspendRequested;
	private boolean resumeValuePending;
	private Object resumeValue;
	private Object result;
	private ScriptError error;
	private long executed;
	private Object host;

	private static final class Frame {
		final Code code;
		final Object[] locals;
		Object[] stack = new Object[16];
		int sp;
		int pc;
		final long[] loopCount;
		final long[] loopMax;

		Frame(Code code) {
			this.code = code;
			this.locals = new Object[code.localNames().length];
			this.loopCount = new long[code.loopSlots()];
			this.loopMax = new long[code.loopSlots()];
		}

		void push(Object value) {
			if (sp == stack.length) stack = java.util.Arrays.copyOf(stack, sp * 2);
			stack[sp++] = value;
		}

		Object pop() {
			Object value = stack[--sp];
			stack[sp] = null;
			return value;
		}

		Object peek() { return stack[sp - 1]; }
	}

	private ScriptRun(ScriptInstance instance) { this.instance = instance; }

	static ScriptRun module(ScriptInstance instance) {
		ScriptRun run = new ScriptRun(instance);
		run.frames.add(new Frame(instance.program().code()));
		return run;
	}

	static ScriptRun function(ScriptInstance instance, ScriptFunction function, List<Object> args, Map<String, Object> named) {
		ScriptRun run = new ScriptRun(instance);
		try {
			run.frames.add(run.bind(function, args, named));
		} catch (ScriptError e) {
			run.fail(e.line() > 0 ? e : new ScriptError(function.line(), e.reason()));
		}
		return run;
	}

	public ScriptInstance instance() { return instance; }
	public Status status() { return status; }
	public boolean done() { return status == Status.FINISHED || status == Status.FAILED || status == Status.CANCELED; }
	/** What a native passed to {@link #suspend(Object)}, while the run is suspended. */
	public Object suspendReason() { return suspendReason; }
	/** The return value of a finished function run (None for a module run). */
	public Object result() { return result; }
	public ScriptError error() { return error; }
	/** Instructions executed so far. */
	public long executed() { return executed; }
	/** The current source line (0 when finished). */
	public int line() {
		if (frames.isEmpty()) return 0;
		Frame frame = frames.get(frames.size() - 1);
		return frame.code.line(Math.max(0, frame.pc - 1));
	}

	/** Game data attached to this run, for natives (for example the world, the player in a dialog). */
	public Object host() { return host; }
	public ScriptRun host(Object host) { this.host = host; return this; }

	/** Called by a native function: the run stops after the call; resume it later with {@link #resume(int)}. */
	public void suspend(Object reason) {
		suspendRequested = true;
		suspendReason = reason;
	}

	/** Resume a suspended run; {@code value} becomes the return value of the native call that suspended it. */
	public ScriptRun resumeWith(Object value) {
		resumeValue = value;
		return this;
	}

	public void cancel() {
		if (!done()) status = Status.CANCELED;
		frames.clear();
	}

	/** Runs at most {@code budget} instructions. */
	public Status resume(int budget) {
		if (done()) return status;
		if (status == Status.SUSPENDED || resumeValuePending) {
			frames.get(frames.size() - 1).push(resumeValue);
			resumeValue = null;
			resumeValuePending = false;
			suspendReason = null;
		}
		status = Status.RUNNING;
		try {
			return execute(budget);
		} catch (ScriptError e) {
			fail(e.line() > 0 ? e : new ScriptError(line(), e.reason()));
			return status;
		} catch (StackOverflowError | ClassCastException | IndexOutOfBoundsException | ArithmeticException e) {
			fail(new ScriptError(line(), "Internal error: " + e));
			return status;
		}
	}

	private void fail(ScriptError e) {
		error = e;
		status = Status.FAILED;
		frames.clear();
	}

	private Status execute(int budget) {
		Frame frame = frames.get(frames.size() - 1);
		int[] code = frame.code.code();
		for (int spent = 0; spent < budget; spent++) {
			int op = code[frame.pc * 2];
			int arg = code[frame.pc * 2 + 1];
			frame.pc++;
			executed++;
			switch (op) {
				case CONST -> frame.push(frame.code.constants()[arg]);
				case LOAD_LOCAL -> {
					Object value = frame.locals[arg];
					if (value == null && !isAssigned(frame, arg))
						throw new ScriptError(0, "Variable " + frame.code.localNames()[arg] + " is used before it has a value");
					frame.push(value == UNSET_NONE ? null : value);
				}
				case STORE_LOCAL -> {
					Object value = frame.pop();
					frame.locals[arg] = value == null ? UNSET_NONE : value;
				}
				case LOAD_GLOBAL -> frame.push(instance.resolve(frame.code.names()[arg]));
				case STORE_GLOBAL -> instance.globals().put(frame.code.names()[arg], frame.pop());
				case POP -> frame.pop();
				case DUP -> frame.push(frame.peek());
				case ROT2 -> {
					Object a = frame.pop(), b = frame.pop();
					frame.push(a);
					frame.push(b);
				}
				case ROT3 -> {
					Object c = frame.pop(), b = frame.pop(), a = frame.pop();
					frame.push(c);
					frame.push(a);
					frame.push(b);
				}
				case BINARY -> {
					Object right = frame.pop(), left = frame.pop();
					frame.push(Values.binary(BINARY_OPS[arg], left, right));
				}
				case NEG -> frame.push(Values.negate(frame.pop()));
				case POS -> {
					Object value = frame.peek();
					if (!Values.isNumber(value)) throw new ScriptError(0, "Cannot use unary + with " + Values.typeName(value));
				}
				case NOT -> frame.push(!Values.truthy(frame.pop()));
				case COMPARE -> {
					Object right = frame.pop(), left = frame.pop();
					frame.push(compare(COMPARE_OPS[arg], left, right));
				}
				case JUMP -> frame.pc = arg;
				case JUMP_IF_FALSE -> { if (!Values.truthy(frame.pop())) frame.pc = arg; }
				case JUMP_IF_FALSE_OR_POP -> { if (!Values.truthy(frame.peek())) frame.pc = arg; else frame.pop(); }
				case JUMP_IF_TRUE_OR_POP -> { if (Values.truthy(frame.peek())) frame.pc = arg; else frame.pop(); }
				case CALL -> {
					Frame next = call(frame, frame.code.calls()[arg]);
					if (next != null) {
						frames.add(next);
						frame = next;
						code = frame.code.code();
					} else if (suspendRequested) {
						suspendRequested = false;
						status = Status.SUSPENDED;
						return status;
					}
				}
				case BUILD_LIST -> {
					List<Object> list = new ArrayList<>(Math.max(arg, 4));
					for (int i = frame.sp - arg; i < frame.sp; i++) list.add(frame.stack[i]);
					for (int i = 0; i < arg; i++) frame.pop();
					frame.push(list);
				}
				case BUILD_DICT -> {
					Map<Object, Object> map = new LinkedHashMap<>();
					int base = frame.sp - arg * 2;
					for (int i = 0; i < arg; i++) map.put(Values.key(frame.stack[base + i * 2]), frame.stack[base + i * 2 + 1]);
					for (int i = 0; i < arg * 2; i++) frame.pop();
					frame.push(map);
				}
				case INDEX -> {
					Object index = frame.pop(), target = frame.pop();
					frame.push(Values.index(target, index));
				}
				case STORE_INDEX -> {
					Object index = frame.pop(), target = frame.pop(), value = frame.pop();
					Values.setIndex(target, index, value);
				}
				case ATTR -> frame.push(Builtins.attribute(frame.pop(), frame.code.names()[arg]));
				case GET_ITER -> frame.push(Values.iterate(frame.pop()));
				case FOR_ITER -> {
					Iterator<?> iterator = (Iterator<?>) frame.peek();
					if (iterator.hasNext()) frame.push(iterator.next());
					else {
						frame.pop();
						frame.pc = arg;
					}
				}
				case UNPACK -> {
					Object value = frame.pop();
					List<Object> items = Values.toList(value);
					if (items.size() != arg)
						throw new ScriptError(0, "Expected " + arg + " values to unpack, got " + items.size());
					for (int i = arg - 1; i >= 0; i--) frame.push(items.get(i));
				}
				case LIST_APPEND -> {
					Object value = frame.pop();
					@SuppressWarnings("unchecked") List<Object> list = (List<Object>) frame.stack[frame.sp - arg];
					list.add(value);
					Values.checkSize(list);
				}
				case MAKE_FUNCTION -> {
					Code body = (Code) frame.pop();
					Object[] defaults = new Object[arg];
					for (int i = arg - 1; i >= 0; i--) defaults[i] = frame.pop();
					frame.push(new ScriptFunction(body, defaults, instance));
				}
				case LOOP_INIT -> {
					long max = Values.toLong(frame.pop(), "max_iterations");
					if (max < 1 || max > 100_000) throw new ScriptError(0, "max_iterations must be 1 to 100000");
					frame.loopMax[arg] = max;
					frame.loopCount[arg] = 0;
				}
				case LOOP_COUNT -> {
					if (++frame.loopCount[arg] > frame.loopMax[arg])
						throw new ScriptError(0, "Loop exceeded max_iterations (" + frame.loopMax[arg] + ")");
				}
				case LOOP_YIELD -> {
					status = Status.YIELDED;
					return status;
				}
				case RETURN -> {
					Object value = frame.pop();
					frames.remove(frames.size() - 1);
					if (frames.isEmpty()) {
						result = value;
						status = Status.FINISHED;
						return status;
					}
					frame = frames.get(frames.size() - 1);
					code = frame.code.code();
					frame.push(value);
				}
				default -> throw new ScriptError(0, "Unknown instruction " + op);
			}
		}
		return status;
	}

	/** Locals that were assigned None hold this marker, so "never assigned" and None differ. */
	private static final Object UNSET_NONE = new Object() {
		@Override public String toString() { return "None"; }
	};

	private static boolean isAssigned(Frame frame, int slot) { return frame.locals[slot] != null; }

	private static Object compare(String op, Object left, Object right) {
		return switch (op) {
			case "==" -> Values.equal(left, right);
			case "!=" -> !Values.equal(left, right);
			case "<" -> Values.compare(left, right, op) < 0;
			case "<=" -> Values.compare(left, right, op) <= 0;
			case ">" -> Values.compare(left, right, op) > 0;
			case ">=" -> Values.compare(left, right, op) >= 0;
			case "in" -> Values.contains(right, left);
			case "not in" -> !Values.contains(right, left);
			case "is" -> left == right || left == null && right == null || Values.isNumber(left) && Values.equal(left, right) && left.getClass() == right.getClass();
			case "is not" -> !(left == right || left == null && right == null || Values.isNumber(left) && Values.equal(left, right) && left.getClass() == right.getClass());
			default -> throw new ScriptError(0, "Unknown comparison " + op);
		};
	}

	/** Performs a call. Returns a new frame for script functions; natives run immediately and push their result. */
	private Frame call(Frame frame, CallShape shape) {
		int count = shape.positional() + shape.keywords().length;
		int base = frame.sp - count;
		Object callee = frame.stack[base - 1];
		List<Object> positional = new ArrayList<>(shape.positional());
		for (int i = 0; i < shape.positional(); i++) positional.add(frame.stack[base + i]);
		Map<String, Object> named = new LinkedHashMap<>();
		for (int i = 0; i < shape.keywords().length; i++) named.put(shape.keywords()[i], frame.stack[base + shape.positional() + i]);
		for (int i = 0; i <= count; i++) frame.pop();
		int line = frame.code.line(frame.pc - 1);
		if (callee instanceof ScriptFunction function) {
			if (frames.size() >= MAX_DEPTH) throw new ScriptError(0, "Too many nested function calls (more than " + MAX_DEPTH + ")");
			return bind(function, positional, named);
		}
		Object value;
		if (callee instanceof Builtin builtin) value = invoke(builtin.name(), builtin.function(), positional, named, line);
		else if (callee instanceof NativeFunction function) value = invoke("function", function, positional, named, line);
		else if (callee instanceof Values.BoundMethod method)
			value = Builtins.callMethod(this, method, new Arguments(method.name(), positional, named, line));
		else throw new ScriptError(0, Values.typeName(callee) + " cannot be called");
		if (!suspendRequested) frame.push(value);
		return null;
	}

	private Object invoke(String name, NativeFunction function, List<Object> positional, Map<String, Object> named, int line) {
		try {
			return function.call(this, new Arguments(name, positional, named, line));
		} catch (ScriptError e) {
			throw e;
		} catch (IllegalArgumentException | IllegalStateException e) {
			throw new ScriptError(line, name + "(): " + e.getMessage());
		}
	}

	private Frame bind(ScriptFunction function, List<Object> positional, Map<String, Object> named) {
		Code code = function.code();
		Frame frame = new Frame(code);
		int params = code.paramCount();
		if (positional.size() > params)
			throw new ScriptError(0, function.name() + "() takes " + params + " inputs but " + positional.size() + " were given");
		boolean[] given = new boolean[params];
		for (int i = 0; i < positional.size(); i++) {
			frame.locals[i] = wrap(positional.get(i));
			given[i] = true;
		}
		for (var entry : named.entrySet()) {
			int index = -1;
			for (int i = 0; i < params; i++) if (code.localNames()[i].equals(entry.getKey())) index = i;
			if (index < 0) throw new ScriptError(0, function.name() + "() has no input " + entry.getKey());
			if (given[index]) throw new ScriptError(0, function.name() + "() got input " + entry.getKey() + " twice");
			frame.locals[index] = wrap(entry.getValue());
			given[index] = true;
		}
		int firstDefault = params - function.defaults().length;
		for (int i = 0; i < params; i++) {
			if (given[i]) continue;
			if (i < firstDefault) throw new ScriptError(0, function.name() + "() needs the input " + code.localNames()[i]);
			frame.locals[i] = wrap(function.defaults()[i - firstDefault]);
		}
		return frame;
	}

	private static Object wrap(Object value) { return value == null ? UNSET_NONE : value; }
}
