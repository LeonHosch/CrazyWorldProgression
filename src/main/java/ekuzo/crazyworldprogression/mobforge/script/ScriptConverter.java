package ekuzo.crazyworldprogression.mobforge.script;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Rewrites a script in the older step format into the Python-style language: tabs instead of four spaces,
 * {@code elif} instead of an {@code else:} that only holds another if, {@code ${...}} conditions as check functions,
 * and the first input of a command without its name ({@code wait("2s")}). Comments and blank lines are kept. A
 * {@code while} keeps its tick-per-round behaviour through {@code max_iterations} (1000 when none was written, the
 * older default). Encounters before a raid checkpoint are skipped with {@code if checkpoint < n:}. The result runs
 * the same commands in the same order.
 */
public final class ScriptConverter {
	private static final Pattern WRAPPED = Pattern.compile("\\$\\{\\s*([a-z][a-z0-9_]*)\\.([a-z0-9_:/.-]+?)"
			+ "(?:\\s*(<=|>=|==|!=|<|>)\\s*([^}]+?))?\\s*}");
	private static final Pattern COMPARED = Pattern.compile("\\b([a-z_]+)\\(([^()]*)\\)\\s*(<=|>=|==|!=|<|>)\\s*"
			+ "(true|false|[A-Za-z_][A-Za-z0-9_./-]*)(?![A-Za-z0-9_(\"'])");
	private static final Pattern COMMAND = Pattern.compile("([a-z][a-z0-9_]*)\\(\\s*([a-z_]+)\\s*=(?!=)");
	/** Checks that give true/false in the new language. */
	private static final Set<String> FLAGS = Set.of("powered", "platform_active", "running", "dead");
	private static final Set<String> HANDLE_FIELDS = Set.of("dead", "alive", "health_percent", "phase");

	private ScriptConverter() { }

	private static final class Node {
		final String code, comment;
		final boolean blank;
		final List<Node> children = new ArrayList<>();
		Node(String code, String comment, boolean blank) { this.code = code; this.comment = comment; this.blank = blank; }
		boolean isCode() { return !code.isEmpty(); }
		Node with(String newCode, String newComment) {
			Node copy = new Node(newCode, newComment, false);
			copy.children.addAll(children);
			return copy;
		}
	}

	private record Pending(Node node, int depth) { }

	public static String convert(String source) {
		String[] lines = source.split("\\R", -1);
		Node root = new Node("", "", false);
		List<Node> stack = new ArrayList<>();
		stack.add(root);
		List<Pending> waiting = new ArrayList<>();
		for (String line : lines) {
			int spaces = 0;
			while (spaces < line.length() && line.charAt(spaces) == ' ') spaces++;
			String rest = line.substring(spaces);
			String code = stripComment(rest);
			String comment = rest.substring(code.length());
			code = code.strip();
			if (code.isEmpty()) {
				waiting.add(new Pending(new Node("", comment.strip(), comment.isBlank()), spaces / 4));
				continue;
			}
			int depth = spaces / 4;
			// Comments indented deeper than this line stay at the end of the block they were written in.
			List<Pending> later = new ArrayList<>();
			for (Pending pending : waiting) {
				if (pending.depth > depth && !pending.node.blank) {
					int level = Math.min(pending.depth, stack.size() - 1);
					stack.get(level).children.add(pending.node);
				} else later.add(pending);
			}
			while (stack.size() > depth + 1) stack.remove(stack.size() - 1);
			Node container = stack.get(stack.size() - 1);
			for (Pending pending : later) container.children.add(pending.node);
			waiting.clear();
			Node node = new Node(code, comment, false);
			container.children.add(node);
			if (code.endsWith(":") && !code.startsWith("script ")) stack.add(node);
		}
		for (Pending pending : waiting) root.children.add(pending.node);
		collapse(root);
		guardCheckpoints(root);
		StringBuilder out = new StringBuilder();
		emit(root.children, 0, out);
		// The split above keeps one empty piece per line end; emit wrote one line per piece.
		if (out.length() > 0 && out.charAt(out.length() - 1) == '\n') out.setLength(out.length() - 1);
		return out.toString();
	}

	/**
	 * Raid checkpoints: an older script resumed after its n-th encounter_end skipped everything before it. The new
	 * script sees the number of finished encounters as {@code checkpoint}, so each encounter goes into
	 * {@code if checkpoint < n:}.
	 */
	private static void guardCheckpoints(Node root) {
		List<Node> items = root.children;
		for (Node item : items)
			for (Node child : item.children)
				if (containsEncounterEnd(child))
					throw new IllegalArgumentException("encounter_end inside if or while cannot be converted: "
							+ "raid checkpoints would resume at a different place");
		List<Node> result = new ArrayList<>();
		Node segment = null;
		int encounter = 0;
		int ends = (int) items.stream().filter(ScriptConverter::isEncounterEnd).count();
		for (Node item : items) {
			if (item.code.startsWith("script ") || encounter == ends) {
				result.add(item);
				continue;
			}
			if (segment == null) {
				segment = new Node("if checkpoint < " + (encounter + 1) + ":", "", false);
				result.add(segment);
			}
			segment.children.add(item);
			if (isEncounterEnd(item)) {
				encounter++;
				segment = null;
			}
		}
		items.clear();
		items.addAll(result);
	}

	private static boolean isEncounterEnd(Node node) {
		return node.code.startsWith("encounter_end(") || node.code.equals("encounter_end");
	}

