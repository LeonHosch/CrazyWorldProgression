package ekuzo.crazyworldprogression.script.lang;

import java.util.ArrayList;
import java.util.List;

/**
 * Turns script source into tokens, Python style: indentation opens and closes blocks (INDENT/DEDENT), lines inside
 * brackets or ending in a backslash continue, {@code #} starts a comment. A file indents with tabs or with spaces;
 * mixing both in one file's indentation is an error, as in Python 3. Any consistent width works.
 */
final class Lexer {
	private static final String[] OPERATORS = {
			"**=", "//=", "...",
			"==", "!=", "<=", ">=", "+=", "-=", "*=", "/=", "%=", "//", "**", "->",
			"(", ")", "[", "]", "{", "}", ",", ":", ".", "=", "<", ">", "+", "-", "*", "/", "%", "@", ";"
	};
	private final String source;
	private final List<Token> tokens = new ArrayList<>();
	private final List<Integer> indents = new ArrayList<>(List.of(0));
	private char indentChar;
	private int depth;
	private int pos;
	private int line = 1;

	private Lexer(String source) { this.source = source; }

	static List<Token> tokenize(String source) {
		Lexer lexer = new Lexer(source.replace("\r\n", "\n").replace('\r', '\n'));
		lexer.run();
		return lexer.tokens;
	}

	private void run() {
		boolean lineStart = true;
		while (pos < source.length()) {
			if (lineStart && depth == 0) {
				if (!indentation()) continue; // blank or comment-only line, already consumed
				lineStart = false;
			}
			char c = source.charAt(pos);
			if (c == '\n') {
				pos++;
				if (depth == 0) {
					addNewline();
					lineStart = true;
				}
				line++;
			} else if (c == ' ' || c == '\t') {
				pos++;
			} else if (c == '#') {
				while (pos < source.length() && source.charAt(pos) != '\n') pos++;
			} else if (c == '\\' && pos + 1 < source.length() && source.charAt(pos + 1) == '\n') {
				pos += 2;
				line++;
			} else if (Character.isLetter(c) || c == '_') {
				int start = pos;
				while (pos < source.length() && (Character.isLetterOrDigit(source.charAt(pos)) || source.charAt(pos) == '_')) pos++;
				String name = source.substring(start, pos);
				tokens.add(new Token(Token.Kind.NAME, name, null, line));
			} else if (Character.isDigit(c) || c == '.' && pos + 1 < source.length() && Character.isDigit(source.charAt(pos + 1))) {
				number();
			} else if (c == '"' || c == '\'') {
				string(c);
			} else {
				operator();
			}
		}
		if (!tokens.isEmpty() && tokens.get(tokens.size() - 1).kind() != Token.Kind.NEWLINE
				&& tokens.get(tokens.size() - 1).kind() != Token.Kind.DEDENT) addNewline();
		if (depth > 0) throw new ScriptError(line, "A bracket is never closed");
		while (indents.size() > 1) {
			indents.remove(indents.size() - 1);
			tokens.add(new Token(Token.Kind.DEDENT, "", null, line));
		}
		tokens.add(new Token(Token.Kind.EOF, "", null, line));
	}

	private void addNewline() {
		if (tokens.isEmpty()) return;
		Token.Kind last = tokens.get(tokens.size() - 1).kind();
		if (last == Token.Kind.NEWLINE || last == Token.Kind.INDENT || last == Token.Kind.DEDENT) return;
		tokens.add(new Token(Token.Kind.NEWLINE, "", null, line));
	}

	/** Reads leading whitespace. False (and the line consumed) when the line is blank or only a comment. */
	private boolean indentation() {
		int start = pos;
		boolean tabs = false, spaces = false;
		while (pos < source.length() && (source.charAt(pos) == ' ' || source.charAt(pos) == '\t')) {
			if (source.charAt(pos) == '\t') tabs = true; else spaces = true;
			pos++;
		}
		if (pos >= source.length() || source.charAt(pos) == '\n' || source.charAt(pos) == '#') {
			while (pos < source.length() && source.charAt(pos) != '\n') pos++;
			if (pos < source.length()) { pos++; line++; }
			return false;
		}
		int width = pos - start;
		if (width > 0) {
			if (tabs && spaces) throw new ScriptError(line, "Indentation mixes tabs and spaces");
			char used = tabs ? '\t' : ' ';
			if (indentChar == 0) indentChar = used;
			else if (indentChar != used)
				throw new ScriptError(line, "Indentation uses " + name(used) + " but this file indents with " + name(indentChar));
		}
		int current = indents.get(indents.size() - 1);
		if (width > current) {
			indents.add(width);
			tokens.add(new Token(Token.Kind.INDENT, "", null, line));
		} else {
			while (width < indents.get(indents.size() - 1)) {
				indents.remove(indents.size() - 1);
				tokens.add(new Token(Token.Kind.DEDENT, "", null, line));
			}
			if (width != indents.get(indents.size() - 1))
				throw new ScriptError(line, "Indentation does not match any outer block");
		}
		return true;
	}

