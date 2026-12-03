package jythonls.core.features;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.util.List;
import jythonls.core.Engine;
import jythonls.core.EngineConfig;
import jythonls.core.host.DocumentContext;
import jythonls.core.host.HostHookAdapter;
import jythonls.core.types.TypeRef;
import org.junit.jupiter.api.Test;

class DefinitionsTest {
    private static Engine engine(boolean jython) {
        EngineConfig c = new EngineConfig();
        c.classpath.add(new File(System.getProperty("testlib.jar")));
        c.classpath.add(new File(System.getProperty("testlib.broken")));
        if (jython) c.jythonHome = new File(System.getProperty("jython.standalone"));
        return new Engine(c);
    }

    private static final Engine ENGINE = engine(false);

    private static List<Location> def(Engine e, String marked) {
        int i = marked.indexOf('|');
        String text = marked.substring(0, i) + marked.substring(i + 1);
        String before = marked.substring(0, i);
        int line = before.length() - before.replace("\n", "").length();
        int col = i - (before.lastIndexOf('\n') + 1);
        return e.analyse("file:///t.py", text, DocumentContext.EMPTY).definition(line, col);
    }

    private static List<Location> def(String marked) { return def(ENGINE, marked); }

    private static void assertAt(Location l, String uri, int line, int startCol, int endCol) {
        assertEquals(uri, l.uri);
        assertEquals(line + ":" + startCol + "-" + line + ":" + endCol, l.range.toString());
    }

    private static String lineOf(Engine e, Location l) {
        return e.virtualDocument(l.uri).split("\n", -1)[l.range.startLine];
    }

    private static String word(Engine e, Location l) {
        return lineOf(e, l).substring(l.range.startCol, l.range.endCol);
    }

    @Test
    void localVariable() {
        List<Location> r = def("x = 1\nprint x|\n");
        assertEquals(1, r.size());
        assertAt(r.get(0), "file:///t.py", 0, 0, 1);
        r = def("def f(a):\n    b = a\n    return b|\n");
        assertAt(r.get(0), "file:///t.py", 1, 4, 5);
        r = def("def f(a):\n    return a|\n");
        assertAt(r.get(0), "file:///t.py", 0, 6, 7);
    }

    @Test
    void functionAndClass() {
        assertAt(def("def foo():\n    pass\nfoo|()\n").get(0), "file:///t.py", 0, 4, 7);
        assertAt(def("class K(object):\n    pass\nk = K|()\n").get(0), "file:///t.py", 0, 6, 7);
        assertAt(def("class K(object):\n    def m(self):\n        pass\nK().m|()\n").get(0), "file:///t.py", 1, 8, 9);
    }

    @Test
    void importedNameGoesToImport() {
        List<Location> r = def("from testlib import Account\nm = Account|()\n");
        assertAt(r.get(0), "file:///t.py", 0, 20, 27);
        r = def("import json as js\njs|.dumps(1)\n");
        assertAt(r.get(0), "file:///t.py", 0, 15, 17);
        // a second go to definition, on the import itself, opens the class
        r = def("from testlib import Acc|ount\n");
        assertEquals("jythonls:/java/testlib/Account.java", r.get(0).uri);
        assertTrue(lineOf(ENGINE, r.get(0)).contains("class Account"), lineOf(ENGINE, r.get(0)));
    }

    @Test
    void javaMemberOpensOutline() {
        // sources jar next to testlib.jar: the real source, range on the 3-argument overload
        List<Location> r = def("from testlib import Account\na = Account()\na.se|t('k', 'v', 1)\n");
        assertEquals(1, r.size());
        assertEquals("jythonls:/java/testlib/Account.java", r.get(0).uri);
        assertTrue(lineOf(ENGINE, r.get(0)).contains("public void set(String key, String value, long flags)"),
                lineOf(ENGINE, r.get(0)));
        assertEquals("set", word(ENGINE, r.get(0)));
        // a bean property goes to its getter; a class reached through a package goes to its header
        r = def("from testlib import Account\na = Account()\na.na|me\n");
        assertTrue(lineOf(ENGINE, r.get(0)).contains("getName"), lineOf(ENGINE, r.get(0)));
        r = def("import testlib\ntestlib.Acc|ount\n");
        assertTrue(r.get(0).uri.endsWith("Account.java"), r.toString());
    }

