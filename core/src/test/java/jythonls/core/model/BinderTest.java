package jythonls.core.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import jythonls.core.parse.Parser;
import org.junit.jupiter.api.Test;

class BinderTest {
    private static Scope bind(String text, String... hosts) {
        return Binder.bind(Parser.parse("file:///t.py", text), new HashSet<String>(Arrays.asList(hosts)));
    }

    private static List<String> unresolved(Scope s) {
        List<String> out = new ArrayList<String>();
        for (Scope.Unresolved u : s.unresolved()) out.add(u.name);
        return out;
    }

    private static List<String> unresolvedEverywhere(Scope s) {
        List<String> out = unresolved(s);
        for (Scope c : s.children()) out.addAll(unresolvedEverywhere(c));
        return out;
    }

    private static final List<String> NONE = new ArrayList<String>();

    @Test
    void useBeforeModuleDefInFunction() {
        Scope m = bind("def f():\n  return g()\ndef g(): pass\n");
        assertEquals(NONE, unresolvedEverywhere(m));
    }

    @Test
    void globalStatement() {
        Scope m = bind("def f():\n  global x\n  x = 1\nprint x\n");
        Symbol x = m.resolve("x");
        assertNotNull(x);
        assertSame(m, x.scope);
        assertEquals(1, x.uses.size());
        assertEquals(1, x.definitions.size());
        assertEquals(NONE, unresolvedEverywhere(m));
        assertNull(m.children().get(0).symbols().get("x"));
    }

    @Test
    void classScopeNotVisibleInMethod() {
        Scope m = bind("class C:\n  a = 1\n  def m(self):\n    return a\n");
        Scope cls = m.children().get(0);
        Scope method = cls.children().get(0);
        assertEquals(Arrays.asList("a"), unresolved(method));
        assertEquals(NONE, unresolved(cls));
    }

    @Test
    void listCompLeaksInPy2() {
        Scope m = bind("[i for i in range(3)]\nprint i\n");
        assertEquals(NONE, unresolvedEverywhere(m));
        Scope g = bind("(j for j in range(3))\nprint j\n");
        assertEquals(Arrays.asList("j"), unresolvedEverywhere(g));
    }

    @Test
    void tryImportFallback() {
        Scope m = bind("try:\n  import json\nexcept ImportError:\n  json = None\n");
        Symbol json = m.symbols().get("json");
        assertEquals(1, m.symbols().size());
        assertEquals(SymbolKind.IMPORT, json.kind);
        assertEquals(2, json.definitions.size());
    }

    @Test
    void starImportAndExecFlag() {
        assertTrue(bind("from os import *\n").hasStarImportOrExec());
        Scope m = bind("def f():\n  exec \"x=1\"\n");
        assertFalse(m.hasStarImportOrExec());
        assertTrue(m.children().get(0).hasStarImportOrExec());
    }

    @Test
    void hostGlobals() {
        Scope with = bind("context.getString(\"A\")\n", "context");
        assertEquals(SymbolKind.HOST, with.resolve("context").kind);
        assertEquals(NONE, unresolved(with));
        Scope without = bind("context.getString(\"A\")\n");
        assertEquals(Arrays.asList("context"), unresolved(without));
        assertNull(without.resolve("context"));
    }

    @Test
    void builtinsResolve() {
        Scope m = bind("print len([1])\n");
        assertEquals(SymbolKind.BUILTIN, m.resolve("len").kind);
        assertEquals(NONE, unresolved(m));
    }

    @Test
    void paramsLambdaDefaultsDecorators() {
        Scope m = bind("@dec\ndef f(a, b=c, *args, **kw): return lambda x: a + x\n");
        assertEquals(Arrays.asList("dec", "c"), unresolved(m));
        Scope f = m.children().get(0);
        assertEquals(ScopeKind.FUNCTION, f.kind);
        assertEquals(NONE, unresolvedEverywhere(f));
        assertEquals(SymbolKind.PARAMETER, f.symbols().get("kw").kind);
        assertEquals(SymbolKind.PARAMETER, f.symbols().get("args").kind);
        assertEquals(ScopeKind.LAMBDA, f.children().get(0).kind);
        assertEquals(SymbolKind.FUNCTION, m.symbols().get("f").kind);
    }

