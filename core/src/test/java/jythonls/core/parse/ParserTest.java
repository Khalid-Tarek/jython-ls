package jythonls.core.parse;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.python.antlr.ast.Assign;
import org.python.antlr.ast.ClassDef;
import org.python.antlr.ast.FunctionDef;
import org.python.antlr.ast.Import;
import org.python.antlr.ast.Module;
import org.python.antlr.ast.Name;
import org.python.antlr.ast.Print;
import org.python.antlr.base.stmt;

class ParserTest {
    private static ParsedModule parse(String text) {
        return Parser.parse("file:///t.py", text);
    }

    @Test
    void python2SyntaxParsesClean() {
        String[] snippets = {
            "print \"x\"\n",
            "print >>f, x\n",
            "try:\n  pass\nexcept E, e:\n  pass\n",
            "y = `x`\n",
            "exec \"a=1\"\n",
            "a <> b\n",
            "n = 10L\n",
            "o = 0777\n",
            "s = u\"x\"\n",
        };
        for (String s : snippets) {
            ParsedModule m = parse(s);
            assertTrue(m.syntaxErrors.isEmpty(), s + " -> " + m.syntaxErrors);
        }
    }

    @Test
    void reportsEverySyntaxError() {
        ParsedModule m = parse("a = (\nb = 1\nmbo.\n");
        assertTrue(m.syntaxErrors.size() >= 2, m.syntaxErrors.toString());
        assertEquals(0, m.syntaxErrors.get(0).range.startLine);
    }

    @Test
    void oneErrorPerRepairRound() {
        // the unclosed '(' swallows the next lines; they are fine once it is repaired
        ParsedModule m = parse("x = (\nprint x\nprint y\n");
        assertEquals(1, m.syntaxErrors.size(), m.syntaxErrors.toString());
        assertEquals("'(' was never closed", m.syntaxErrors.get(0).message);
        assertEquals(0, m.syntaxErrors.get(0).range.startLine);
        assertEquals(4, m.syntaxErrors.get(0).range.startCol);
    }

    @Test
    void laterIndependentErrorsAreFoundInLaterRounds() {
        ParsedModule m = parse("a = (\nb = 1\nmbo.\nc = 2 +\n");
        assertEquals(3, m.syntaxErrors.size(), m.syntaxErrors.toString());
        assertEquals(0, m.syntaxErrors.get(0).range.startLine);
        assertEquals(2, m.syntaxErrors.get(1).range.startLine);
        assertEquals(3, m.syntaxErrors.get(2).range.startLine);
    }

    @Test
    void errorMessagesAreReadable() {
        ParsedModule m = parse("x = 1 +\n");
        assertEquals("unexpected end of line", m.syntaxErrors.get(0).message);
    }

    @Test
    void recoversAndKeepsGoodStatements() {
        ParsedModule m = parse("import os\nx = (\ndef f():\n  return 1\n");
        assertTrue(m.ast instanceof Module);
        List<stmt> body = ((Module) m.ast).getInternalBody();
        boolean imp = false, fn = false;
        for (stmt s : body) {
            if (s instanceof Import) imp = true;
            if (s instanceof FunctionDef && "f".equals(((FunctionDef) s).getInternalName())) fn = true;
        }
        assertTrue(imp, "Import kept: " + body);
        assertTrue(fn, "FunctionDef f kept: " + body);
    }

    @Test
    void repairKeepsAssignmentTargetBound() {
        ParsedModule m = parse("x = (\nprint x\n");
        List<stmt> body = ((Module) m.ast).getInternalBody();
        assertTrue(body.get(0) instanceof Assign, body.toString());
        Assign a = (Assign) body.get(0);
        assertEquals("x", ((Name) a.getInternalTargets().get(0)).getInternalId());
        assertTrue(body.get(1) instanceof Print, body.toString());
        assertEquals("x", ((Name) ((Print) body.get(1)).getInternalValues().get(0)).getInternalId());
        assertTrue(m.repairedLines.contains(0));
        assertTrue(!m.repairedLines.contains(1));
    }

    @Test
    void repairKeepsDefAndClassNamesBound() {
        ParsedModule m = parse("def f(a, :\n  return a\nclass C(:\n  pass\n");
        List<stmt> body = ((Module) m.ast).getInternalBody();
        assertTrue(body.get(0) instanceof FunctionDef, body.toString());
        assertEquals("f", ((FunctionDef) body.get(0)).getInternalName());
        assertTrue(body.get(1) instanceof ClassDef, body.toString());
        assertEquals("C", ((ClassDef) body.get(1)).getInternalName());
        assertTrue(m.repairedLines.contains(0) && m.repairedLines.contains(2));
    }

    @Test
    void repairKeepsPositionsOfLaterStatements() {
        ParsedModule m = parse("x = 1 +  # a longer comment than the placeholder\nprint undefined_after\n");
        List<stmt> body = ((Module) m.ast).getInternalBody();
        Name n = (Name) ((Print) body.get(1)).getInternalValues().get(0);
        assertEquals(new jythonls.core.Range(1, 6, 1, 21), m.positions.range(n));
        ParsedModule d = parse("def f(a,\n  b\nprint after\n");
        Name after = (Name) ((Print) ((Module) d.ast).getInternalBody().get(1)).getInternalValues().get(0);
        assertEquals(new jythonls.core.Range(2, 6, 2, 11), d.positions.range(after));
    }

    @Test
    void chainedAndTupleTargets() {
        ParsedModule m = parse("a, b = c = foo(\n");
        Assign a = (Assign) ((Module) m.ast).getInternalBody().get(0);
        assertEquals(2, a.getInternalTargets().size());
    }

    @Test
    void cleanFileHasNoRepairedLines() {
        assertTrue(parse("x = 1\n").repairedLines.isEmpty());
    }

    @Test
    void emptyAndWhitespaceText() {
        for (String s : new String[] {"", "\n\n"}) {
            ParsedModule m = parse(s);
            assertNotNull(m.ast);
            assertTrue(m.syntaxErrors.isEmpty(), m.syntaxErrors.toString());
        }
    }

    @Test
    void neverThrowsOnBrokenInput() {
        String src = "import os\nx = (\ndef f(:\n\tprint `\n  return 1 +\nclass C(:\n@\n\"unterminated\n'''";
        for (int i = 0; i <= src.length(); i++) {
            assertNotNull(parse(src.substring(0, i)).ast);
        }
        assertNotNull(parse("\u0000\uD800 \\n").ast);
    }
}
