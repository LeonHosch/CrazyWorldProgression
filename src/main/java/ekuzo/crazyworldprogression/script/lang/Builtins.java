package ekuzo.crazyworldprogression.script.lang;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** The language's own functions (len, range, ...) and the methods of lists, dicts and text. */
public final class Builtins {
	private static final Map<String, Builtin> FUNCTIONS = new HashMap<>();
	private static final Set<String> LIST_METHODS = Set.of("append", "pop", "remove", "insert", "index", "count", "clear", "extend", "copy", "sort", "reverse");
	private static final Set<String> DICT_METHODS = Set.of("get", "keys", "values", "items", "pop", "copy", "clear", "update");
	private static final Set<String> STRING_METHODS = Set.of("lower", "upper", "strip", "startswith", "endswith", "split", "replace", "join", "find");

	private Builtins() { }

	static Builtin get(String name) { return FUNCTIONS.get(name); }

	/** Names of every built-in function, for editor completion. */
	public static Set<String> names() { return FUNCTIONS.keySet(); }

	private static void add(String name, NativeFunction function) { FUNCTIONS.put(name, new Builtin(name, function)); }

	static {
		add("print", (run, args) -> {
			StringBuilder out = new StringBuilder();
			for (Object value : args.positional()) {
				if (!out.isEmpty()) out.append(' ');
				out.append(Values.str(value));
			}
			run.instance().print(out.toString());
			return null;
		});
		add("len", (run, args) -> {
			args.allowOnly(1);
			Object value = args.require(0, null);
			if (value instanceof String text) return (long) text.codePointCount(0, text.length());
			if (value instanceof Collection<?> collection) return (long) collection.size();
			if (value instanceof Map<?, ?> map) return (long) map.size();
			if (value instanceof Values.Range range) return range.size();
			throw args.error("does not work with " + Values.typeName(value));
		});
		add("range", (run, args) -> {
			args.allowOnly(3);
			if (args.size() == 0) throw args.error("needs at least one input");
			long start = 0, stop, step = 1;
			if (args.size() == 1) stop = args.requireLong(0, null);
			else {
				start = args.requireLong(0, null);
				stop = args.requireLong(1, null);
				if (args.size() == 3) step = args.requireLong(2, null);
			}
			if (step == 0) throw args.error("step must not be 0");
			return new Values.Range(start, stop, step);
		});
		add("min", (run, args) -> extreme(args, -1));
		add("max", (run, args) -> extreme(args, 1));
		add("abs", (run, args) -> {
			args.allowOnly(1);
			Object value = args.require(0, null);
			if (value instanceof Long number) return Math.abs(number);
			return Math.abs(Values.toDouble(value, "abs"));
		});
		add("round", (run, args) -> {
			args.allowOnly(2);
			double value = args.requireDouble(0, null);
			if (args.size() < 2) return Math.round(value);
			long digits = args.requireLong(1, null);
			double scale = Math.pow(10, digits);
			return Math.round(value * scale) / scale;
		});
		add("int", (run, args) -> {
			args.allowOnly(1);
			Object value = args.get(0, null);
			if (value == null) return 0L;
			if (value instanceof String text) {
				try { return Long.parseLong(text.strip()); }
				catch (NumberFormatException e) { throw args.error("cannot read " + Values.repr(text) + " as a whole number"); }
			}
			if (value instanceof Double number) return (long) number.doubleValue();
			return Values.toLong(value, "int");
		});
		add("float", (run, args) -> {
			args.allowOnly(1);
			Object value = args.get(0, null);
			if (value == null) return 0.0;
			if (value instanceof String text) {
				try { return Double.parseDouble(text.strip()); }
				catch (NumberFormatException e) { throw args.error("cannot read " + Values.repr(text) + " as a number"); }
			}
			return Values.toDouble(value, "float");
		});
		add("str", (run, args) -> { args.allowOnly(1); return args.size() == 0 ? "" : Values.str(args.get(0, null)); });
		add("bool", (run, args) -> { args.allowOnly(1); return Values.truthy(args.get(0, null)); });
		add("list", (run, args) -> { args.allowOnly(1); return args.size() == 0 ? new ArrayList<>() : Values.toList(args.get(0, null)); });
		add("dict", (run, args) -> {
			args.allowOnly(0, args.named().keySet().toArray(String[]::new));
			Map<Object, Object> map = new LinkedHashMap<>(args.named());
			return map;
		});
		add("sorted", (run, args) -> {
			args.allowOnly(1, "reverse");
			List<Object> list = Values.toList(args.require(0, null));
			list.sort((a, b) -> Values.compare(a, b, "<"));
			if (args.getBoolean(-1, "reverse", false)) java.util.Collections.reverse(list);
			return list;
		});
		add("sum", (run, args) -> {
			args.allowOnly(1);
			Object total = 0L;
			Iterator<?> iterator = Values.iterate(args.require(0, null));
			while (iterator.hasNext()) total = Values.binary("+", total, iterator.next());
			return total;
		});
		add("any", (run, args) -> {
			Iterator<?> iterator = Values.iterate(args.require(0, null));
			while (iterator.hasNext()) if (Values.truthy(iterator.next())) return true;
			return false;
		});
		add("all", (run, args) -> {
			Iterator<?> iterator = Values.iterate(args.require(0, null));
			while (iterator.hasNext()) if (!Values.truthy(iterator.next())) return false;
			return true;
		});
		add("enumerate", (run, args) -> {
			args.allowOnly(2, "start");
			List<Object> out = new ArrayList<>();
			long index = args.getLong(1, "start", 0);
			Iterator<?> iterator = Values.iterate(args.require(0, null));
			while (iterator.hasNext()) {
				out.add(new ArrayList<>(List.of(index++, nullSafe(iterator.next()))));
				Values.checkSize(out);
			}
			return out;
		});
		add("random", (run, args) -> {
			// random() -> float in [0, 1); random(a, b) -> whole number from a to b, both included
			args.allowOnly(2);
			if (args.size() == 0) return run.instance().random().nextDouble();
			long low = args.requireLong(0, null), high = args.requireLong(1, null);
			if (high < low) throw args.error("needs the first number to be at most the second");
			return low + (long) Math.floor(run.instance().random().nextDouble() * (high - low + 1));
		});
		add("choice", (run, args) -> {
			args.allowOnly(1);
			List<Object> list = Values.toList(args.require(0, null));
			if (list.isEmpty()) throw args.error("needs a list that is not empty");
			return list.get(run.instance().random().nextInt(list.size()));
		});
		add("shuffled", (run, args) -> {
			args.allowOnly(1);
			List<Object> list = Values.toList(args.require(0, null));
			java.util.Collections.shuffle(list, run.instance().random());
			return list;
		});
		add("pos", (run, args) -> {
			args.allowOnly(3, "x", "y", "z");
			Map<Object, Object> position = new LinkedHashMap<>();
			position.put("x", number(args.require(0, "x")));
			position.put("y", number(args.require(1, "y")));
			position.put("z", number(args.require(2, "z")));
			return position;
		});
	}

