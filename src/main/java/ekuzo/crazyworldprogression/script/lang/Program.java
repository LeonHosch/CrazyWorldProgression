package ekuzo.crazyworldprogression.script.lang;

/** A parsed and compiled script file. Immutable; one program can back many {@link ScriptInstance}s. */
public record Program(String id, Ast.ScriptModule module, Code code) {
	/** Parses and compiles source; throws {@link ScriptError} with the line on any problem. */
	public static Program compile(String source) {
		Ast.ScriptModule module = Parser.parse(source);
		return new Program(module.id(), module, Compiler.module(module));
	}
}
