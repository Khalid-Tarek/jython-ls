package jythonls.core.parse;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import jythonls.core.Range;
import org.junit.jupiter.api.Test;
import org.python.antlr.ast.Import;
import org.python.antlr.ast.Module;

class PositionsTest {
    @Test
    void crlfAndTabs() {
        ParsedModule m = Parser.parse("u", "x = 1\r\n\tfoo(\r\n");
        assertFalse(m.syntaxErrors.isEmpty());
        assertEquals(1, m.syntaxErrors.get(0).range.startLine);
    }

    @Test
    void nonAsciiBeforeError() {
        ParsedModule m = Parser.parse("u", "s = u'\u0645\u0631\u062D\u0628\u0627' + )\n");
        assertFalse(m.syntaxErrors.isEmpty());
        Range r = m.syntaxErrors.get(0).range;
        assertEquals(0, r.startLine);
        assertEquals(15, r.startCol);
    }

    @Test
    void bomIsIgnored() {
        ParsedModule m = Parser.parse("u", "\uFEFFimport os\n");
        assertTrue(m.syntaxErrors.isEmpty(), m.syntaxErrors.toString());
        Import imp = (Import) ((Module) m.ast).getInternalBody().get(0);
        Range r = m.positions.range(imp);
        assertEquals(0, r.startLine);
        assertEquals(0, r.startCol);
    }

    @Test
    void rangeOfNameCoversIdentifierOnly() {
        ParsedModule m = Parser.parse("u", "def foo(a):\n  pass\n");
        Object fn = ((Module) m.ast).getInternalBody().get(0);
        Range r = m.positions.rangeOfName((org.python.antlr.PythonTree) fn, "foo");
        assertEquals(new Range(0, 4, 0, 7), r);
    }

    @Test
    void attributeRangeIncludesTheAttributeName() {
        ParsedModule m = Parser.parse("u", "a.b.c(1)\n");
        org.python.antlr.ast.Call call = (org.python.antlr.ast.Call) ((org.python.antlr.ast.Expr)
                ((Module) m.ast).getInternalBody().get(0)).getInternalValue();
        assertEquals(new Range(0, 0, 0, 5), m.positions.range(call.getInternalFunc()));
        assertEquals(new Range(0, 0, 0, 3), m.positions.range(((org.python.antlr.ast.Attribute) call.getInternalFunc()).getInternalValue()));
    }
}
