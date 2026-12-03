package jythonls.core.infer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import jythonls.core.Analysis;
import jythonls.core.Diagnostic;
import jythonls.core.Engine;
import jythonls.core.Severity;
import jythonls.core.features.CompletionItem;
import jythonls.core.host.DocumentContext;
import jythonls.core.types.TypeKind;
import jythonls.core.types.TypeRef;
import org.junit.jupiter.api.Test;

class TypeCommentTest {
    private static final Engine E = new Engine(EvaluatorTest.config(null));
    private static final TypeRef LIST = TypeRef.javaInstance("java.util.ArrayList");
    private static final TypeRef MAP = TypeRef.javaInstance("java.util.HashMap");
    private static final TypeRef INT = TypeRef.pyInstance("builtins.int");
    private static final TypeRef STR = TypeRef.pyInstance("builtins.str");

    private static Analysis analyse(String text) {
        return E.analyse("file:///t.py", text, DocumentContext.EMPTY);
    }

    private static TypeRef typeOf(String marked, String name) {
        EvaluatorTest.Marked m = new EvaluatorTest.Marked(marked);
        return analyse(m.text).typeOfName(name, m.line, m.col);
    }

    @Test
    void functionComment() {
        String src = "def f(a, b):\n    # type: (java.util.ArrayList, int) -> str\n    |pass\n";
        assertEquals(LIST, typeOf(src, "a"));
        assertEquals(INT, typeOf(src, "b"));
    }

    @Test
    void functionCommentOnTheDefLine() {
        assertEquals(MAP, typeOf("def f(a):  # type: (java.util.HashMap) -> None\n    |pass\n", "a"));
    }

    @Test
    void inlineArgumentComments() {
        String src = "def f(a,  # type: java.util.ArrayList\n      b   # type: str\n      ):\n    |pass\n";
        assertEquals(LIST, typeOf(src, "a"));
        assertEquals(STR, typeOf(src, "b"));
    }

    @Test
    void variableComment() {
        assertEquals(MAP, typeOf("x = foo()  # type: java.util.HashMap\n|\n", "x"));
        assertEquals(TypeKind.UNKNOWN, typeOf("x = foo()  # not a type\n|\n", "x").kind);
    }

    @Test
    void namesResolveThroughImportsClassesAndBuiltins() {
        String src = "from java.util import HashMap\nclass C:\n    pass\ndef f(a, b, c, d):\n"
                + "    # type: (HashMap, C, list, java.util.List) -> None\n    |pass\n";
        assertEquals(MAP, typeOf(src, "a"));
        assertEquals(TypeRef.pyInstance("C"), typeOf(src, "b"));
        assertEquals(TypeRef.pyInstance("builtins.list"), typeOf(src, "c"));
        assertEquals(TypeRef.javaInstance("java.util.List"), typeOf(src, "d"));
    }

    @Test
    void methodsMaySkipSelf() {
        String src = "class C:\n    def go(self, a):\n        # type: (java.util.ArrayList) -> None\n        |pass\n";
        assertEquals(LIST, typeOf(src, "a"));
    }

    @Test
    void genericsKeepTheElementType() {
        String src = "from typing import List, Optional\ndef f(a, b):\n    # type: (List[str], Optional[java.util.ArrayList]) -> None\n    |pass\n";
        assertEquals(TypeRef.pyInstance("builtins.list").withElement(STR), typeOf(src, "a"));
        TypeRef u = typeOf(src, "b");
        assertEquals(TypeKind.UNION, u.kind);
        assertTrue(u.options.contains(LIST) && u.options.contains(TypeRef.none()));
    }

    @Test
    void aTypeCommentBeatsCallSites() {
        String src = "def f(a):\n    # type: (java.util.HashMap) -> None\n    |pass\nf(java.util.ArrayList())\n";
        assertEquals(MAP, typeOf("import java.util\n" + src, "a"));
    }

    @Test
    void unresolvedNamesAreWarnedAtTheName() {
        Analysis a = analyse("def f(a):\n    # type: (Nope) -> None\n    pass\nx = 1  # type: java.util.Nada\n");
        List<Diagnostic> found = new ArrayList<Diagnostic>();
        for (Diagnostic d : a.diagnostics()) if (d.code.equals("unresolved-type-comment")) found.add(d);
        assertEquals(2, found.size(), found.toString());
        Diagnostic d = found.get(0);
        assertEquals(Severity.WARNING, d.severity);
        assertEquals(1, d.range.startLine);
        assertEquals(13, d.range.startCol);
        assertEquals(17, d.range.endCol);
        assertEquals(3, found.get(1).range.startLine);
    }

    @Test
    void ignoreAndEllipsisAndNamesBoundToUnknownThingsStaySilent() {
        Analysis a = analyse("from somewhere import Thing\ndef f(a, b):\n    # type: (Thing, ...) -> None\n    pass\n"
                + "y = f(1, 2)  # type: ignore\n");
        for (Diagnostic d : a.diagnostics()) assertTrue(!d.code.equals("unresolved-type-comment"), d.toString());
    }

    @Test
    void completionUsesTheComment() {
        EvaluatorTest.Marked m = new EvaluatorTest.Marked(
                "def testFunction(myResponse):\n    # type: (java.util.HashMap) -> None\n    myResponse.|\n");
        List<String> labels = new ArrayList<String>();
        for (CompletionItem i : analyse(m.text).completion(m.line, m.col)) labels.add(i.label);
        assertTrue(labels.contains("put") && labels.contains("containsKey"), labels.toString());
    }
}