    @Test
    void javaOutlineWithoutSources() {
        List<Location> r = def("from java.util import ArrayList\na = ArrayList()\na.ad|d(1)\n");
        assertEquals(1, r.size());
        assertEquals("jythonls:/java/java/util/ArrayList.java", r.get(0).uri);
        String line = lineOf(ENGINE, r.get(0));
        assertTrue(line.contains("public boolean add(E"), line);
        String doc = ENGINE.virtualDocument(r.get(0).uri);
        assertTrue(doc.startsWith("package java.util;"), doc);
        assertTrue(doc.contains("public class ArrayList<E> extends AbstractList<E> implements List<E>"), doc);
        assertEquals("add", word(ENGINE, r.get(0)));
    }

    @Test
    void missingDependencyClass() {
        List<Location> r = def("from testlib.broken import UsesMissing\nu = UsesMissing()\nu.o|k()\n");
        assertEquals(1, r.size());
        assertEquals("jythonls:/java/testlib/broken/UsesMissing.java", r.get(0).uri);
        assertEquals("ok", word(ENGINE, r.get(0)));
    }

    @Test
    void selfAttribute() {
        String src = "class C(object):\n    def __init__(self):\n        self.count = 0\n"
                + "    def bump(self):\n        self.count = self.count + 1\n        return self.cou|nt\n";
        assertAt(def(src).get(0), "file:///t.py", 2, 13, 18);
    }

    @Test
    void stdlibMember() {
        Engine e = engine(true);
        List<Location> r = def(e, "import json\njson.dum|ps(1)\n");
        assertEquals(1, r.size());
        assertEquals("jythonls:/lib/json/__init__.py", r.get(0).uri);
        assertTrue(lineOf(e, r.get(0)).startsWith("def dumps("), lineOf(e, r.get(0)));
        r = def(e, "import json\njs|on.dumps(1)\n");
        assertAt(r.get(0), "file:///t.py", 0, 7, 11);
        r = def(e, "import js|on\n");
        assertEquals("jythonls:/lib/json/__init__.py", r.get(0).uri);
        r = def(e, "from json import dum|ps\n");
        assertEquals("jythonls:/lib/json/__init__.py", r.get(0).uri);
        assertTrue(lineOf(e, r.get(0)).startsWith("def dumps("), lineOf(e, r.get(0)));
    }

    @Test
    void builtinsAndUnknownAreEmpty() {
        assertTrue(def("len|([1])\n").isEmpty());
        assertTrue(def("x = foo|bar\n").isEmpty());
        assertTrue(def("x = [].app|end(1)\n").isEmpty());
        assertTrue(def("# co|mment\n").isEmpty());
        assertTrue(def("x = 'st|r'\n").isEmpty());
        assertTrue(def("x = 1\n\n\n|").isEmpty());
        EngineConfig c = new EngineConfig();
        c.hook = new HostHookAdapter() {
            @Override
            public java.util.Map<String, TypeRef> globals(DocumentContext ctx) {
                return java.util.Collections.singletonMap("context", TypeRef.javaInstance("java.util.ArrayList"));
            }
        };
        assertTrue(def(new Engine(c), "mb|o.size()\n").isEmpty());
    }

    @Test
    void brokenFileStillAnswers() {
        List<Location> r = def("def foo():\n    pass\nx = (1,\nfoo|()\n");
        assertEquals(1, r.size());
        assertAt(r.get(0), "file:///t.py", 0, 4, 7);
        def("def (:\n  x = |\n"); // must not throw
    }
}