	private static String name(char indent) { return indent == '\t' ? "tabs" : "spaces"; }

	private void number() {
		int start = pos;
		boolean decimal = false;
		while (pos < source.length()) {
			char c = source.charAt(pos);
			if (Character.isDigit(c) || c == '_') pos++;
			else if (c == '.' && !decimal && pos + 1 < source.length() && Character.isDigit(source.charAt(pos + 1))) { decimal = true; pos++; }
			else if (c == '.' && !decimal && (pos + 1 >= source.length() || !Character.isLetter(source.charAt(pos + 1)))) { decimal = true; pos++; }
			else if ((c == 'e' || c == 'E') && pos + 1 < source.length()
					&& (Character.isDigit(source.charAt(pos + 1)) || (source.charAt(pos + 1) == '-' || source.charAt(pos + 1) == '+')
					&& pos + 2 < source.length() && Character.isDigit(source.charAt(pos + 2)))) {
				decimal = true;
				pos += 2;
			} else break;
		}
		String text = source.substring(start, pos);
		String digits = text.replace("_", "");
		Object value;
		try {
			value = decimal ? (Object) Double.parseDouble(digits) : (Object) Long.parseLong(digits);
		} catch (NumberFormatException e) {
			throw new ScriptError(line, "Invalid number " + text);
		}
		tokens.add(new Token(Token.Kind.NUMBER, text, value, line));
	}

	private void string(char quote) {
		int startLine = line;
		boolean triple = source.startsWith(String.valueOf(quote).repeat(3), pos);
		pos += triple ? 3 : 1;
		StringBuilder out = new StringBuilder();
		while (true) {
			if (pos >= source.length()) throw new ScriptError(startLine, "A text in quotes is never closed");
			char c = source.charAt(pos);
			if (triple ? source.startsWith(String.valueOf(quote).repeat(3), pos) : c == quote) {
				pos += triple ? 3 : 1;
				break;
			}
			if (c == '\n') {
				if (!triple) throw new ScriptError(startLine, "A text in quotes is never closed");
				line++;
			}
			if (c == '\\' && pos + 1 < source.length()) {
				char next = source.charAt(pos + 1);
				pos += 2;
				switch (next) {
					case 'n' -> out.append('\n');
					case 't' -> out.append('\t');
					case '\\' -> out.append('\\');
					case '"' -> out.append('"');
					case '\'' -> out.append('\'');
					case '\n' -> line++;
					case 'u' -> {
						if (pos + 4 > source.length()) throw new ScriptError(line, "Incomplete \\u escape");
						try { out.append((char) Integer.parseInt(source.substring(pos, pos + 4), 16)); }
						catch (NumberFormatException e) { throw new ScriptError(line, "Invalid \\u escape"); }
						pos += 4;
					}
					default -> out.append('\\').append(next);
				}
				continue;
			}
			out.append(c);
			pos++;
		}
		tokens.add(new Token(Token.Kind.STRING, out.toString(), out.toString(), startLine));
	}

	private void operator() {
		for (String op : OPERATORS) {
			if (source.startsWith(op, pos)) {
				pos += op.length();
				if (op.equals("(") || op.equals("[") || op.equals("{")) depth++;
				if (op.equals(")") || op.equals("]") || op.equals("}")) {
					if (depth == 0) throw new ScriptError(line, "Unmatched '" + op + "'");
					depth--;
				}
				tokens.add(new Token(Token.Kind.OP, op, null, line));
				return;
			}
		}
		throw new ScriptError(line, "Unexpected character '" + source.charAt(pos) + "'");
	}
}
