package jythonls.cli;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class MainTest {
    @TempDir Path dir;

    private String out;
    private String err;

    private int run(String... args) throws Exception {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        ByteArrayOutputStream e = new ByteArrayOutputStream();
        int code = Main.run(args, new PrintStream(o, true, "UTF-8"), new PrintStream(e, true, "UTF-8"));
        out = new String(o.toByteArray(), StandardCharsets.UTF_8);
        err = new String(e.toByteArray(), StandardCharsets.UTF_8);
        return code;
    }

    private String file(String name, String text) throws Exception {
        Path p = dir.resolve(name);
        Files.write(p, text.getBytes(StandardCharsets.UTF_8));
        return p.toString();
    }

    @Test
    void cleanFileExitsZero() throws Exception {
        assertEquals(0, run("lint", file("ok.py", "import os\nprint os.sep\n")));
        assertEquals("", out);
        assertEquals("", err);
    }

    @Test
    void undefinedNameExitsOneWithFormattedLine() throws Exception {
        String f = file("a.py", "print x\n");
        assertEquals(1, run("lint", f));
        assertTrue(out.contains(f + ":1:7: error [undefined-name] undefined name 'x'"), out);
    }

    @Test
    void globalsFlagSuppresses() throws Exception {
        String f = file("a.py", "print x, y\n");
        assertEquals(0, run("lint", "--globals", "x,y", f));
        assertEquals(1, run("lint", "--globals", "x", f));
        assertTrue(out.contains("undefined name 'y'"), out);
        assertFalse(out.contains("undefined name 'x'"), out);
    }

    @Test
    void noHintsHidesUnused() throws Exception {
        String f = file("u.py", "import os\n");
        assertEquals(0, run("lint", f));
        assertTrue(out.contains(":1:8: hint [unused-import] 'os' imported but unused"), out);
        assertEquals(0, run("lint", "--no-hints", f));
        assertEquals("", out);
    }

    @Test
    void helpListsEveryFlag() throws Exception {
        assertEquals(0, run("--help"));
        for (String flag : new String[] {"--globals", "--no-hints", "--help", "--version", "lint"}) {
            assertTrue(out.contains(flag), flag + " missing from:\n" + out);
        }
    }

    @Test
    void versionPrintsName() throws Exception {
        assertEquals(0, run("--version"));
        assertTrue(out.startsWith("jython-ls "), out);
    }

    @Test
    void missingFileExitsTwo() throws Exception {
        String missing = dir.resolve("nope.py").toString();
        assertEquals(2, run("lint", missing));
        assertTrue(err.contains(missing), err);
    }

    @Test
    void usageErrorsExitTwo() throws Exception {
        assertEquals(2, run());
        assertEquals(2, run("lint"));
        assertEquals(2, run("lint", "--bogus", file("a.py", "pass\n")));
        assertEquals(2, run("frobnicate"));
        assertEquals(2, run("lint", "--globals"));
        assertTrue(err.contains("--help"), err);
    }

    @Test
    void severalFilesAndUnreadableOneStillLintsTheRest() throws Exception {
        String bad = file("bad.py", "print y\n");
        String missing = dir.resolve("nope.py").toString();
        assertEquals(2, run("lint", missing, bad));
        assertTrue(out.contains(bad + ":1:7: error [undefined-name]"), out);
    }

    @Test
    void readsUtf8() throws Exception {
        String f = file("ar.py", "s = u'مرحبا' + )\n");
        assertEquals(1, run("lint", f));
        assertTrue(out.contains(f + ":1:16: error [syntax]"), out);
    }

    @Test
    void completeFromImport() throws Exception {
        String f = file("c.py", "from java.util import Arr");
        assertEquals(0, run("complete", f, "1:26"));
        assertTrue(out.contains("\nArrayList\tclass\t") || out.startsWith("ArrayList\tclass\t"), out);
        assertTrue(out.contains("Arrays\t"), out);
        assertFalse(out.contains("HashMap"), out);
    }

    @Test
    void hoverPrintsType() throws Exception {
        String f = file("h.py", "from java.util import ArrayList\nl = ArrayList()\nprint l\n");
        assertEquals(0, run("hover", f, "3:8"));
        assertTrue(out.contains("(variable) l: ArrayList"), out);
        assertEquals(0, run("hover", f, "3:2")); // a keyword: nothing printed, still success
        assertEquals("", out);
    }

    @Test
    void definitionPrintsLocationAndOutline() throws Exception {
        String f = file("d.py", "from java.util import ArrayList\nl = ArrayList()\nl.add(1)\nx = 1\nprint x\n");
        assertEquals(0, run("definition", f, "5:7"));
        assertEquals(f + ":4:1" + System.lineSeparator(), out);
        assertEquals(0, run("definition", f, "3:4"));
        assertTrue(out.startsWith("jythonls:/java/java/util/ArrayList.java:"), out);
        assertTrue(out.contains("    package java.util;"), out);
    }

    @Test
    void referencesAndRename() throws Exception {
        String f = file("r.py", "x = 1\nprint x\nprint len([x])\n");
        assertEquals(0, run("references", f, "1:1"));
        assertEquals(f + ":1:1\n" + f + ":2:7\n" + f + ":3:12\n", out.replace("\r\n", "\n"));
        assertEquals(0, run("rename", f, "2:7", "y"));
        assertEquals("y = 1\nprint y\nprint len([y])\n", out.replace("\r\n", "\n"));
        assertEquals(1, run("rename", f, "3:7", "size")); // a builtin
        assertTrue(err.contains("built-in"), err);
        assertEquals(2, run("rename", f, "2:7"));
    }

    @Test
    void tokensPrintsDecodedTokens() throws Exception {
        String f = file("t.py", "from java.util import ArrayList\ndef f(a):\n    return len(ArrayList())\n");
        assertEquals(0, run("tokens", f));
        String o = out.replace("\r\n", "\n");
        assertTrue(o.contains("2:5 1 function declaration\n"), o);
        assertTrue(o.contains("2:7 1 parameter declaration\n"), o);
        assertTrue(o.contains("3:12 3 function defaultLibrary\n"), o);
        assertTrue(o.contains("3:16 9 class\n"), o);
        assertEquals(2, run("tokens", f, "1:1"));
    }

    @Test
    void signaturePrintsOverloadsWithActiveMarked() throws Exception {
        String f = file("s.py", "from java.util import ArrayList\nx = ArrayList(");
        assertEquals(0, run("signature", f, "2:16"));
        assertTrue(out.contains("ArrayList(int)"), out);
        assertEquals(1, out.split("(?m)^> ", -1).length - 1, out);
    }

    @Test
    void classpathDirectoryAddsJars() throws Exception {
        // not under @TempDir: the engine keeps the copied jar open and Windows cannot delete it until exit
        Path libs = Files.createTempDirectory("jls-libs");
        libs.toFile().deleteOnExit();
        Files.copy(Paths.get(System.getProperty("testlib.jar")), libs.resolve("testlib.jar"));
        Files.copy(Paths.get(System.getProperty("testlib.sources")), libs.resolve("testlib-sources.jar"));
        libs.resolve("testlib.jar").toFile().deleteOnExit();
        libs.resolve("testlib-sources.jar").toFile().deleteOnExit();
        String f = file("t.py", "from testlib import Acc");
        assertEquals(0, run("complete", "--classpath", libs.toString(), f, "1:24"));
        assertTrue(out.startsWith("Account\t"), out);
        assertEquals(0, run("complete", f, "1:24")); // without it the package is unknown
        assertEquals("", out);

        String g = file("u.py", "from testlib import Account\na = Account()\na.set(\"k\", ");
        assertEquals(0, run("signature", "--classpath", libs.toString(), g, "3:12"));
        assertTrue(out.contains("set(String key, String value, long flags)"), out);
        String bad = file("v.py", "from testlib import Nope\n");
        assertEquals(0, run("lint", bad)); // testlib is unknown without the classpath, so nothing to check
        assertEquals(1, run("lint", "--classpath", libs.toString(), bad));
        assertTrue(out.contains("cannot import name 'Nope'"), out);
    }

    @Test
    void docpathSuppliesJavadocToHover() throws Exception {
        String docs = Paths.get(MainTest.class.getResource("/docs/java8").toURI()).toString();
        String f = file("d.py", "from testlib import Account\na = Account()\na.set(\"k\", \"v\", 1)\n");
        // a copy without the -sources.jar that sits next to the original; not under @TempDir (the jar stays open)
        Path libs = Files.createTempDirectory("jls-doclib");
        libs.toFile().deleteOnExit();
        Files.copy(Paths.get(System.getProperty("testlib.jar")), libs.resolve("testlib.jar"));
        libs.resolve("testlib.jar").toFile().deleteOnExit();
        String cp = libs.resolve("testlib.jar").toString();
        assertEquals(0, run("hover", "--classpath", cp, f, "3:4"));
        assertFalse(out.contains("Sets a value with flags."), out);
        assertEquals(0, run("hover", "--classpath", cp, "--docpath", docs, f, "3:4"));
        assertTrue(out.contains("Sets a value with flags.") && out.contains("`key` the attribute key"), out);
        assertEquals(2, run("hover", "--docpath"));
        assertTrue(err.contains("--docpath needs a value"), err);
    }

    @Test
    void jythonHomeAddsModules() throws Exception {
        String f = file("j.py", "import js");
        assertEquals(0, run("complete", "--jython-home", System.getProperty("jython.standalone"), f, "1:10"));
        assertTrue(out.startsWith("json\t"), out);
    }

    @Test
    void queryUsageErrors() throws Exception {
        String f = file("q.py", "x = 1\n");
        assertEquals(2, run("complete", f));
        assertEquals(2, run("complete", f, "1-3"));
        assertEquals(2, run("complete", f, "0:1"));
        assertEquals(2, run("hover", dir.resolve("nope.py").toString(), "1:1"));
        assertEquals(2, run("complete", "--classpath"));
    }

    @Test
    void helpListsNewCommandsAndFlags() throws Exception {
        assertEquals(0, run("--help"));
        for (String w : new String[] {"complete", "hover", "signature", "definition", "--classpath", "--jython-home", "<line>:<col>"}) {
            assertTrue(out.contains(w), w + " missing from:\n" + out);
        }
    }
}
