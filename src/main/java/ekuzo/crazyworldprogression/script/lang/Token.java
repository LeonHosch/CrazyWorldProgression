package ekuzo.crazyworldprogression.script.lang;

/** One lexical token. {@code value} holds the parsed number or string for NUMBER and STRING tokens. */
record Token(Kind kind, String text, Object value, int line) {
	enum Kind { NAME, NUMBER, STRING, OP, NEWLINE, INDENT, DEDENT, EOF }

	boolean is(Kind kind, String text) { return this.kind == kind && this.text.equals(text); }
	boolean op(String text) { return is(Kind.OP, text); }
	boolean keyword(String text) { return is(Kind.NAME, text); }

	@Override public String toString() {
		return switch (kind) {
			case NEWLINE -> "end of line";
			case INDENT -> "indentation";
			case DEDENT -> "end of block";
			case EOF -> "end of file";
			default -> "'" + text + "'";
		};
	}
}
