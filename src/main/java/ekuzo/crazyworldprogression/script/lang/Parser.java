package ekuzo.crazyworldprogression.script.lang;

import ekuzo.crazyworldprogression.script.lang.Ast.*;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Recursive-descent parser for the script language, a small Python subset. */
public final class Parser {
	private static final Pattern HEADER = Pattern.compile("script\\s+([^\\s#]+)\\s*(#.*)?");
	private static final Pattern ID = Pattern.compile("[a-z0-9_-]+");
	static final Set<String> KEYWORDS = Set.of("if", "elif", "else", "while", "for", "in", "def", "return", "break",
			"continue", "pass", "and", "or", "not", "True", "False", "None", "true", "false", "null", "global", "is");
	private static final Set<String> UNSUPPORTED = Set.of("import", "class", "try", "except", "finally", "with",
			"lambda", "yield", "async", "await", "del", "raise", "assert", "nonlocal");
	private final List<Token> tokens;
	private int pos;
	private int functionDepth;
	private int loopDepth;

	private Parser(List<Token> tokens) { this.tokens = tokens; }

	/** Parses a whole file. The first code line may be {@code script <id>}. */
	public static ScriptModule parse(String source) {
		if (source == null) throw new ScriptError(0, "No script source");
		if (source.length() > 1_000_000) throw new ScriptError(0, "Script source is too large");
		String id = "";
		String[] lines = source.split("\r?\n|\r", -1);
		for (int i = 0; i < lines.length; i++) {
			String text = lines[i].strip();
			if (text.isEmpty() || text.startsWith("#")) continue;
			Matcher header = HEADER.matcher(text);
			if (header.matches()) {
				if (!lines[i].startsWith("script")) throw new ScriptError(i + 1, "script <id> must not be indented");
				id = header.group(1);
				if (!ID.matcher(id).matches())
					throw new ScriptError(i + 1, "Script ID must use lowercase letters, numbers, _ or -");
				lines[i] = "";
				source = String.join("\n", lines);
			}
			break;
		}
		Parser parser = new Parser(Lexer.tokenize(source));
		List<Stmt> body = new ArrayList<>();
		while (!parser.peek().kind().equals(Token.Kind.EOF)) parser.statement(body);
		return new ScriptModule(id, List.copyOf(body));
	}

	/** Parses one expression, for example a condition written in a text field. */
	public static Expr parseExpression(String source) {
		Parser parser = new Parser(Lexer.tokenize(source.strip()));
		Expr expr = parser.expression();
		if (parser.peek().kind() == Token.Kind.NEWLINE) parser.pos++;
		if (parser.peek().kind() != Token.Kind.EOF) throw parser.error("Unexpected " + parser.peek());
		return expr;
	}

	// ---- statements ----

	private void statement(List<Stmt> out) {
		Token token = peek();
		if (token.kind() == Token.Kind.INDENT) throw error("Unexpected indentation");
		if (token.kind() == Token.Kind.NAME && UNSUPPORTED.contains(token.text()))
			throw error("'" + token.text() + "' is not supported in scripts");
		if (token.keyword("if")) { out.add(ifStatement()); return; }
		if (token.keyword("while")) { out.add(whileStatement()); return; }
		if (token.keyword("for")) { out.add(forStatement()); return; }
		if (token.keyword("def") || token.op("@")) { out.add(def()); return; }
		if (token.keyword("elif") || token.keyword("else")) throw error("'" + token.text() + "' without a matching if");
		simpleStatements(out);
	}

	/** One line of simple statements, separated by {@code ;}. */
	private void simpleStatements(List<Stmt> out) {
		out.add(simple());
		while (accept("op", ";")) {
			if (peek().kind() == Token.Kind.NEWLINE) break;
			out.add(simple());
		}
		expectNewline();
	}

