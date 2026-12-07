package ekuzo.crazyworldprogression.mobforge.script;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class CodeFoldsTest {
    private static final String SOURCE = String.join("\n",
            "script test",
            "if var(\"a\") == 1:  # check",
            "    say(text=\"one\")",
            "    while var(\"b\") < 3:",
            "        wait(ticks=1)",
            "",
            "    say(text=\"two\")",
            "else:",
            "    say(text=\"three\")",
            "say(text=\"end\")");

    @Test
    void foldingHidesTheBodyAndKeepsTheSource() {
        CodeFolds folds = new CodeFolds();
        folds.reset(SOURCE);
        assertTrue(folds.foldable(1));
        assertTrue(folds.foldable(3));
        assertTrue(folds.foldable(7));
        assertFalse(folds.foldable(0));
        assertFalse(folds.foldable(2));
        assertTrue(folds.toggle(1, 0) >= 0);
        assertEquals(String.join("\n", "script test", "if var(\"a\") == 1:  # check", "else:",
                "    say(text=\"three\")", "say(text=\"end\")"), folds.display());
        assertEquals(SOURCE, folds.source());
        assertEquals(5, folds.hiddenAfter(1));
        assertEquals(8, folds.fileLine(2));
        assertEquals(10, folds.fileLine(4));
        folds.toggle(1, 0);
        assertEquals(SOURCE, folds.display());
        assertFalse(folds.hasFolds());
    }

    @Test
    void innerFoldsAreKeptWhenTheOuterBlockFolds() {
        CodeFolds folds = new CodeFolds();
        folds.reset(SOURCE);
        folds.toggle(3, 0);
        assertEquals(1, folds.hiddenAfter(3));
        folds.toggle(1, 0);
        assertEquals(SOURCE, folds.source());
        folds.toggle(1, 0);
        assertEquals(SOURCE, folds.display());
    }

    @Test
    void cursorMovesWithTheFold() {
        CodeFolds folds = new CodeFolds();
        folds.reset(SOURCE);
        int headerEnd = SOURCE.indexOf("\n", SOURCE.indexOf("if var"));
        assertEquals(headerEnd, folds.toggle(1, SOURCE.indexOf("one")));
        int end = SOURCE.indexOf("say(text=\"end\")");
        CodeFolds other = new CodeFolds();
        other.reset(SOURCE);
        int moved = other.toggle(1, end);
        assertEquals("say(text=\"end\")", other.display().substring(moved));
        assertEquals(end, other.toggle(1, moved));
    }

    @Test
    void editsKeepFoldsAfterTheirHeader() {
        CodeFolds folds = new CodeFolds();
        folds.reset(SOURCE);
        folds.toggle(7, 0);
        // Insert a line above the folded else block.
        String display = folds.display().replace("script test\n", "script test\nsay(text=\"new\")\n");
        folds.edited(display);
        assertEquals(SOURCE.replace("script test\n", "script test\nsay(text=\"new\")\n"), folds.source());
        // Edit the header itself.
        folds.edited(folds.display().replace("else:", "else:  # other"));
        assertTrue(folds.source().contains("else:  # other\n    say(text=\"three\")\nsay(text=\"end\")"));
        // Delete the line below the fold.
        folds.edited(folds.display().replace("\nsay(text=\"end\")", ""));
        assertTrue(folds.source().endsWith("else:  # other\n    say(text=\"three\")"));
    }

    @Test
    void deletingAFoldedHeaderDeletesItsBody() {
        CodeFolds folds = new CodeFolds();
        folds.reset(SOURCE);
        folds.toggle(7, 0);
        folds.edited(folds.display().replace("else:\n", ""));
        assertFalse(folds.hasFolds());
        assertFalse(folds.source().contains("three"));
        folds.toggle(1, 0);
        folds.edited("");
        assertEquals("", folds.source());
        assertFalse(folds.hasFolds());
    }

    @Test
    void foldAllRevealAndUndoState() {
        CodeFolds folds = new CodeFolds();
        folds.reset(SOURCE);
        CodeFolds.State before = folds.state();
        folds.foldAll(0);
        assertEquals(String.join("\n", "script test", "if var(\"a\") == 1:  # check", "else:", "say(text=\"end\")"),
                folds.display());
        assertEquals(SOURCE, folds.source());
        assertEquals(10, folds.fileLines());
        assertEquals(1, folds.displayLineFor(5));
        int line = folds.reveal(5);
        assertEquals(4, line);
        assertEquals("        wait(ticks=1)", folds.display().split("\n", -1)[line]);
        assertEquals(SOURCE, folds.source());
        int cursor = folds.unfoldAll(folds.displayOffset(line) + 3);
        assertEquals(SOURCE.indexOf("        wait") + 3, cursor);
        folds.restore(before);
        assertEquals(SOURCE, folds.display());
        assertFalse(folds.hasFolds());
    }
}
