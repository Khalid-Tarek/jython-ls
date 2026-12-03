package jythonls.core.java;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

class ClassIndexTest {
    static ClassIndex jar(String prop) {
        ClassSource s = new JarClassSource(Collections.singletonList(new File(System.getProperty(prop))), null);
        return new ClassIndex(Collections.singletonList(s));
    }

    @Test
    void listsJdkPackagesAndClasses() {
        ClassIndex idx = new ClassIndex(Collections.<ClassSource>singletonList(new JdkClassSource()));
        assertTrue(idx.isPackage("java.util"));
        assertTrue(idx.subPackages("java").contains("util"));
        assertTrue(idx.subPackages("").contains("java"));
        List<String> cls = idx.classesIn("java.util");
        assertTrue(cls.contains("ArrayList"));
        assertFalse(cls.contains("ArrayList$Itr"));
        assertFalse(cls.contains("Itr"));
    }

    @Test
    void listsJarWithoutLoading() {
        ClassIndex idx = jar("testlib.jar");
        assertTrue(idx.isPackage("testlib"));
        assertTrue(idx.isPackage("testlib.broken"));
        assertFalse(idx.isPackage("testlib.missing"));
        Set<String> got = new HashSet<String>(idx.classesIn("testlib"));
        assertTrue(got.containsAll(Arrays.asList("Account", "Base", "Named", "Cursor", "Explodes")), got.toString());
        assertFalse(got.contains("Account$Item"));
        assertEquals(Collections.singletonList("UsesMissing"), idx.classesIn("testlib.broken"));
    }
}