	private Stmt simple() {
		Token token = peek();
		int line = token.line();
		if (token.keyword("pass")) { pos++; return new Pass(line); }
		if (token.keyword("break")) {
			pos++;
			if (loopDepth == 0) throw new ScriptError(line, "break outside a loop");
			return new Break(line);
		}
		if (token.keyword("continue")) {
			pos++;
			if (loopDepth == 0) throw new ScriptError(line, "continue outside a loop");
			return new Continue(line);
		}
		if (token.keyword("return")) {
			pos++;
			if (functionDepth == 0) throw new ScriptError(line, "return outside a function");
			Expr value = atLineEnd() ? null : expression();
			return new Return(value, line);
		}
		if (token.keyword("global")) {
			pos++;
			List<String> names = new ArrayList<>();
			do names.add(name()); while (accept("op", ","));
			return new Global(List.copyOf(names), line);
		}
		Expr first = expression();
		if (peek().op(",") && !atLineEnd()) {
			// a, b = [1, 2]
			List<Expr> targets = new ArrayList<>(List.of(first));
			while (accept("op", ",")) targets.add(expression());
			expect("=");
			for (Expr target : targets)
				if (!(target instanceof Name)) throw new ScriptError(line, "Only names can be unpacked");
			return new Assign(List.copyOf(targets), expression(), line);
		}
		if (accept("op", "=")) {
			checkTarget(first);
			Expr value = expression();
			if (peek().op("=")) throw error("Chained assignment is not supported");
			return new Assign(List.of(first), value, line);
		}
		for (String op : List.of("+=", "-=", "*=", "/=", "//=", "%=", "**=")) {
			if (accept("op", op)) {
				checkTarget(first);
				return new AugAssign(first, op.substring(0, op.length() - 1), expression(), line);
			}
		}
		return new ExprStmt(first, line);
	}

	private static void checkTarget(Expr target) {
		if (!(target instanceof Name) && !(target instanceof Index))
			throw new ScriptError(target.line(), "Cannot assign to this expression");
	}

	private Stmt ifStatement() {
		int line = next().line();
		Expr condition = expression();
		List<Stmt> body = block();
		List<Stmt> otherwise = List.of();
		if (peek().keyword("elif")) otherwise = List.of(ifStatement());
		else if (accept("name", "else")) otherwise = block();
		return new If(condition, body, otherwise, line);
	}

	private Stmt whileStatement() {
		int line = next().line();
		Expr condition = expression();
		Expr max = null;
		if (accept("op", ",")) {
			Token key = next();
			if (!key.keyword("max_iterations")) throw new ScriptError(key.line(), "Expected max_iterations= after the while condition");
			expect("=");
			max = expression();
		}
		loopDepth++;
		List<Stmt> body = block();
		loopDepth--;
		if (peek().keyword("else")) throw error("while ... else is not supported");
		return new While(condition, max, body, line);
	}

	private Stmt forStatement() {
		int line = next().line();
		List<String> targets = new ArrayList<>();
		do targets.add(name()); while (accept("op", ","));
		Token in = next();
		if (!in.keyword("in")) throw new ScriptError(in.line(), "Expected 'in' in the for loop");
		Expr iterable = expression();
		loopDepth++;
		List<Stmt> body = block();
		loopDepth--;
		if (peek().keyword("else")) throw error("for ... else is not supported");
		return new For(List.copyOf(targets), iterable, body, line);
	}

	private Stmt def() {
		List<Expr> decorators = new ArrayList<>();
		while (accept("op", "@")) {
			decorators.add(expression());
			expectNewline();
		}
		Token keyword = next();
		if (!keyword.keyword("def")) throw new ScriptError(keyword.line(), "Expected def after a decorator");
		int line = keyword.line();
		if (functionDepth > 0) throw new ScriptError(line, "Functions can only be defined at the top level of a script");
		String name = name();
		expect("(");
		List<String> params = new ArrayList<>();
		List<Expr> defaults = new ArrayList<>();
		while (!peek().op(")")) {
			String param = name();
			if (params.contains(param)) throw new ScriptError(line, "Parameter " + param + " is named twice");
			params.add(param);
			if (accept("op", "=")) defaults.add(expression());
			else if (!defaults.isEmpty()) throw new ScriptError(line, "Parameter " + param + " needs a default value like the ones before it");
			if (!accept("op", ",")) break;
		}
		expect(")");
		functionDepth++;
		int outerLoops = loopDepth;
		loopDepth = 0;
		List<Stmt> body = block();
		loopDepth = outerLoops;
		functionDepth--;
		return new Def(name, List.copyOf(params), List.copyOf(defaults), body, List.copyOf(decorators), line);
	}

	/** {@code :} followed by an indented block, or by simple statements on the same line. */
	private List<Stmt> block() {
		expect(":");
		List<Stmt> body = new ArrayList<>();
		if (peek().kind() != Token.Kind.NEWLINE) {
			simpleStatements(body);
			return List.copyOf(body);
		}
		pos++;
		if (peek().kind() != Token.Kind.INDENT) throw error("Expected an indented block");
		pos++;
		while (peek().kind() != Token.Kind.DEDENT && peek().kind() != Token.Kind.EOF) statement(body);
		accept(Token.Kind.DEDENT);
		return List.copyOf(body);
	}

