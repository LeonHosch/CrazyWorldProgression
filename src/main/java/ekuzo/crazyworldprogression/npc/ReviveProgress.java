package ekuzo.crazyworldprogression.npc;

/** Revive progress as shown on the action bar. */
public final class ReviveProgress {
    private ReviveProgress() { }

    /** How far along (0 to 100) after {@code held} of {@code needed} ticks. */
    public static int percent(long held, int needed) {
        if (needed <= 0) return 100;
        return (int) Math.max(0, Math.min(100, held * 100 / needed));
    }

    /** A ten-step bar such as [■■■■□□□□□□] 40%. */
    public static String bar(int percent) {
        int filled = Math.max(0, Math.min(10, percent / 10));
        return "[" + "■".repeat(filled) + "□".repeat(10 - filled) + "] " + percent + "%";
    }
}
