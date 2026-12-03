package jythonls.core.features;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import jythonls.core.Engine;
import jythonls.core.EngineConfig;
import jythonls.core.Range;
import jythonls.core.host.DocumentContext;
import org.junit.jupiter.api.Test;

class InlayHintsTest {
    private static final Engine ENGINE = engine();
    private static final String ACCOUNT = "from testlib import Account\na = Account()\n";

    private static Engine engine() {
        EngineConfig c = new EngineConfig();
        c.classpath.add(new File(System.getProperty("testlib.jar")));
        return new Engine(c);
    }

    private static List<InlayHint> hints(String text, Range r) {
        return ENGINE.analyse("file:///t.py", text, DocumentContext.EMPTY).inlayHints(r);
    }

    private static List<InlayHint> hints(String text) { return hints(text, new Range(0, 0, 1000, 0)); }

    private static List<String> labels(List<InlayHint> hs) {
        List<String> out = new ArrayList<String>();
        for (InlayHint h : hs) out.add(h.label);
        return out;
    }

    @Test
    void literalsGetNames() {
        List<InlayHint> hs = hints(ACCOUNT + "a.set(\"k\", \"v\", 1)");
        assertEquals(Arrays.asList("key:", "value:", "flags:"), labels(hs));
        assertEquals(2, hs.get(0).line);
        assertEquals(6, hs.get(0).col);
        assertEquals(11, hs.get(1).col);
        assertEquals(16, hs.get(2).col);
        assertEquals(Arrays.asList("rel:"), labels(hints(ACCOUNT + "a.child(\"x\")")));
        assertEquals(Arrays.asList("key:", "value:", "flags:"), labels(hints(ACCOUNT + "a.set(\"k\", None, True)")));
    }

    @Test
    void noHintsWithoutNames() {
        assertTrue(hints("from java.util import ArrayList\nl = ArrayList()\nl.add(1)\nl.add(0, 2)\nx = ArrayList(10)").isEmpty());
    }

    @Test
    void noHintForMatchingVariableName() {
        assertEquals(Arrays.asList("value:", "flags:"), labels(hints(ACCOUNT + "key = \"k\"\na.set(key, \"v\", 1)")));
    }

    @Test
    void skipsSettersAndUnresolvedCalls() {
        assertTrue(hints(ACCOUNT + "a.setName(\"x\")").isEmpty());
        assertEquals(Arrays.asList("key:", "value:"), labels(hints(ACCOUNT + "a.set(\"k\", \"v\", flags=1)")));
        assertTrue(hints(ACCOUNT + "a.set(*args)").isEmpty());
        assertTrue(hints(ACCOUNT + "unknown.set(\"k\", \"v\", 1)").isEmpty());
        assertTrue(hints(ACCOUNT + "a.nosuch(\"k\")").isEmpty());
    }

    @Test
    void onlyInRequestedRange() {
        String text = ACCOUNT + "a.set(\"k\", \"v\", 1)\na.set(\"k\", \"v\", 2)";
        assertEquals(3, hints(text, new Range(3, 0, 3, 100)).size());
        assertEquals(0, hints(text, new Range(0, 0, 1, 100)).size());
        assertEquals(1, hints(text, new Range(2, 10, 2, 12)).size()); // only the "v" argument starts inside
    }
}
