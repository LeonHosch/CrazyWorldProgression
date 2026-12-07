package ekuzo.crazyworldprogression.script.lang;

/** A load or run error of a script, with the file line it happened on (0 when unknown). */
public final class ScriptError extends RuntimeException {
	private final int line;

	public ScriptError(int line, String message) {
		super(line > 0 ? "Line " + line + ": " + message : message);
		this.line = line;
	}

	public int line() { return line; }

	/** The message without the "Line n: " prefix. */
	public String reason() {
		String message = getMessage();
		int colon = line > 0 ? message.indexOf(": ") : -1;
		return colon < 0 ? message : message.substring(colon + 2);
	}
}
