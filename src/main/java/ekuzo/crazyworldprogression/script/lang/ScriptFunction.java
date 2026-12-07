package ekuzo.crazyworldprogression.script.lang;

/** A function defined in a script with {@code def}. */
public record ScriptFunction(Code code, Object[] defaults, ScriptInstance owner) {
	public String name() { return code.name(); }
	public int line() { return code.firstLine(); }
}
