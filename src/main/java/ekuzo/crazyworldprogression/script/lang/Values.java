package ekuzo.crazyworldprogression.script.lang;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Objects;

/**
 * Value rules of the script language. Values are {@code null} (None), Boolean, Long, Double, String, {@link List}
 * (script lists are ArrayLists), {@link Map} (dicts, LinkedHashMap), {@link Range}, functions and
 * {@link HostObject}s.
 */
public final class Values {
	static final int MAX_COLLECTION = 100_000;
	static final int MAX_STRING = 1_000_000;

	private Values() { }

	/** {@code range(start, stop, step)} as a lazy sequence. */
	public record Range(long start, long stop, long step) implements Iterable<Object> {
		public long size() {
			if (step > 0) return start >= stop ? 0 : (stop - start + step - 1) / step;
			return start <= stop ? 0 : (start - stop - step - 1) / -step;
		}

		@Override public Iterator<Object> iterator() {
			return new Iterator<>() {
				long next = start;
				@Override public boolean hasNext() { return step > 0 ? next < stop : next > stop; }
				@Override public Object next() {
					if (!hasNext()) throw new NoSuchElementException();
					long value = next;
					next += step;
					return value;
				}
			};
		}
	}

	/** A method of a value, such as {@code liste.append}. */
	record BoundMethod(Object self, String name) { }

	public static boolean truthy(Object value) {
		if (value == null) return false;
		if (value instanceof Boolean bool) return bool;
		if (value instanceof Long number) return number != 0;
		if (value instanceof Double number) return number != 0;
		if (value instanceof String text) return !text.isEmpty();
		if (value instanceof Collection<?> collection) return !collection.isEmpty();
		if (value instanceof Map<?, ?> map) return !map.isEmpty();
		if (value instanceof Range range) return range.size() > 0;
		return true;
	}

	public static String typeName(Object value) {
		if (value == null) return "None";
		if (value instanceof Boolean) return "bool";
		if (value instanceof Long) return "int";
		if (value instanceof Double) return "float";
		if (value instanceof String) return "str";
		if (value instanceof List<?>) return "list";
		if (value instanceof Map<?, ?>) return "dict";
		if (value instanceof Range) return "range";
		if (value instanceof ScriptFunction || value instanceof NativeFunction || value instanceof BoundMethod) return "function";
		if (value instanceof HostObject host) return host.typeName();
		return value.getClass().getSimpleName();
	}

	/** Script-visible text of a value, as Python's str(). */
	public static String str(Object value) {
		if (value instanceof String text) return text;
		return repr(value);
	}

	public static String repr(Object value) {
		if (value == null) return "None";
		if (value instanceof Boolean bool) return bool ? "True" : "False";
		if (value instanceof Double number) {
			if (number.isInfinite()) return number > 0 ? "inf" : "-inf";
			if (number.isNaN()) return "nan";
			if (number == Math.rint(number) && Math.abs(number) < 1e16) return Long.toString(number.longValue()) + ".0";
			return Double.toString(number);
		}
		if (value instanceof String text) return "'" + text.replace("\\", "\\\\").replace("'", "\\'") + "'";
		if (value instanceof List<?> list) {
			StringBuilder out = new StringBuilder("[");
			for (int i = 0; i < list.size(); i++) {
				if (i > 0) out.append(", ");
				out.append(list.get(i) == list ? "[...]" : repr(list.get(i)));
			}
			return out.append(']').toString();
		}
		if (value instanceof Map<?, ?> map) {
			StringBuilder out = new StringBuilder("{");
			boolean first = true;
			for (var entry : map.entrySet()) {
				if (!first) out.append(", ");
				first = false;
				out.append(repr(entry.getKey())).append(": ").append(entry.getValue() == map ? "{...}" : repr(entry.getValue()));
			}
			return out.append('}').toString();
		}
		if (value instanceof Range range)
			return "range(" + range.start() + ", " + range.stop() + (range.step() != 1 ? ", " + range.step() : "") + ")";
		if (value instanceof ScriptFunction function) return "<function " + function.name() + ">";
		if (value instanceof BoundMethod method) return "<method " + method.name() + ">";
		if (value instanceof NativeFunction) return "<built-in function>";
		return String.valueOf(value);
	}

	public static long toLong(Object value, String what) {
		if (value instanceof Long number) return number;
		if (value instanceof Boolean bool) return bool ? 1 : 0;
		if (value instanceof Double number && number == Math.rint(number) && !number.isInfinite()) return number.longValue();
		throw new ScriptError(0, what + " must be a whole number, not " + typeName(value));
	}

