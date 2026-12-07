package ekuzo.crazyworldprogression.mobforge.script;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import ekuzo.crazyworldprogression.mobforge.script.ScriptEditorText.Kind;
import java.util.List;
import org.junit.jupiter.api.Test;

class ScriptEditorTextTest {
    private static Kind kindAt(List<ScriptEditorText.Span> spans, int index) {
        for (ScriptEditorText.Span span : spans) if (index >= span.start() && index < span.end()) return span.kind();
        return null;
    }

    @Test
    void highlightsCommandsConditionsAndValues() {
        String line = "    say(text=\"hi\", radius=12)  # greet";
        List<ScriptEditorText.Span> spans = ScriptEditorText.highlight(line);
        assertEquals(Kind.COMMAND, kindAt(spans, line.indexOf("say")));
        assertEquals(Kind.ARGUMENT, kindAt(spans, line.indexOf("text")));
        assertEquals(Kind.STRING, kindAt(spans, line.indexOf("\"hi\"")));
        assertEquals(Kind.NUMBER, kindAt(spans, line.indexOf("12")));
        assertEquals(Kind.COMMENT, kindAt(spans, line.indexOf("# greet") + 3));
        String header = "if var(\"a\") == 1 and running(\"x\") == true:";
        spans = ScriptEditorText.highlight(header);
        assertEquals(Kind.KEYWORD, kindAt(spans, 0));
        assertEquals(Kind.CONDITION, kindAt(spans, header.indexOf("var")));
        assertEquals(Kind.KEYWORD, kindAt(spans, header.indexOf("and")));
        assertEquals(Kind.CONDITION, kindAt(spans, header.indexOf("running")));
        assertEquals(Kind.KEYWORD, kindAt(spans, header.indexOf("true")));
        assertEquals(Kind.STRING, kindAt(ScriptEditorText.highlight("say(text=\"a # b\")"), 13));
        int covered = 0;
        for (ScriptEditorText.Span span : ScriptEditorText.highlight(header)) {
            assertEquals(covered, span.start());
            covered = span.end();
        }
        assertEquals(header.length(), covered);
    }

    @Test
    void commentsAndUncommentsTheSelectedLines() {
        String text = "script a\nif x:\n    say()\n\n    wait()\nend()";
        int from = text.indexOf("if"), to = text.indexOf("wait") + 2;
        ScriptEditorText.Edit commented = ScriptEditorText.comment(text, from, to, true);
        assertEquals("script a\n# if x:\n#     say()\n\n#     wait()\nend()", commented.text());
        ScriptEditorText.Edit back = ScriptEditorText.comment(commented.text(), commented.anchor(), commented.cursor(),
                false);
        assertEquals(text, back.text());
        assertEquals(from, back.anchor());
        assertEquals(to, back.cursor());
        String nested = "    say()\n    wait()";
        assertEquals("    # say()\n    # wait()", ScriptEditorText.comment(nested, 0, nested.length(), true).text());
        assertEquals("say()", ScriptEditorText.comment("#say()", 0, 0, false).text());
    }

    @Test
    void indentsOutdentsAndAutoIndents() {
        String text = "a()\n    b()\nc()";
        ScriptEditorText.Edit in = ScriptEditorText.indent(text, 0, text.indexOf("b") + 1, false);
        assertEquals("    a()\n        b()\nc()", in.text());
        ScriptEditorText.Edit out = ScriptEditorText.indent(in.text(), in.anchor(), in.cursor(), true);
        assertEquals(text, out.text());
        assertEquals("b()", ScriptEditorText.indent("  b()", 1, 1, true).text());
        assertEquals("\n        ", ScriptEditorText.newline("    if var(\"a\") == 1:  # x", 26));
        assertEquals("\n    ", ScriptEditorText.newline("    say()", 9));
        assertEquals("\n", ScriptEditorText.newline("say()", 5));
    }

    @Test
    void findsPositionsMatchesAndProblems() {
        String line = "portal(position={\"x\":1,\"y\":2,\"z\":3}, a=1)";
        int inside = line.indexOf("\"y\"");
        assertArrayEquals(new int[] {line.indexOf('{'), line.indexOf('}') + 1}, ScriptEditorText.position(line, inside));
        assertNull(ScriptEditorText.position(line, line.indexOf("a=")));
        assertEquals("{\"x\":-4,\"y\":64,\"z\":10}", ScriptEditorText.formatPosition(-4, 64, 10));
        assertEquals(List.of(0, 6), ScriptEditorText.find("Say() say()", "say"));
        assertEquals(new ScriptEditorText.Problem(12, "Unexpected indentation"),
                ScriptEditorText.problem("Line 12: Unexpected indentation"));
        assertEquals(-1, ScriptEditorText.problem("First line must be script <id>").line());
    }
}
