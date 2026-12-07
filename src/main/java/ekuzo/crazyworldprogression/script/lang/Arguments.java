package ekuzo.crazyworldprogression.script.lang;

import java.util.List;
import java.util.Map;

/** The inputs of one native call: positional values, named values, and the source line of the call. */
public record Arguments(String function, List<Object> positional, Map<String, Object> named, int line) {
	public int size() { return positional.size(); }

	public boolean has(String name) { return named.containsKey(name); }

	/** The positional input at {@code index}, or the named one; null when neither is given. */
	public Object get(int index, String name) {
		if (index >= 0 && index < positional.size()) {
			if (name != null && named.containsKey(name))
				throw error("input " + name + " is given twice");
			return positional.get(index);
		}
		return name == null ? null : named.get(name);
	}

	public Object require(int index, String name) {
		Object value = get(index, name);
		if (value == null && !(index >= 0 && index < positional.size()) && (name == null || !named.containsKey(name)))
			throw error("needs the input " + (name != null ? name : "#" + (index + 1)));
		return value;
	}

	public long requireLong(int index, String name) { return Values.toLong(require(index, name), function + " " + label(index, name)); }
	public double requireDouble(int index, String name) { return Values.toDouble(require(index, name), function + " " + label(index, name)); }
	public String requireString(int index, String name) { return Values.str(require(index, name)); }

	public long getLong(int index, String name, long fallback) {
		Object value = get(index, name);
		return value == null ? fallback : Values.toLong(value, function + " " + label(index, name));
	}

	public double getDouble(int index, String name, double fallback) {
		Object value = get(index, name);
		return value == null ? fallback : Values.toDouble(value, function + " " + label(index, name));
	}

	public String getString(int index, String name, String fallback) {
		Object value = get(index, name);
		return value == null ? fallback : Values.str(value);
	}

	public boolean getBoolean(int index, String name, boolean fallback) {
		Object value = get(index, name);
		return value == null ? fallback : Values.truthy(value);
	}

	/** Fails when an input is given that the function does not know. */
	public void allowOnly(int maxPositional, String... names) {
		if (positional.size() > maxPositional)
			throw error("takes at most " + maxPositional + " inputs without a name, " + positional.size() + " given");
		outer:
		for (String key : named.keySet()) {
			for (String name : names) if (name.equals(key)) continue outer;
			throw error("has no input " + key);
		}
	}

	public ScriptError error(String message) { return new ScriptError(line, function + "() " + message); }

	private static String label(int index, String name) { return name != null ? name : "input #" + (index + 1); }
}