	private static Object nullSafe(Object value) { return value; }

	private static Object number(Object value) {
		if (!Values.isNumber(value)) throw new ScriptError(0, "pos() needs numbers, not " + Values.typeName(value));
		return value;
	}

	private static Object extreme(Arguments args, int sign) {
		args.allowOnly(Integer.MAX_VALUE);
		List<Object> values = args.size() == 1 ? Values.toList(args.require(0, null)) : args.positional();
		if (values.isEmpty()) throw args.error("needs at least one value");
		Object best = values.get(0);
		for (Object value : values) if (Values.compare(value, best, sign < 0 ? "<" : ">") * sign > 0) best = value;
		return best;
	}

	static Object attribute(Object target, String name) {
		if (target instanceof HostObject host) {
			try {
				return host.attribute(name);
			} catch (ScriptError e) {
				throw e;
			}
		}
		if (target instanceof List<?> && LIST_METHODS.contains(name)
				|| target instanceof Map<?, ?> && DICT_METHODS.contains(name)
				|| target instanceof String && STRING_METHODS.contains(name)) return new Values.BoundMethod(target, name);
		if (target instanceof Map<?, ?> map && map.containsKey(name))
			return map.get(name); // pos(...).x reads like a field
		throw new ScriptError(0, Values.typeName(target) + " has no field " + name);
	}

