package jythonls.core.java;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.util.Arrays;
import org.junit.jupiter.api.Test;

class SourcesJarTest {
    private static SourcesJar sources() {
        return SourcesJar.forJar(new File(System.getProperty("testlib.jar")));
    }

    @Test
    void javadocAndParamNames() {
        SourcesJar s = sources();
        assertNotNull(s);
        assertEquals(Arrays.asList("key", "value", "flags"),
                s.paramNames("testlib.Account", "set", Arrays.asList("String", "String", "long")));
        assertEquals(Arrays.asList("key", "value"),
                s.paramNames("testlib.Account", "set", Arrays.asList("String", "int")));
        assertNull(s.paramNames("testlib.Account", "nosuch", Arrays.asList("String")));

        String d = s.javadoc("testlib.Account", "set", 3);
        assertTrue(d.startsWith("Sets a value with flags."), d);
        assertFalse(d.contains("Second sentence"), d);
        assertTrue(d.contains("`key`") && d.contains("the attribute key") && d.contains("`flags`"), d);
        assertNull(s.javadoc("testlib.Account", "baseMethod", 0));
        // overloads of the same arity keep their own text
        assertEquals("Sets an integer value.", s.javadoc("testlib.Account", "set", Arrays.asList("String", "int")));
        assertEquals("Sets a string value.", s.javadoc("testlib.Account", "set", Arrays.asList("String", "String")));
    }

    @Test
    void htmlAndCodeTagsAreCleaned() {
        assertEquals("Shows the display name, `null` when unset.",
                sources().javadoc("testlib.Account", "displayName", 0));
    }

    @Test
    void callsAndInnerClassesAreNotDeclarations() {
        SourcesJar s = sources();
        assertEquals("Lists the items.", s.javadoc("testlib.Account", "items", 0));
        assertNull(s.javadoc("testlib.Account", "ArrayList", 0)); // "new ArrayList<Item>()" is not a declaration
        assertNull(s.paramNames("testlib.Account$Item", "nosuch", Arrays.<String>asList()));
    }

    @Test
    void missingSourcesJar() {
        assertNull(SourcesJar.forJar(new File(System.getProperty("testlib.broken"))));
        assertNull(SourcesJar.forJar(new File("does-not-exist.jar")));
    }
}
