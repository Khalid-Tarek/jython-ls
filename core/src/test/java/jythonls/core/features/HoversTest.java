package jythonls.core.features;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import jythonls.core.Engine;
import jythonls.core.EngineConfig;
import jythonls.core.host.DocumentContext;
import org.junit.jupiter.api.Test;

class HoversTest {
    private static Engine engine(boolean jython) {
        EngineConfig c = new EngineConfig();
        c.classpath.add(new File(System.getProperty("testlib.jar")));
        if (jython) c.jythonHome = new File(System.getProperty("jython.standalone"));
        return new Engine(c);
    }

    private static final Engine ENGINE = engine(false);

    private static Hover hover(Engine e, String marked) {
        int i = marked.indexOf('|');
        String text = marked.substring(0, i) + marked.substring(i + 1);
        String before = marked.substring(0, i);
        int line = before.length() - before.replace("\n", "").length();
        int col = i - (before.lastIndexOf('\n') + 1);
        return e.analyse("file:///t.py", text, DocumentContext.EMPTY).hover(line, col);
    }

    private static Hover hover(String marked) { return hover(ENGINE, marked); }

    private static final String ACCOUNT = "from testlib import Account\nm = Account()\n";

    @Test
    void variableMethodClassModule() {
        assertTrue(hover(ACCOUNT + "print m|").markdown.contains("(variable) m: Account"));

        Hover m = hover(ACCOUNT + "m.se|t(\"k\", \"v\", 1)");
        assertTrue(m.markdown.contains("(method) Account.set(String key, String value, long flags) → void"), m.markdown);
        assertTrue(m.markdown.contains("Sets a value with flags."), m.markdown);
        assertFalse(m.markdown.contains("Sets an integer value."), m.markdown);
        assertEquals(2, m.range.startLine);
        assertEquals(2, m.range.startCol);
        assertEquals(5, m.range.endCol);

        Hover all = hover(ACCOUNT + "m.se|t");
        assertTrue(all.markdown.contains("set(String key, int value)")
                && all.markdown.contains("set(String key, String value, long flags)"), all.markdown);

        assertTrue(hover("from java.util import ArrayList\nArrayList|()").markdown.contains("(class) java.util.ArrayList"));
        assertTrue(hover("from java.util import ArrayList\nx = Arr|ayList()").markdown.contains("(class) java.util.ArrayList"));

        Hover j = hover(engine(true), "import json\njs|on.dumps(1)");
        assertTrue(j.markdown.contains("(module) json"), j.markdown);
        assertTrue(hover(engine(true), "import json\njson.du|mps(1)").markdown.contains("(function) json.dumps("));
    }

    @Test
    void jdkMethodWithoutSources() {
        Hover h = hover("from java.util import ArrayList\nl = ArrayList()\nl.ad|d(1)");
        assertNotNull(h);
        assertTrue(h.markdown.contains("(method) ArrayList.add(E) → boolean"), h.markdown);
        assertFalse(h.markdown.contains("arg0"), h.markdown);
        assertFalse(h.markdown.contains("?"), h.markdown);
    }

    @Test
    void propertiesFieldsAndPythonDefs() {
        assertTrue(hover(ACCOUNT + "m.na|me").markdown.contains("(property) Account.name: String"));
        assertTrue(hover("from testlib import Account\nAccount.MA|X").markdown.contains("(field) Account.MAX: int"));
        Hover f = hover("def f(a, b=1):\n    \"\"\"Doc.\"\"\"\n    pass\nf|(1)");
        assertTrue(f.markdown.contains("(function) f(a, b=1)") && f.markdown.contains("Doc."), f.markdown);
    }

    @Test
    void unknownHasNoHover() {
        assertNull(hover("def f(p):\n    p.fo|o"));
        assertNull(hover("x = nosuch|"));
        assertNull(hover("fo|r x in []:\n    pass"));
        assertNull(hover("x = Tr|ue"));
        assertNull(hover("x = 1  # Acc|ount"));
        assertNull(hover("x = \"a|b\""));
        assertNull(hover("x = 4|2"));
        assertNull(hover("|"));
    }
}