	// ---- expressions ----

	Expr expression() {
		Expr value = or();
		if (peek().keyword("if") && !atStatementIf()) {
			int line = next().line();
			Expr condition = or();
			Token keyword = next();
			if (!keyword.keyword("else")) throw new ScriptError(keyword.line(), "Expected else in the conditional expression");
			return new IfExpr(condition, value, expression(), line);
		}
		return value;
	}

	/** In a list comprehension the {@code if} belongs to the comprehension, handled by the caller. */
	private boolean comprehensionIf;
	private boolean atStatementIf() { return comprehensionIf; }

	private Expr or() {
		Expr first = and();
		if (!peek().keyword("or")) return first;
		List<Expr> values = new ArrayList<>(List.of(first));
		while (accept("name", "or")) values.add(and());
		return new BoolOp(false, List.copyOf(values), first.line());
	}

	private Expr and() {
		Expr first = not();
		if (!peek().keyword("and")) return first;
		List<Expr> values = new ArrayList<>(List.of(first));
		while (accept("name", "and")) values.add(not());
		return new BoolOp(true, List.copyOf(values), first.line());
	}

	private Expr not() {
		if (peek().keyword("not")) {
			int line = next().line();
			return new Not(not(), line);
		}
		return comparison();
	}

	private Expr comparison() {
		Expr left = arith();
		List<String> ops = new ArrayList<>();
		List<Expr> rights = new ArrayList<>();
		while (true) {
			Token token = peek();
			String op = null;
			if (token.kind() == Token.Kind.OP && Set.of("==", "!=", "<", "<=", ">", ">=").contains(token.text())) {
				op = token.text();
				pos++;
			} else if (token.keyword("in")) {
				op = "in";
				pos++;
			} else if (token.keyword("not") && peekAt(1).keyword("in")) {
				op = "not in";
				pos += 2;
			} else if (token.keyword("is")) {
				pos++;
				op = accept("name", "not") ? "is not" : "is";
			}
			if (op == null) break;
			ops.add(op);
			rights.add(arith());
		}
		return ops.isEmpty() ? left : new Compare(left, List.copyOf(ops), List.copyOf(rights), left.line());
	}

	private Expr arith() {
		Expr left = term();
		while (peek().op("+") || peek().op("-")) {
			Token op = next();
			left = new Binary(op.text(), left, term(), op.line());
		}
		return left;
	}

	private Expr term() {
		Expr left = factor();
		while (peek().op("*") || peek().op("/") || peek().op("//") || peek().op("%")) {
			Token op = next();
			left = new Binary(op.text(), left, factor(), op.line());
		}
		return left;
	}

	private Expr factor() {
		if (peek().op("-") || peek().op("+")) {
			Token op = next();
			Expr operand = factor();
			if (op.text().equals("-") && operand instanceof Const constant && constant.value() instanceof Number number)
				return new Const(number instanceof Long value ? (Object) (-value) : (Object) (-number.doubleValue()), op.line());
			return new Unary(op.text(), operand, op.line());
		}
		return power();
	}

	private Expr power() {
		Expr base = postfix();
		if (peek().op("**")) {
			Token op = next();
			return new Binary("**", base, factor(), op.line());
		}
		return base;
	}

	private Expr postfix() {
		Expr expr = atom();
		while (true) {
			Token token = peek();
			if (token.op("(")) {
				pos++;
				expr = call(expr, token.line());
			} else if (token.op("[")) {
				pos++;
				Expr index = expression();
				if (peek().op(":")) throw error("Slices are not supported");
				expect("]");
				expr = new Index(expr, index, token.line());
			} else if (token.op(".")) {
				pos++;
				expr = new Attr(expr, name(), token.line());
			} else {
				return expr;
			}
		}
	}

	private Expr call(Expr function, int line) {
		List<Expr> args = new ArrayList<>();
		List<String> keywords = new ArrayList<>();
		List<Expr> values = new ArrayList<>();
		while (!peek().op(")")) {
			if (peek().kind() == Token.Kind.NAME && peekAt(1).op("=")) {
				String keyword = next().text();
				pos++;
				if (keywords.contains(keyword)) throw error("Input " + keyword + " is given twice");
				keywords.add(keyword);
				values.add(expression());
			} else {
				if (!keywords.isEmpty()) throw error("Positional inputs must come before named inputs");
				args.add(expression());
			}
			if (!accept("op", ",")) break;
		}
		expect(")");
		return new Call(function, List.copyOf(args), List.copyOf(keywords), List.copyOf(values), line);
	}

