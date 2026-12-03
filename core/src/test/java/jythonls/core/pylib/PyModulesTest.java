package jythonls.core.pylib;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;

class PyModulesTest {
    private static final File STANDALONE = new File(System.getProperty("jython.standalone"));

    private static Map<String, PyMember> members(PyModuleInfo m) {
        Map<String, PyMember> out = new HashMap<String, PyMember>();
        for (PyMember x : m.members()) out.put(x.name, x);
        return out;
    }

    @Test
    void builtinModuleListed() {
        PyModules mods = new PyModules(null);
        assertTrue(mods.topLevel().contains("sys"));
        assertTrue(mods.topLevel().contains("time"));
        assertTrue(mods.exists("sys"));
        assertTrue(members(mods.module("sys")).containsKey("argv"));
    }

    @Test
    void stdlibParsedNotImported() {
        PyModules mods = new PyModules(STANDALONE);
        assertTrue(mods.topLevel().contains("json"));
        assertTrue(mods.exists("os.path"));
        assertTrue(mods.exists("json.decoder"));
        assertTrue(mods.subModules("json").contains("decoder"));
        assertTrue(members(mods.module("os")).containsKey("getcwd"));
        Map<String, PyMember> json = members(mods.module("json"));
        System.out.println("json members: " + new java.util.TreeSet<String>(json.keySet()));
        assertTrue(json.containsKey("dumps"));
        assertTrue(json.containsKey("loads"));
        assertTrue(json.get("dumps").doc.startsWith("Serialize"), json.get("dumps").doc);
        assertTrue(json.get("dumps").signature.startsWith("dumps(obj"), json.get("dumps").signature);
        assertNotNull(mods.module("json").doc);
        assertTrue(mods.module("json") == mods.module("json"), "cached");
    }

    @Test
    void jythonHomeAsDirectory() throws Exception {
        File dir = java.nio.file.Files.createTempDirectory("jh").toFile();
        File lib = new File(dir, "Lib");
        lib.mkdirs();
        java.nio.file.Files.write(new File(lib, "mymod.py").toPath(),
                "\"\"\"My doc.\"\"\"\nX = 1\n__all__ = ['f']\ndef f(a, b=2, *r, **k):\n    'fdoc'\n".getBytes("UTF-8"));
        PyModules mods = new PyModules(dir);
        assertTrue(mods.exists("mymod"));
        assertEquals("My doc.", mods.module("mymod").doc);
        Map<String, PyMember> m = members(mods.module("mymod"));
        assertTrue(m.containsKey("X") && m.containsKey("f"));
        assertEquals("f(a, b=2, *r, **k)", m.get("f").signature);
        assertEquals("fdoc", m.get("f").doc);
    }

    @Test
    void noJythonHomeIsBuiltinsOnly() {
        PyModules mods = new PyModules(null);
        assertFalse(mods.exists("json"));
        assertEquals(null, mods.module("json"));
        assertTrue(mods.subModules("json").isEmpty());
    }
}
