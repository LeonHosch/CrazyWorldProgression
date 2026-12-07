package ekuzo.crazyworldprogression.script.lang;

/**
 * Compiled bytecode of a module body or a function. Instructions are pairs (op, arg) in {@link #code}; {@link #lines}
 * holds the source line of each pair.
 */
public record Code(String name, int[] code, int[] lines, Object[] constants, String[] names, String[] localNames,
                   int paramCount, CallShape[] calls, int loopSlots, int firstLine) {
	/** Positional count and keyword names of one call site. */
	public record CallShape(int positional, String[] keywords) { }

	public int size() { return code.length / 2; }
	public int line(int instruction) { return instruction >= 0 && instruction < lines.length ? lines[instruction] : firstLine; }

	// Opcodes
	static final int CONST = 1, LOAD_LOCAL = 2, STORE_LOCAL = 3, LOAD_GLOBAL = 4, STORE_GLOBAL = 5, POP = 6, DUP = 7,
			ROT3 = 8, BINARY = 9, NEG = 10, POS = 11, NOT = 12, COMPARE = 13, JUMP = 14, JUMP_IF_FALSE = 15,
			JUMP_IF_FALSE_OR_POP = 16, JUMP_IF_TRUE_OR_POP = 17, CALL = 18, BUILD_LIST = 19, BUILD_DICT = 20, INDEX = 21,
			STORE_INDEX = 22, ATTR = 23, GET_ITER = 24, FOR_ITER = 25, UNPACK = 26, RETURN = 27, LIST_APPEND = 28,
			MAKE_FUNCTION = 29, LOOP_INIT = 30, LOOP_COUNT = 31, LOOP_YIELD = 32, ROT2 = 33;

	static final String[] BINARY_OPS = {"+", "-", "*", "/", "//", "%", "**"};
	static final String[] COMPARE_OPS = {"==", "!=", "<", "<=", ">", ">=", "in", "not in", "is", "is not"};
}
