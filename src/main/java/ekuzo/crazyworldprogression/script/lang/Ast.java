package ekuzo.crazyworldprogression.script.lang;

import java.util.List;

/** The syntax tree the parser builds. Every node carries its source line. */
public final class Ast {
	private Ast() { }

	public sealed interface Expr permits Const, Name, Binary, Unary, Not, BoolOp, Compare, Call, Index, Attr, ListLit,
			DictLit, ListComp, IfExpr {
		int line();
	}
	public record Const(Object value, int line) implements Expr { }
	public record Name(String id, int line) implements Expr { }
	/** {@code op}: + - * / // % ** */
	public record Binary(String op, Expr left, Expr right, int line) implements Expr { }
	/** {@code op}: - + */
	public record Unary(String op, Expr operand, int line) implements Expr { }
	public record Not(Expr operand, int line) implements Expr { }
	public record BoolOp(boolean and, List<Expr> values, int line) implements Expr { }
	/** A chain {@code left op1 right1 op2 right2 ...}; ops: == != < <= > >= in "not in" is "is not". */
	public record Compare(Expr left, List<String> ops, List<Expr> rights, int line) implements Expr { }
	public record Call(Expr function, List<Expr> args, List<String> keywords, List<Expr> keywordValues, int line) implements Expr { }
	public record Index(Expr target, Expr index, int line) implements Expr { }
	public record Attr(Expr target, String name, int line) implements Expr { }
	public record ListLit(List<Expr> items, int line) implements Expr { }
	public record DictLit(List<Expr> keys, List<Expr> values, int line) implements Expr { }
	public record ListComp(Expr element, List<String> targets, Expr iterable, Expr condition, int line) implements Expr { }
	public record IfExpr(Expr condition, Expr then, Expr otherwise, int line) implements Expr { }

	public sealed interface Stmt permits ExprStmt, Assign, AugAssign, If, While, For, Def, Return, Break, Continue, Pass,
			Global {
		int line();
	}
	public record ExprStmt(Expr expr, int line) implements Stmt { }
	/** {@code targets}: a Name or Index, or several Names to unpack a list. */
	public record Assign(List<Expr> targets, Expr value, int line) implements Stmt { }
	public record AugAssign(Expr target, String op, Expr value, int line) implements Stmt { }
	/** elif chains become nested Ifs in {@code otherwise}. */
	public record If(Expr condition, List<Stmt> body, List<Stmt> otherwise, int line) implements Stmt { }
	/**
	 * {@code maxIterations} is non-null for the older {@code while cond, max_iterations=N:} form: such a loop yields
	 * until the next server tick after every iteration and cancels the run past N iterations, as MobForge loops did.
	 */
	public record While(Expr condition, Expr maxIterations, List<Stmt> body, int line) implements Stmt { }
	public record For(List<String> targets, Expr iterable, List<Stmt> body, int line) implements Stmt { }
	public record Def(String name, List<String> params, List<Expr> defaults, List<Stmt> body, List<Expr> decorators,
	                  int line) implements Stmt { }
	public record Return(Expr value, int line) implements Stmt { }
	public record Break(int line) implements Stmt { }
	public record Continue(int line) implements Stmt { }
	public record Pass(int line) implements Stmt { }
	public record Global(List<String> names, int line) implements Stmt { }

	/** A whole file: its {@code script <id>} name (empty when the file has none) and its top-level statements. */
	public record ScriptModule(String id, List<Stmt> body) { }
}
