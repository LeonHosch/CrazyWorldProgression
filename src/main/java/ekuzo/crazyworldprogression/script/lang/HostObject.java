package ekuzo.crazyworldprogression.script.lang;

/** A game object a script can hold, such as a player or an NPC. Scripts read its fields with {@code obj.name}. */
public interface HostObject {
	/** The field's value; throw {@link ScriptError} (line 0) when there is no such field. */
	Object attribute(String name);

	/** The type name scripts see in error messages, such as {@code player}. */
	String typeName();
}
