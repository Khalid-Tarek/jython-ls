package jythonls.core.infer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import jythonls.core.Analysis;
import jythonls.core.Diagnostic;
import jythonls.core.Engine;
import jythonls.core.features.CompletionItem;
import jythonls.core.host.DocumentContext;
import jythonls.core.types.TypeKind;
import jythonls.core.types.TypeRef;
import org.junit.jupiter.api.Test;

class CallSiteInferenceTest {
    private static final Engine E = new Engine(EvaluatorTest.config(null));
    private static final String HEAD = "import java.util\nfrom testlib import Account\n";
    private static final TypeRef LIST = TypeRef.javaInstance("java.util.ArrayList");
    private static final TypeRef MAP = TypeRef.javaInstance("java.util.HashMap");
    private static final TypeRef ACCOUNT = TypeRef.javaInstance("testlib.Account");

    private static TypeRef typeOf(String marked, String name) {
        EvaluatorTest.Marked m = new EvaluatorTest.Marked(HEAD + marked);
        return E.analyse("file:///t.py", m.text, DocumentContext.EMPTY).typeOfName(name, m.line, m.col);
    }

    @Test
    void oneCallGivesTheParameterItsType() {
        assertEquals(LIST, typeOf("def f(x):\n    |pass\nf(java.util.ArrayList())\n", "x"));
    }

    @Test
    void keywordAndPositionalAreBothSeen() {
        String src = "def f(a, b):\n    |pass\nf(java.util.ArrayList(), b=java.util.HashMap())\n";
        assertEquals(LIST, typeOf(src, "a"));
        assertEquals(MAP, typeOf(src, "b"));
    }

    @Test
    void sameTypeEverywhereKeepsItAndMixedTypesBecomeAUnion() {
        assertEquals(LIST, typeOf("def f(x):\n    |pass\nf(java.util.ArrayList())\nf(java.util.ArrayList())\n", "x"));
        TypeRef u = typeOf("def f(x):\n    |pass\nf(java.util.ArrayList())\nf(java.util.HashMap())\n", "x");
        assertEquals(TypeKind.UNION, u.kind);
        assertEquals(2, u.options.size());
    }

    @Test
    void anyUnknownArgumentKeepsItSilent() {
        assertEquals(TypeKind.UNKNOWN,
                typeOf("def f(x):\n    |pass\nf(java.util.ArrayList())\nf(mystery())\n", "x").kind);
        assertEquals(TypeKind.UNKNOWN, typeOf("def f(x):\n    |pass\n", "x").kind); // no calls
        assertEquals(TypeKind.UNKNOWN, typeOf("def f(x):\n    |pass\nf(*args)\nf(java.util.ArrayList())\n", "x").kind);
    }

    @Test
    void defaultsCountAsCallSiteTypes() {
        assertEquals(TypeKind.UNKNOWN, typeOf("def f(x=None):\n    |pass\n", "x").kind);
        assertEquals(TypeRef.pyInstance("builtins.list"), typeOf("def f(x=[]):\n    |pass\n", "x"));
        // a call that omits the argument contributes the default
        TypeRef u = typeOf("def f(x=None):\n    |pass\nf(java.util.ArrayList())\nf()\n", "x");
        assertEquals(TypeKind.UNION, u.kind);
        assertTrue(u.options.contains(LIST) && u.options.contains(TypeRef.none()));
        // every call passes it: the default is not a call-site type
        assertEquals(LIST, typeOf("def f(x=None):\n    |pass\nf(java.util.ArrayList())\n", "x"));
    }

    @Test
    void methodsSkipSelfAndConstructorsFeedInit() {
        String m = "class C:\n    def go(self, x):\n        |pass\nC().go(Account())\n";
        assertEquals(ACCOUNT, typeOf(m, "x"));
        String c = "class C:\n    def __init__(self, x):\n        |pass\nC(Account())\n";
        assertEquals(ACCOUNT, typeOf(c, "x"));
        assertEquals(TypeKind.UNKNOWN, typeOf(m, "self").kind);
    }

    @Test
    void nestedFunctionsAndChainsOfCalls() {
        assertEquals(LIST, typeOf("def outer():\n    def inner(x):\n        |pass\n    inner(java.util.ArrayList())\n", "x"));
        String chain = "def g(y):\n    |pass\ndef f(x):\n    g(x)\nf(java.util.ArrayList())\n";
        assertEquals(LIST, typeOf(chain, "y"));
    }

    @Test
    void recursionAndMutualRecursionTerminate() {
        assertEquals(LIST, typeOf("def f(x, n):\n    |pass\n    f(x, n - 1)\nf(java.util.ArrayList(), 3)\n", "x"));
        String mutual = "def a(x):\n    b(x)\ndef b(y):\n    |pass\n    a(y)\na(java.util.ArrayList())\n";
        assertEquals(LIST, typeOf(mutual, "y"));
        assertEquals(TypeKind.UNKNOWN, typeOf("def f(x):\n    |pass\n    f(x.next())\nf(1)\n", "x").kind);
    }

    @Test
    void functionsUsedAsValuesOrDecoratedAreNotInferred() {
        assertEquals(TypeKind.UNKNOWN,
                typeOf("def f(x):\n    |pass\nregister(f)\nf(java.util.ArrayList())\n", "x").kind);
        assertEquals(TypeKind.UNKNOWN,
                typeOf("@deco\ndef f(x):\n    |pass\nf(java.util.ArrayList())\n", "x").kind);
    }

    @Test
    void completionOnAnUntypedParameterListsTheCallSiteTypeMembers() {
        EvaluatorTest.Marked m = new EvaluatorTest.Marked(HEAD
                + "def testFunction(myResponse):\n    myResponse.|\ntestFunction(java.util.ArrayList())\n");
        Analysis a = E.analyse("file:///t.py", m.text, DocumentContext.EMPTY);
        List<String> labels = new ArrayList<String>();
        for (CompletionItem i : a.completion(m.line, m.col)) labels.add(i.label);
        assertTrue(labels.contains("add") && labels.contains("size"), labels.toString());
    }

    @Test
    void inferredTypesDoNotCreateDiagnostics() {
        String src = HEAD + "def f(x):\n    x.nosuchmethod()\nf(java.util.ArrayList())\n";
        Analysis a = E.analyse("file:///t.py", src, DocumentContext.EMPTY);
        for (Diagnostic d : a.diagnostics()) assertFalse(d.code.equals("unknown-attribute"), d.toString());
    }
}
