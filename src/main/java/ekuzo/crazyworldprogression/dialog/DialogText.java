package ekuzo.crazyworldprogression.dialog;

/** Text helpers of dialogs that need no server: placeholders and stored variable values. */
public final class DialogText {
    private DialogText() { }

    /** Replaces {player} and {npc} in a dialog line. */
    public static String fill(String text, String player, String npc) {
        return text.replace("{player}", player).replace("{npc}", npc);
    }

    /** A stored variable as the script sees it: whole numbers and decimals come back as numbers, True/False as truth. */
    public static Object parse(String value) {
        if (value.equals("True")) return true;
        if (value.equals("False")) return false;
        if (value.matches("-?\\d{1,18}")) return Long.parseLong(value);
        if (value.matches("-?\\d+\\.\\d+")) return Double.parseDouble(value);
        return value;
    }
}
