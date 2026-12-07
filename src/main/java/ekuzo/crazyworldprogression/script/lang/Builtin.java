package ekuzo.crazyworldprogression.script.lang;

/** A named native function, as registered by the language or the game. */
public record Builtin(String name, NativeFunction function) { }