	@SuppressWarnings("unchecked")
	static Object callMethod(ScriptRun run, Values.BoundMethod method, Arguments args) {
		Object self = method.self();
		if (self instanceof List<?> raw) {
			List<Object> list = (List<Object>) raw;
			switch (method.name()) {
				case "append" -> { args.allowOnly(1); list.add(args.require(0, null)); Values.checkSize(list); return null; }
				case "extend" -> { args.allowOnly(1); list.addAll(Values.toList(args.require(0, null))); Values.checkSize(list); return null; }
				case "insert" -> {
					args.allowOnly(2);
					long at = args.requireLong(0, null);
					if (at < 0) at = Math.max(0, list.size() + at);
					list.add((int) Math.min(at, list.size()), args.require(1, null));
					Values.checkSize(list);
					return null;
				}
				case "pop" -> {
					args.allowOnly(1);
					if (list.isEmpty()) throw args.error("on an empty list");
					long at = args.getLong(0, null, -1);
					if (at < 0) at += list.size();
					if (at < 0 || at >= list.size()) throw args.error("index out of range");
					return list.remove((int) at);
				}
				case "remove" -> {
					args.allowOnly(1);
					Object value = args.require(0, null);
					for (int i = 0; i < list.size(); i++) if (Values.equal(list.get(i), value)) { list.remove(i); return null; }
					throw args.error(Values.repr(value) + " is not in the list");
				}
				case "index" -> {
					args.allowOnly(1);
					Object value = args.require(0, null);
					for (int i = 0; i < list.size(); i++) if (Values.equal(list.get(i), value)) return (long) i;
					throw args.error(Values.repr(value) + " is not in the list");
				}
				case "count" -> {
					args.allowOnly(1);
					Object value = args.require(0, null);
					long count = 0;
					for (Object element : list) if (Values.equal(element, value)) count++;
					return count;
				}
				case "clear" -> { args.allowOnly(0); list.clear(); return null; }
				case "copy" -> { args.allowOnly(0); return new ArrayList<>(list); }
				case "sort" -> {
					args.allowOnly(0, "reverse");
					list.sort((a, b) -> Values.compare(a, b, "<"));
					if (args.getBoolean(-1, "reverse", false)) java.util.Collections.reverse(list);
					return null;
				}
				case "reverse" -> { args.allowOnly(0); java.util.Collections.reverse(list); return null; }
				default -> { }
			}
		}
		if (self instanceof Map<?, ?> raw) {
			Map<Object, Object> map = (Map<Object, Object>) raw;
			switch (method.name()) {
				case "get" -> {
					args.allowOnly(2);
					Object key = Values.key(args.require(0, null));
					return map.containsKey(key) ? map.get(key) : args.get(1, null);
				}
				case "keys" -> { args.allowOnly(0); return new ArrayList<>(map.keySet()); }
				case "values" -> { args.allowOnly(0); return new ArrayList<>(map.values()); }
				case "items" -> {
					args.allowOnly(0);
					List<Object> out = new ArrayList<>();
					for (var entry : map.entrySet()) out.add(new ArrayList<>(java.util.Arrays.asList(entry.getKey(), entry.getValue())));
					return out;
				}
				case "pop" -> {
					args.allowOnly(2);
					Object key = Values.key(args.require(0, null));
					if (map.containsKey(key)) return map.remove(key);
					if (args.size() > 1) return args.get(1, null);
					throw args.error("key " + Values.repr(key) + " is not in the dict");
				}
				case "copy" -> { args.allowOnly(0); return new LinkedHashMap<>(map); }
				case "clear" -> { args.allowOnly(0); map.clear(); return null; }
				case "update" -> {
					args.allowOnly(1);
					Object other = args.require(0, null);
					if (!(other instanceof Map<?, ?> source)) throw args.error("needs a dict");
					for (var entry : source.entrySet()) map.put(entry.getKey(), entry.getValue());
					Values.checkSize(map.keySet());
					return null;
				}
				default -> { }
			}
		}
		if (self instanceof String text) {
			switch (method.name()) {
				case "lower" -> { args.allowOnly(0); return text.toLowerCase(java.util.Locale.ROOT); }
				case "upper" -> { args.allowOnly(0); return text.toUpperCase(java.util.Locale.ROOT); }
				case "strip" -> { args.allowOnly(0); return text.strip(); }
				case "startswith" -> { args.allowOnly(1); return text.startsWith(args.requireString(0, null)); }
				case "endswith" -> { args.allowOnly(1); return text.endsWith(args.requireString(0, null)); }
				case "find" -> { args.allowOnly(1); return (long) text.indexOf(args.requireString(0, null)); }
				case "replace" -> { args.allowOnly(2); return Values.checkString(text.replace(args.requireString(0, null), args.requireString(1, null))); }
				case "split" -> {
					args.allowOnly(1);
					List<Object> out = new ArrayList<>();
					if (args.size() == 0) {
						for (String part : text.strip().split("\\s+")) if (!part.isEmpty()) out.add(part);
					} else {
						String separator = args.requireString(0, null);
						if (separator.isEmpty()) throw args.error("needs a separator that is not empty");
						int start = 0, at;
						while ((at = text.indexOf(separator, start)) >= 0) {
							out.add(text.substring(start, at));
							start = at + separator.length();
						}
						out.add(text.substring(start));
					}
					return out;
				}
				case "join" -> {
					args.allowOnly(1);
					StringBuilder out = new StringBuilder();
					Iterator<?> iterator = Values.iterate(args.require(0, null));
					while (iterator.hasNext()) {
						Object part = iterator.next();
						if (!(part instanceof String piece)) throw args.error("needs a list of text, found " + Values.typeName(part));
						if (!out.isEmpty() || out.length() > 0) out.append(text);
						out.append(piece);
						Values.checkString(out.toString());
					}
					return out.toString();
				}
				default -> { }
			}
		}
		throw new ScriptError(0, Values.typeName(self) + " has no method " + method.name());
	}
}