	private static boolean containsEncounterEnd(Node node) {
		if (isEncounterEnd(node)) return true;
		for (Node child : node.children) if (containsEncounterEnd(child)) return true;
		return false;
	}

	/** else: holding only another if (and its else) becomes elif. */
	private static void collapse(Node container) {
		for (Node child : container.children) collapse(child);
		List<Node> items = container.children;
		for (int i = 0; i + 1 < items.size(); i++) {
			Node test = items.get(i), otherwise = items.get(i + 1);
			if (!(test.code.startsWith("if ") || test.code.startsWith("elif "))) continue;
			if (!otherwise.code.equals("else:") || !otherwise.comment.isBlank()) continue;
			List<Node> body = otherwise.children;
			if (body.isEmpty() || !body.get(0).code.startsWith("if ")) continue;
			if (body.size() > 2 || body.size() == 2 && !body.get(1).code.equals("else:")) continue;
			Node inner = body.get(0);
			items.set(i + 1, inner.with("el" + inner.code, inner.comment));
			if (body.size() == 2) items.add(i + 2, body.get(1));
		}
	}

	private static void emit(List<Node> nodes, int depth, StringBuilder out) {
		for (Node node : nodes) {
			if (node.isCode()) {
				out.append("\t".repeat(depth)).append(rewrite(node.code)).append(node.comment).append('\n');
				emit(node.children, depth + 1, out);
			} else if (node.blank) {
				out.append('\n');
			} else {
				out.append("\t".repeat(depth)).append(node.comment).append('\n');
			}
		}
	}

	private static String rewrite(String code) {
		if (code.startsWith("script ") || code.equals("else:")) return code;
		if (code.startsWith("if ")) return "if " + condition(code.substring(3, code.length() - 1).strip()) + ":";
		if (code.startsWith("elif ")) return "elif " + condition(code.substring(5, code.length() - 1).strip()) + ":";
		if (code.startsWith("while ")) {
			String header = code.substring(6, code.length() - 1).strip();
			int comma = lastTopLevelComma(header);
			String limit = "1000";
			if (comma >= 0) {
				limit = header.substring(comma + 1).strip().substring("max_iterations=".length()).strip();
				header = header.substring(0, comma).strip();
			}
			return "while " + condition(header) + ", max_iterations=" + limit + ":";
		}
		Matcher call = COMMAND.matcher(code);
		if (call.lookingAt() && call.group(2).equals(ScriptCommands.firstInput(call.group(1))))
			return call.group(1) + "(" + code.substring(call.end()).stripLeading();
		return code;
	}

	/** An older condition as an expression of the new language. */
	static String condition(String condition) {
		Matcher wrapped = WRAPPED.matcher(condition);
		StringBuilder out = new StringBuilder();
		while (wrapped.find()) {
			String first = wrapped.group(1), second = wrapped.group(2);
			String call;
			if (HANDLE_FIELDS.contains(second)) call = second + "(\"" + first + "\")";
			else call = switch (first) {
				case "box" -> "players_in";
				case "portal" -> "portal_used";
				case "redstone" -> "powered";
				default -> first;
			} + "(\"" + second + "\")";
			String text = wrapped.group(3) == null ? call : call + " " + wrapped.group(3) + " " + wrapped.group(4).strip();
			wrapped.appendReplacement(out, Matcher.quoteReplacement(text));
		}
		wrapped.appendTail(out);
		Matcher compared = COMPARED.matcher(out.toString());
		StringBuilder result = new StringBuilder();
		while (compared.find()) {
			String name = compared.group(1), args = compared.group(2), op = compared.group(3), value = compared.group(4);
			String call = name + "(" + args + ")";
			String text;
			if (value.equals("true") || value.equals("false")) {
				boolean expected = value.equals("true");
				if (FLAGS.contains(name) && (op.equals("==") || op.equals("!="))) {
					boolean positive = op.equals("==") == expected;
					text = positive ? call : "not " + call;
				} else {
					text = call + " " + op + " " + (expected ? "1" : "0");
				}
			} else if (value.matches("-?[0-9.]+")) {
				text = compared.group();
			} else {
				text = call + " " + op + " \"" + value + "\"";
			}
			compared.appendReplacement(result, Matcher.quoteReplacement(text));
		}
		compared.appendTail(result);
		return result.toString();
	}

	private static String stripComment(String line) {
		boolean quoted = false, escaped = false;
		char quote = 0;
		for (int i = 0; i < line.length(); i++) {
			char c = line.charAt(i);
			if (escaped) { escaped = false; continue; }
			if (c == '\\' && quoted) { escaped = true; continue; }
			if (quoted && c == quote) { quoted = false; continue; }
			if (!quoted && (c == '"' || c == '\'')) { quoted = true; quote = c; continue; }
			if (!quoted && c == '#') {
				int start = i;
				while (start > 0 && Character.isWhitespace(line.charAt(start - 1))) start--;
				return line.substring(0, start);
			}
		}
		return line;
	}

	private static int lastTopLevelComma(String text) {
		int depth = 0, last = -1;
		char quote = 0;
		for (int i = 0; i < text.length(); i++) {
			char c = text.charAt(i);
			if (quote != 0) {
				if (c == '\\') i++;
				else if (c == quote) quote = 0;
				continue;
			}
			if (c == '"' || c == '\'') quote = c;
			else if (c == '(' || c == '[' || c == '{') depth++;
			else if (c == ')' || c == ']' || c == '}') depth--;
			else if (c == ',' && depth == 0) last = i;
		}
		return last;
	}
}
