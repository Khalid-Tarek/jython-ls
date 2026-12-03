package jythonls.core.features;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import jythonls.core.Engine;
import jythonls.core.EngineConfig;
import org.junit.jupiter.api.Test;

class VirtualDocsTest {
    private static Engine engine() {
        EngineConfig c = new EngineConfig();
        c.classpath.add(new File(System.getProperty("testlib.jar")));
        c.jythonHome = new File(System.getProperty("jython.standalone"));
        return new Engine(c);
    }

    @Test
    void urisRoundTrip() {
        assertEquals("jythonls:/java/java/util/ArrayList.java", VirtualDocs.javaUri("java.util.ArrayList"));
        assertEquals("jythonls:/java/java/util/Map.java", VirtualDocs.javaUri("java.util.Map$Entry"));
        assertEquals("java.util.ArrayList", VirtualDocs.fqnOf(VirtualDocs.javaUri("java.util.ArrayList")));
        assertEquals("json.decoder", VirtualDocs.moduleOf(VirtualDocs.libUri("json.decoder")));
        assertEquals("json", VirtualDocs.moduleOf("jythonls:/lib/json/__init__.py"));
        Engine e = engine();
        String uri = VirtualDocs.libUri(e.modules(), "json");
        assertEquals("jythonls:/lib/json/__init__.py", uri);
        assertNotNull(e.virtualDocument(uri));
        assertNotNull(e.virtualDocument(VirtualDocs.libUri("os")));
        assertNull(e.virtualDocument("jythonls:/java/no/Such.java"));
        assertNull(e.virtualDocument("file:///x.py"));
    }

    @Test
    void renderIsCached() {
        Engine e = engine();
        String uri = VirtualDocs.javaUri("java.util.ArrayList");
        String first = e.virtualDocument(uri);
        assertTrue(first.contains("class ArrayList"), first);
        assertSame(first, e.virtualDocument(uri));
    }
}