    @Test
    void deleteAndAugAssign() {
        Scope m = bind("x = 1\nx += 1\ndel x\n");
        assertEquals(NONE, unresolvedEverywhere(m));
    }

    @Test
    void dottedImportBindsHead() {
        Scope m = bind("import java.util as u\nimport os.path\nu.List; os.sep\n");
        assertEquals(NONE, unresolvedEverywhere(m));
        assertTrue(m.symbols().containsKey("u"));
        assertTrue(m.symbols().containsKey("os"));
        assertFalse(m.symbols().containsKey("java"));
        assertEquals(1, m.symbols().get("os").uses.size());
    }

    @Test
    void tupleUnpackingIsFlagged() {
        Scope m = bind("def f(t):\n  a, b = t\n  c = 1\n");
        Scope f = m.children().get(0);
        assertTrue(f.symbols().get("a").unpacked);
        assertFalse(f.symbols().get("c").unpacked);
    }

    @Test
    void classBodyAndBasesAndNestedFunctions() {
        Scope m = bind("class C(Base):\n  x = 1\n  y = x\ndef outer():\n  v = 1\n  def inner():\n    return v\n");
        assertEquals(Arrays.asList("Base"), unresolvedEverywhere(m));
    }

    @Test
    void firstGeneratorIterIsEvaluatedInEnclosingScope() {
        Scope m = bind("class C:\n  xs = [1]\n  g = list(x for x in xs)\n");
        assertEquals(NONE, unresolvedEverywhere(m));
    }

    @Test
    void repairedBrokenLineStaysBoundAndLeavesNoFakeUses() {
        Scope m = bind("x = (\nprint x\n");
        assertEquals(NONE, unresolvedEverywhere(m));
        assertEquals(1, m.symbols().get("x").uses.size());
        Scope d = bind("def f(a, :\n  return a + 1\n");
        assertTrue(d.symbols().containsKey("f"));
        assertEquals(NONE, unresolved(d));
        // the parameter list was lost with the header, so reads inside are recorded but the scope is
        // flagged (like a star import) and the linter will not report them
        assertTrue(d.children().get(0).hasStarImportOrExec());
        assertEquals(Arrays.asList("a"), unresolved(d.children().get(0)));
    }

    @Test
    void moduleAttributeInClassBodyOnly() {
        Scope m = bind("class C:\n  n = __module__\n  def f(self):\n    return __module__\n");
        assertEquals(NONE, unresolved(m.children().get(0)));
        assertEquals(Arrays.asList("__module__"), unresolved(m.children().get(0).children().get(0)));
        assertEquals(Arrays.asList("__module__"), unresolved(bind("print __module__\n")));
    }

    @Test
    void moduleLevelGlobalIsHarmless() {
        Scope m = bind("global x\nx = 1\nprint x\n");
        assertEquals(NONE, unresolvedEverywhere(m));
        assertEquals(1, m.symbols().get("x").definitions.size());
        assertEquals(1, m.symbols().get("x").uses.size());
        assertEquals(NONE, unresolvedEverywhere(bind("global y\n")));
    }

    @Test
    void siteBuiltinsResolve() {
        Scope m = bind("exit, quit, help, copyright, credits, license\n");
        assertEquals(NONE, unresolved(m));
    }

    @Test
    void neverThrowsOnBrokenCode() {
        String src = "import os\nx = (\ndef f(:\n\tprint `\n  return 1 +\nclass C(:\n@\nlambda";
        for (int i = 0; i <= src.length(); i++) assertNotNull(bind(src.substring(0, i)));
    }
}