	private Expr atom() {
		Token token = next();
		int line = token.line();
		switch (token.kind()) {
			case NUMBER: return new Const(token.value(), line);
			case STRING: {
				StringBuilder text = new StringBuilder((String) token.value());
				while (peek().kind() == Token.Kind.STRING) text.append((String) next().value());
				return new Const(text.toString(), line);
			}
			case NAME: {
				switch (token.text()) {
					// true/false/null as well: MobForge scripts have always written them in lowercase.
					case "True", "true": return new Const(Boolean.TRUE, line);
					case "False", "false": return new Const(Boolean.FALSE, line);
					case "None", "null": return new Const(null, line);
					default:
						if (KEYWORDS.contains(token.text())) throw new ScriptError(line, "Unexpected '" + token.text() + "'");
						return new Name(token.text(), line);
				}
			}
			case OP: {
				if (token.text().equals("(")) {
					if (accept("op", ")")) return new ListLit(List.of(), line);
					Expr inner = expression();
					if (peek().op(",")) {
						List<Expr> items = new ArrayList<>(List.of(inner));
						while (accept("op", ",") && !peek().op(")")) items.add(expression());
						expect(")");
						return new ListLit(List.copyOf(items), line);
					}
					expect(")");
					return inner;
				}
				if (token.text().equals("[")) return list(line);
				if (token.text().equals("{")) return dict(line);
				break;
			}
			default:
				break;
		}
		throw new ScriptError(line, "Unexpected " + token);
	}

	private Expr list(int line) {
		if (accept("op", "]")) return new ListLit(List.of(), line);
		boolean outer = comprehensionIf;
		comprehensionIf = false;
		Expr first = expression();
		if (peek().keyword("for")) {
			pos++;
			List<String> targets = new ArrayList<>();
			do targets.add(name()); while (accept("op", ","));
			Token in = next();
			if (!in.keyword("in")) throw new ScriptError(in.line(), "Expected 'in' in the list expression");
			comprehensionIf = true;
			Expr iterable = or();
			Expr condition = null;
			if (accept("name", "if")) condition = or();
			comprehensionIf = outer;
			expect("]");
			return new ListComp(first, List.copyOf(targets), iterable, condition, line);
		}
		comprehensionIf = outer;
		List<Expr> items = new ArrayList<>(List.of(first));
		while (accept("op", ",") && !peek().op("]")) items.add(expression());
		expect("]");
		return new ListLit(List.copyOf(items), line);
	}

	private Expr dict(int line) {
		List<Expr> keys = new ArrayList<>();
		List<Expr> values = new ArrayList<>();
		while (!peek().op("}")) {
			keys.add(expression());
			expect(":");
			values.add(expression());
			if (!accept("op", ",")) break;
		}
		expect("}");
		return new DictLit(List.copyOf(keys), List.copyOf(values), line);
	}

	// ---- helpers ----

	private Token peek() { return tokens.get(pos); }
	private Token peekAt(int offset) { return tokens.get(Math.min(pos + offset, tokens.size() - 1)); }
	private Token next() {
		Token token = tokens.get(pos);
		if (token.kind() != Token.Kind.EOF) pos++;
		return token;
	}

	private boolean atLineEnd() {
		Token.Kind kind = peek().kind();
		return kind == Token.Kind.NEWLINE || kind == Token.Kind.EOF || peek().op(";");
	}

	private boolean accept(String kind, String text) {
		Token token = peek();
		boolean matches = kind.equals("op") ? token.op(text) : token.keyword(text);
		if (matches) pos++;
		return matches;
	}

	private void accept(Token.Kind kind) { if (peek().kind() == kind) pos++; }

	private void expect(String op) {
		Token token = peek();
		if (!token.op(op)) throw new ScriptError(token.line(), "Expected '" + op + "' but found " + token);
		pos++;
	}

	private void expectNewline() {
		Token token = peek();
		if (token.kind() == Token.Kind.NEWLINE) { pos++; return; }
		if (token.kind() == Token.Kind.EOF || token.kind() == Token.Kind.DEDENT) return;
		throw new ScriptError(token.line(), "Unexpected " + token);
	}

	private String name() {
		Token token = next();
		if (token.kind() != Token.Kind.NAME || KEYWORDS.contains(token.text()))
			throw new ScriptError(token.line(), "Expected a name but found " + token);
		return token.text();
	}

	private ScriptError error(String message) { return new ScriptError(peek().line(), message); }
}