	public static double toDouble(Object value, String what) {
		if (value instanceof Long number) return number;
		if (value instanceof Double number) return number;
		if (value instanceof Boolean bool) return bool ? 1 : 0;
		throw new ScriptError(0, what + " must be a number, not " + typeName(value));
	}

	static boolean isNumber(Object value) { return value instanceof Long || value instanceof Double || value instanceof Boolean; }

	public static boolean equal(Object a, Object b) {
		if (isNumber(a) && isNumber(b)) {
			if (a instanceof Double || b instanceof Double) return toDouble(a, "") == toDouble(b, "");
			return toLong(a, "") == toLong(b, "");
		}
		if (a instanceof List<?> left && b instanceof List<?> right) {
			if (left.size() != right.size()) return false;
			for (int i = 0; i < left.size(); i++) if (!equal(left.get(i), right.get(i))) return false;
			return true;
		}
		return Objects.equals(a, b);
	}

	/** Negative, zero or positive like Comparable; numbers with numbers, text with text, lists element by element. */
	public static int compare(Object a, Object b, String op) {
		if (isNumber(a) && isNumber(b)) {
			if (a instanceof Double || b instanceof Double) return Double.compare(toDouble(a, ""), toDouble(b, ""));
			return Long.compare(toLong(a, ""), toLong(b, ""));
		}
		if (a instanceof String left && b instanceof String right) return left.compareTo(right);
		if (a instanceof List<?> left && b instanceof List<?> right) {
			for (int i = 0; i < Math.min(left.size(), right.size()); i++) {
				int result = compare(left.get(i), right.get(i), op);
				if (result != 0) return result;
			}
			return Integer.compare(left.size(), right.size());
		}
		throw new ScriptError(0, "Cannot compare " + typeName(a) + " " + op + " " + typeName(b));
	}

	public static boolean contains(Object container, Object item) {
		if (container instanceof String text) {
			if (!(item instanceof String part)) throw new ScriptError(0, "'in' with text needs text on the left, not " + typeName(item));
			return text.contains(part);
		}
		if (container instanceof Map<?, ?> map) return map.containsKey(key(item));
		if (container instanceof Range range) {
			if (!(item instanceof Long number)) return false;
			if (range.step() > 0 ? number < range.start() || number >= range.stop() : number > range.start() || number <= range.stop()) return false;
			return (number - range.start()) % range.step() == 0;
		}
		if (container instanceof Iterable<?> iterable) {
			for (Object element : iterable) if (equal(element, item)) return true;
			return false;
		}
		throw new ScriptError(0, "'in' does not work with " + typeName(container));
	}

	/** Dict keys: whole-number floats and booleans become longs so 1 and 1.0 are one key. */
	static Object key(Object value) {
		if (value instanceof Double number && number == Math.rint(number) && !number.isInfinite()) return number.longValue();
		if (value instanceof Boolean bool) return bool ? 1L : 0L;
		if (value instanceof List<?> || value instanceof Map<?, ?>) throw new ScriptError(0, typeName(value) + " cannot be a dict key");
		return value;
	}

	public static Object binary(String op, Object a, Object b) {
		if (op.equals("+")) {
			if (a instanceof String left && b instanceof String right) return checkString(left + right);
			if (a instanceof List<?> left && b instanceof List<?> right) {
				List<Object> out = new ArrayList<>(left);
				out.addAll(right);
				return checkSize(out);
			}
		}
		if (op.equals("*")) {
			if (a instanceof String text && b instanceof Long count) return repeat(text, count);
			if (a instanceof Long count && b instanceof String text) return repeat(text, count);
			if (a instanceof List<?> list && b instanceof Long count) return repeat(list, count);
			if (a instanceof Long count && b instanceof List<?> list) return repeat(list, count);
		}
		if (op.equals("%") && a instanceof String) throw new ScriptError(0, "Use + or str() to build text; % formatting is not supported");
		if (!isNumber(a) || !isNumber(b))
			throw new ScriptError(0, "Cannot use " + op + " with " + typeName(a) + " and " + typeName(b));
		boolean floats = a instanceof Double || b instanceof Double;
		if (!floats && !op.equals("/")) {
			long x = toLong(a, ""), y = toLong(b, "");
			try {
				return switch (op) {
					case "+" -> Math.addExact(x, y);
					case "-" -> Math.subtractExact(x, y);
					case "*" -> Math.multiplyExact(x, y);
					case "//" -> { if (y == 0) throw divisionByZero(); yield Math.floorDiv(x, y); }
					case "%" -> { if (y == 0) throw divisionByZero(); yield Math.floorMod(x, y); }
					case "**" -> y < 0 ? (Object) Math.pow(x, y) : (Object) power(x, y);
					default -> throw new ScriptError(0, "Unknown operator " + op);
				};
			} catch (ArithmeticException e) {
				throw new ScriptError(0, "Number too large");
			}
		}
		double x = toDouble(a, ""), y = toDouble(b, "");
		return switch (op) {
			case "+" -> x + y;
			case "-" -> x - y;
			case "*" -> x * y;
			case "/" -> { if (y == 0) throw divisionByZero(); yield x / y; }
			case "//" -> { if (y == 0) throw divisionByZero(); yield Math.floor(x / y); }
			case "%" -> { if (y == 0) throw divisionByZero(); yield x - Math.floor(x / y) * y; }
			case "**" -> Math.pow(x, y);
			default -> throw new ScriptError(0, "Unknown operator " + op);
		};
	}

