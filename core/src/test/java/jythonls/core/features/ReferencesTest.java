package jythonls.core.features;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import jythonls.core.Analysis;
import jythonls.core.Engine;
import jythonls.core.EngineConfig;
import jythonls.core.host.DocumentContext;
import org.junit.jupiter.api.Test;

class ReferencesTest {
    private static final Engine ENGINE = engine();

    private static Engine engine() {
        EngineConfig c = new EngineConfig();
        c.classpath.add(new File(System.getProperty("testlib.jar")));
        return new Engine(c);
    }

    static Analysis analyse(String marked, int[] cursor) {
        int i = marked.indexOf('|');
        String text = marked.substring(0, i) + marked.substring(i + 1);
        String before = marked.substring(0, i);
        cursor[0] = before.length() - before.replace("\n", "").length();
        cursor[1] = i - (before.lastIndexOf('\n') + 1);
        return ENGINE.analyse("file:///t.py", text, DocumentContext.EMPTY);
    }

    private static List<String> refs(String marked, boolean decl) {
        int[] c = new int[2];
        Analysis a = analyse(marked, c);
        List<String> out = new ArrayList<String>();
        for (Location l : a.references(c[0], c[1], decl)) out.add(l.range.startLine + ":" + l.range.startCol);
        return out;
    }

    private static List<String> refs(String marked) { return refs(marked, true); }

    private static List<String> list(String... s) { return Arrays.asList(s); }

    @Test
    void localAndModuleShadowingAreDisjoint() {
        String src = "name = 1\ndef f(name):\n    name = name + 1\n    return name\nprint name\n";
        assertEquals(list("0:0", "4:6"), refs("|" + src));
        assertEquals(list("1:6", "2:4", "2:11", "3:11"), refs(src.replace("return name", "return na|me")));
        assertEquals(list("0:0", "4:6"), refs(src.replace("print name", "print na|me")));
    }

    @Test
    void globalAndNestedReads() {
        String src = "count = 0\ndef inc():\n    global count\n    count = count + 1\n"
                + "def outer():\n    def inner():\n        return count\n    return inner\n";
        assertEquals(list("0:0", "2:11", "3:4", "3:12", "6:15"), refs("|" + src));
        // from the nested read, and without the declarations
        assertEquals(list("0:0", "2:11", "3:4", "3:12", "6:15"), refs(src.replace("return count", "return co|unt")));
        assertEquals(list("3:12", "6:15"), refs("|" + src, false));
    }

    @Test
    void classAttributeVsMethodLocal() {
        String src = "class C(object):\n    size = 1\n    def m(self):\n        size = 2\n        return size\n"
                + "    def n(self):\n        return self.size\n";
        assertEquals(list("1:4", "6:20"), refs(src.replace("size = 1", "si|ze = 1")));
        assertEquals(list("3:8", "4:15"), refs(src.replace("size = 2", "si|ze = 2")));
        assertEquals(list("1:4", "6:20"), refs(src.replace("self.size", "self.si|ze")));
    }

    @Test
    void javaMemberReferences() {
        String src = "from testlib import Account\na = Account()\na.getName()\na.getName()\nx = a.name\n";
        assertEquals(list("2:2", "3:2"), refs(src.replace("a.getName()\na.getName()", "a.getN|ame()\na.getName()")));
        assertEquals(list("4:6"), refs(src.replace("a.name", "a.na|me")));
    }

    @Test
    void selfAttributeAcrossMethods() {
        String src = "class C(object):\n    def __init__(self):\n        self.count = 0\n    def bump(self):\n"
                + "        self.count = self.count + 1\n        return self.count\nc = C()\nprint c.count\n";
        assertEquals(list("2:13", "4:13", "4:26", "5:20", "7:8"), refs(src.replace("return self.count", "return self.cou|nt")));
        assertEquals(list("2:13", "4:13", "4:26", "5:20", "7:8"), refs(src.replace("self.count = 0", "self.cou|nt = 0")));
    }

    @Test
    void documentHighlightMarksWrites() {
        int[] c = new int[2];
        Analysis a = analyse("x = 1\nx = x + 1\nprint |x\n", c);
        List<String> got = new ArrayList<String>();
        for (Highlight h : a.documentHighlight(c[0], c[1])) {
            got.add(h.range.startLine + ":" + h.range.startCol + (h.write ? "w" : "r"));
        }
        assertEquals(list("0:0w", "1:0w", "1:4r", "2:6r"), got);
    }

    @Test
    void brokenFileStillAnswers() {
        List<String> r = refs("|x = 1\nprint x\ny = (\nprint x\n");
        assertTrue(r.contains("0:0") && r.contains("1:6"), r.toString());
        refs("def (:\n  |x = \n"); // must not throw
    }
}
