package ekuzo.crazyworldprogression.script.lang;

/** A parsed and compiled script file. Immutable; one program can back many {@link ScriptInstance}s. */
public record Program(String id, Ast.ScriptModule module, Code code) {
	/** Parses and compiles source; throws {@link ScriptError} with the line on any problem. */
	public static Program compile(String source) {
		Ast.ScriptModule module = Parser.parse(source);
		return new Program(module.id(), module, Compiler.module(module));
	}

	/**
	 * The same script with only its {@code def}s at the top level, so running it defines the functions without
	 * running the script's own code (for calling one function, for example from a dialog).
	 */
	public Program library() {
		java.util.List<Ast.Stmt> defs = module.body().stream().filter(stmt -> stmt instanceof Ast.Def).toList();
		Ast.ScriptModule library = new Ast.ScriptModule(module.id(), defs);
		return new Program(id, library, Compiler.module(library));
	}
}
