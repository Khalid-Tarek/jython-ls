package jythonls.core.features;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Collections;
import jythonls.core.Analysis;
import jythonls.core.Engine;
import jythonls.core.EngineConfig;
import jythonls.core.host.DocumentContext;
import jythonls.core.host.HostHookAdapter;
import jythonls.core.types.TypeRef;
import org.junit.jupiter.api.Test;

class RenameTest {
    /** Renames and returns the new text, or {@code "ERROR: ..."}. */
    private static String rename(String marked, String newName) {
        int[] c = new int[2];
        Analysis a = ReferencesTest.analyse(marked, c);
        RenameResult r = a.rename(c[0], c[1], newName);
        if (r.error != null) return "ERROR: " + r.error;
        return Rename.apply(a.parsed().text, r.edits);
    }

    private static boolean refused(String marked) {
        int[] c = new int[2];
        Analysis a = ReferencesTest.analyse(marked, c);
        return a.prepareRename(c[0], c[1]) == null;
    }

    @Test
    void renameLocalLeavesModuleName() {
        String src = "name = 1\ndef f(name):\n    name = name + 1\n    return na|me\nprint name\n";
        assertEquals("name = 1\ndef f(n):\n    n = n + 1\n    return n\nprint name\n", rename(src, "n"));
        assertEquals("n = 1\ndef f(name):\n    name = name + 1\n    return name\nprint n\n",
                rename("|name = 1\ndef f(name):\n    name = name + 1\n    return name\nprint name\n", "n"));
    }

    @Test
    void renameModuleVarWithGlobal() {
        String src = "cou|nt = 0\ndef inc():\n    global count\n    count = count + 1\n"
                + "def outer():\n    def inner():\n        return count\n    return inner\n";
        assertEquals("total = 0\ndef inc():\n    global total\n    total = total + 1\n"
                + "def outer():\n    def inner():\n        return total\n    return inner\n", rename(src, "total"));
    }

    @Test
    void renameImportAlias() {
        assertEquals("import json as j\nj.dumps(1)\n", rename("import json as js\n|js.dumps(1)\n", "j"));
        assertEquals("from testlib import Account as Acc\nAcc()\n",
                rename("from testlib import Account as A\n|A()\n", "Acc"));
        // the imported name itself is a Java class or module name
        assertTrue(rename("import json\n|json.dumps(1)\n", "j").startsWith("ERROR"));
        assertTrue(rename("from testlib import Account\n|Account()\n", "A").startsWith("ERROR"));
    }

    @Test
    void renameSelfAttribute() {
        String src = "class C(object):\n    def __init__(self):\n        self.count = 0\n    def get(self):\n"
                + "        return self.cou|nt\nc = C()\nprint c.count\n";
        assertEquals("class C(object):\n    def __init__(self):\n        self.total = 0\n    def get(self):\n"
                + "        return self.total\nc = C()\nprint c.total\n", rename(src, "total"));
        // a method, from its def and from a call
        String cls = "class C(object):\n    def %s(self):\n        pass\n    def go(self):\n        self.%s()\n";
        String want = String.format(cls, "stop", "stop");
        assertEquals(want, rename(String.format(cls, "ru|n", "run"), "stop"));
        assertEquals(want, rename(String.format(cls, "run", "ru|n"), "stop"));
    }


    @Test
    void refusesBuiltinJavaHostAndKeyword() {
        assertTrue(refused("x = le|n([1])\n"), "A1");
        assertTrue(rename("x = le|n([1])\n", "size").contains("built-in"), rename("x = le|n([1])\n", "size"));
        assertTrue(refused("from testlib import Account\na = Account()\na.getN|ame()\n"), "A3");
        assertTrue(rename("from testlib import Account\na = Account()\na.getN|ame()\n", "n").contains("Java member"), "A4");
        assertTrue(refused("import json\n|json.dumps(1)\n"), "A5");
        assertTrue(!refused("x = 1\nprint |x\n"), "A6");
        assertTrue(rename("x = 1\nprint |x\n", "class").contains("keyword"), "A7");
        assertTrue(rename("x = 1\nprint |x\n", "None").contains("keyword"), "A8");

        EngineConfig c = new EngineConfig();
        c.hook = new HostHookAdapter() {
            @Override
            public java.util.Map<String, TypeRef> globals(DocumentContext ctx) {
                return Collections.singletonMap("context", TypeRef.javaInstance("java.util.ArrayList"));
            }
        };
        Analysis a = new Engine(c).analyse("f", "print context.size()\n", DocumentContext.EMPTY);
        assertNull(a.prepareRename(0, 7));
        assertTrue(a.rename(0, 7, "m").error.contains("host"), "A9");
    }

    @Test
    void refusesInvalidIdentifier() {
        for (String bad : new String[] {"1x", "a-b", "", "a b", "été", "a.b"}) {
            String r = rename("x = 1\nprint |x\n", bad);
            assertTrue(r.startsWith("ERROR") && r.contains("identifier"), bad + " -> " + r);
        }
        assertEquals("x1 = 1\nprint x1\n", rename("x = 1\nprint |x\n", "x1"));
    }

    @Test
    void refusesWhenUseOnRepairedLine() {
        String r = rename("|x = 1\nprint x\ny = x +\nz = 2\n", "w");
        assertTrue(r.startsWith("ERROR") && r.contains("syntax error"), r);
        // a symbol that is not on the broken line still renames
        assertEquals("x = 1\nq = 2\nprint q\ny = x +\n", rename("x = 1\n|z = 2\nprint z\ny = x +\n", "q"));
    }

    @Test
    void editsAreSortedAndNonOverlapping() {
        int[] c = new int[2];
        Analysis a = ReferencesTest.analyse("x = 1\ndef f(x):\n    return x\nx += 1\nprint |x\ndel x\n", c);
        RenameResult r = a.rename(c[0], c[1], "yy");
        assertNull(r.error);
        TextEdit prev = null;
        for (TextEdit e : r.edits) {
            if (prev != null) {
                boolean after = e.range.startLine > prev.range.endLine
                        || e.range.startLine == prev.range.endLine && e.range.startCol >= prev.range.endCol;
                assertTrue(after, prev + " then " + e);
            }
            prev = e;
        }
        assertEquals("yy = 1\ndef f(x):\n    return x\nyy += 1\nprint yy\ndel yy\n", Rename.apply(a.parsed().text, r.edits));
    }
}