	private static long power(long base, long exponent) {
		long result = 1;
		for (long i = 0; i < exponent; i++) result = Math.multiplyExact(result, base);
		return result;
	}

	private static ScriptError divisionByZero() { return new ScriptError(0, "Division by zero"); }

	private static String repeat(String text, long count) {
		if (count <= 0) return "";
		if (text.length() * count > MAX_STRING) throw new ScriptError(0, "Text too long");
		return text.repeat((int) count);
	}

	private static List<Object> repeat(List<?> list, long count) {
		List<Object> out = new ArrayList<>();
		if (count <= 0) return out;
		if (list.size() * count > MAX_COLLECTION) throw new ScriptError(0, "List too long");
		for (long i = 0; i < count; i++) out.addAll(list);
		return out;
	}

	static String checkString(String text) {
		if (text.length() > MAX_STRING) throw new ScriptError(0, "Text too long");
		return text;
	}

	static <T extends Collection<?>> T checkSize(T collection) {
		if (collection.size() > MAX_COLLECTION) throw new ScriptError(0, "List too long (more than " + MAX_COLLECTION + " entries)");
		return collection;
	}

	public static Object negate(Object value) {
		if (value instanceof Long number) {
			if (number == Long.MIN_VALUE) throw new ScriptError(0, "Number too large");
			return -number;
		}
		if (value instanceof Double number) return -number;
		if (value instanceof Boolean bool) return bool ? -1L : 0L;
		throw new ScriptError(0, "Cannot negate " + typeName(value));
	}

	public static Iterator<?> iterate(Object value) {
		if (value instanceof List<?> list) return new ArrayList<>(list).iterator();
		if (value instanceof Map<?, ?> map) return new ArrayList<>(map.keySet()).iterator();
		if (value instanceof String text) return text.codePoints().mapToObj(Character::toString).iterator();
		if (value instanceof Iterable<?> iterable) return iterable.iterator();
		throw new ScriptError(0, "Cannot loop over " + typeName(value));
	}

	public static List<Object> toList(Object value) {
		List<Object> out = new ArrayList<>();
		Iterator<?> iterator = iterate(value);
		while (iterator.hasNext()) {
			out.add(iterator.next());
			checkSize(out);
		}
		return out;
	}

	@SuppressWarnings("unchecked")
	public static Object index(Object target, Object index) {
		if (target instanceof Map<?, ?> map) {
			Object key = key(index);
			if (!map.containsKey(key)) throw new ScriptError(0, "Key " + repr(index) + " is not in the dict");
			return map.get(key);
		}
		if (target instanceof List<?> list) return list.get(position(list.size(), index));
		if (target instanceof String text) {
			int at = position(text.length(), index);
			return text.substring(at, at + 1);
		}
		if (target instanceof Range range) {
			long at = toLong(index, "Index");
			long size = range.size();
			if (at < 0) at += size;
			if (at < 0 || at >= size) throw new ScriptError(0, "Index " + index + " is out of range");
			return range.start() + at * range.step();
		}
		throw new ScriptError(0, typeName(target) + " cannot be indexed");
	}

	@SuppressWarnings("unchecked")
	public static void setIndex(Object target, Object index, Object value) {
		if (target instanceof Map<?, ?> map) {
			((Map<Object, Object>) map).put(key(index), value);
			checkSize(map.keySet());
			return;
		}
		if (target instanceof List<?> list) {
			((List<Object>) list).set(position(list.size(), index), value);
			return;
		}
		throw new ScriptError(0, typeName(target) + " does not support item assignment");
	}

	private static int position(int size, Object index) {
		long at = toLong(index, "Index");
		if (at < 0) at += size;
		if (at < 0 || at >= size) throw new ScriptError(0, "Index " + repr(index) + " is out of range (size " + size + ")");
		return (int) at;
	}

	static Map<Object, Object> newDict() { return new LinkedHashMap<>(); }
}
