package jythonls.core.java;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Collections;
import java.util.Enumeration;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;
import jythonls.core.Analysis;
import jythonls.core.Engine;
import jythonls.core.EngineConfig;
import jythonls.core.features.CompletionItem;
import jythonls.core.features.Hover;
import jythonls.core.host.DocumentContext;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class DocSourcesTest {
    @TempDir
    Path tmp;

    private static File res(String p) throws Exception {
        return new File(DocSourcesTest.class.getResource("/docs/" + p).toURI());
    }

    private static final List<String> SSL = Arrays.asList("String", "String", "long");

    private static void checkAccountDocs(DocSource d) {
        String cls = d.classDoc("testlib.Account");
        assertNotNull(cls);
        assertTrue(cls.startsWith("A small account."), cls);

        String set = d.javadoc("testlib.Account", "set", SSL);
        assertNotNull(set);
        assertTrue(set.startsWith("Sets a value with flags."), set);
        assertTrue(set.contains("Use `Base` for the rest:"), set);
        assertTrue(set.contains("```\nacc.set(\"k\", \"v\", 1L)\n```"), set);
        assertTrue(set.contains("`key` the attribute key"), set);
        assertTrue(set.contains("`value` the new value & more"), set);
        assertTrue(set.contains("`flags` access flags"), set);
        assertTrue(set.contains("Throws `IllegalArgumentException` if the key is empty"), set);
        assertFalse(set.contains("other") || set.contains("See Also") || set.contains("<"), set);

        assertEquals("Sets a string value.", d.javadoc("testlib.Account", "set", Arrays.asList("String", "String")));
        assertEquals("Sets an integer value.", d.javadoc("testlib.Account", "set", Arrays.asList("String", "int")));
        String name = d.javadoc("testlib.Account", "getName", Collections.<String>emptyList());
        assertTrue(name.startsWith("Returns the account name."), name);
        assertTrue(name.contains("Returns the name, never `null`"), name);
        assertEquals("Creates an empty account.", d.javadoc("testlib.Account", "Account", Collections.<String>emptyList()));
        assertEquals("The largest value an attribute may take.", d.javadoc("testlib.Account", "MAX", null));
        assertNull(d.javadoc("testlib.Account", "nosuch", Collections.<String>emptyList()));
        assertNull(d.javadoc("testlib.NoSuchClass", "x", Collections.<String>emptyList()));
        assertNull(d.classDoc("testlib.NoSuchClass"));
    }

    @Test
    void javadocHtmlDirectoryJava8Anchors() throws Exception {
        checkAccountDocs(DocSources.open(res("java8")));
    }

    @Test
    void javadocHtmlDirectoryModernIds() throws Exception {
        checkAccountDocs(DocSources.open(res("modern")));
    }

    @Test
    void javadocHtmlInZipsWithAPrefixFolder() throws Exception {
        File zip = zip(tmp.resolve("api.zip"), res("java8"), "apidocs/");
        checkAccountDocs(DocSources.open(zip));
        File jar = zip(tmp.resolve("lib-javadoc.jar"), res("modern"), "");
        checkAccountDocs(DocSources.open(jar));
    }

    @Test
    void javadocOfNestedClassesAndArrays() throws Exception {
        DocSource d = DocSources.open(res("java8"));
        assertEquals("Turns a character array into text.\n\n`data` the characters", d.javadoc("java.lang.String", "valueOf", Arrays.asList("char[]")));
        assertEquals("Turns an int into text.\n\n`i` the number", d.javadoc("java.lang.String", "valueOf", Arrays.asList("int")));
        assertTrue(d.javadoc("java.lang.String", "valueOf", Arrays.asList("Object")).contains("Returns the text, `\"null\"` for null"));
    }

    @Test
    void sourceArchivesAndDirectories() throws Exception {
        File sourcesJar = new File(System.getProperty("testlib.sources"));
        // a -sources.jar
        DocSource a = DocSources.open(sourcesJar);
        assertTrue(a.javadoc("testlib.Account", "set", SSL).startsWith("Sets a value with flags."));
        assertEquals("Sets an integer value.", a.javadoc("testlib.Account", "set", Arrays.asList("String", "int")));
        // a JDK-style src.zip: module folders in front
        File src = copyZip(sourcesJar, tmp.resolve("src.zip"), "demo.base/");
        assertEquals("Sets a string value.", DocSources.open(src).javadoc("testlib.Account", "set", Arrays.asList("String", "String")));
        // a source directory
        Path dir = Files.createDirectory(tmp.resolve("srcdir"));
        unzip(sourcesJar, dir);
        assertEquals("Sets a string value.", DocSources.open(dir.toFile()).javadoc("testlib.Account", "set", Arrays.asList("String", "String")));
        // an extracted src.zip: module folder inside the directory
        Path ext = Files.createDirectory(tmp.resolve("ext"));
        unzip(src, ext);
        assertEquals("Sets a string value.", DocSources.open(ext.toFile()).javadoc("testlib.Account", "set", Arrays.asList("String", "String")));
        // class and field docs from source
        assertNull(a.javadoc("testlib.Account", "nosuch", Collections.<String>emptyList()));
    }

    @Test
    void nothingIsOpenedUntilADocIsNeeded() throws Exception {
        File api = zip(tmp.resolve("lazy-javadoc.jar"), res("java8"), "");
        EngineConfig c = new EngineConfig();
        c.classpath.add(new File(System.getProperty("testlib.jar")));
        c.docPaths.add(api);
        c.docPaths.add(new File(tmp.toFile(), "missing-docs.zip")); // a bad entry is not an error
        int before = DocArchive.opened();
        Engine e = new Engine(c);
        e.classes();
        e.analyse("file:///t.py", "from testlib import Account\nacc = Account()\nacc.set(1, 2)\n", DocumentContext.EMPTY).diagnostics();
        assertEquals(before, DocArchive.opened());
        Hover h = e.analyse("file:///t.py", "from testlib import Account\nacc = Account()\nacc.set(\"k\", \"v\", 1)\n",
                DocumentContext.EMPTY).hover(2, 5);
        assertNotNull(h);
        assertTrue(h.markdown.contains("Sets a value with flags."), h.markdown);
        assertTrue(DocArchive.opened() > before);
    }

    @Test
    void parsedPagesAreBounded() throws Exception {
        Path dir = Files.createDirectory(tmp.resolve("many"));
        Path pkg = Files.createDirectory(dir.resolve("p"));
        String page = new String(Files.readAllBytes(res("java8/java/lang/String.html").toPath()), StandardCharsets.UTF_8);
        for (int i = 0; i < 150; i++) Files.write(pkg.resolve("C" + i + ".html"), page.getBytes(StandardCharsets.UTF_8));
        DocSource d = DocSources.open(dir.toFile());
        for (int i = 0; i < 150; i++) {
            assertNotNull(d.classDoc("p.C" + i));
        }
        assertTrue(HtmlDocs.CACHE_SIZE <= 64);
        assertTrue(DocSources.cachedPages(d) <= HtmlDocs.CACHE_SIZE, "cached " + DocSources.cachedPages(d));
    }

    // ---- through the engine -------------------------------------------------------------

    private static Analysis analyse(Engine e, String text) {
        return e.analyse("file:///t.py", text, DocumentContext.EMPTY);
    }

    @Test
    void hoverShowsDocsForMembersClassesAndStaticCalls() throws Exception {
        EngineConfig c = new EngineConfig();
        c.classpath.add(new File(System.getProperty("testlib.jar")));
        c.docPaths.add(res("modern"));
        c.docPaths.add(res("java8")); // second, also has java.lang.String
        c.javaHome = tmp.toFile(); // no JDK src.zip: only the doc paths
        Engine e = new Engine(c);
        Hover h = analyse(e, "from testlib import Account\nacc = Account()\nacc.set(\"k\", \"v\", 1)\n").hover(2, 5);
        assertTrue(h.markdown.contains("Sets a value with flags.") && h.markdown.contains("`key` the attribute key"), h.markdown);
        Hover cls = analyse(e, "from testlib import Account\nAccount\n").hover(1, 3);
        assertTrue(cls.markdown.contains("A small account."), cls.markdown);
        Hover str = analyse(e, "from java.lang import String\nString.valueOf(1)\n").hover(1, 9);
        assertNotNull(str);
        assertTrue(str.markdown.contains("Turns an int into text."), str.markdown);
    }

    @Test
    void completionItemsCarryTheDocs() throws Exception {
        EngineConfig c = new EngineConfig();
        c.classpath.add(new File(System.getProperty("testlib.jar")));
        c.docPaths.add(res("java8"));
        Engine e = new Engine(c);
        String text = "from testlib import Account\nacc = Account()\nacc.\n";
        String doc = null;
        for (CompletionItem i : analyse(e, text).completion(2, 4)) if (i.label.equals("getName")) doc = i.documentation;
        assertNotNull(doc);
        assertTrue(doc.startsWith("Returns the account name."), doc);
    }

    @Test
    void theJdkSourceZipIsUsedWhenNothingElseCoversJava() throws Exception {
        for (String layout : new String[] {"lib/src.zip", "src.zip", "../src.zip"}) {
            Path home = Files.createDirectories(tmp.resolve("home-" + layout.replace('/', '_').replace('.', '_')).resolve("jre"));
            Path zipPath = home.resolve(layout).normalize();
            Files.createDirectories(zipPath.getParent());
            String prefix = layout.startsWith("lib") ? "java.base/" : "";
            writeZip(zipPath, prefix + "java/util/ArrayList.java",
                    "package java.util;\npublic class ArrayList<E> {\n"
                            + "    /** Grows the list when needed.\n     * @param minCapacity the wanted size */\n"
                            + "    public void ensureCapacity(int minCapacity) {}\n"
                            + "    /** Adds one element. */\n    public boolean add(E e) { return true; }\n}\n");
            EngineConfig c = new EngineConfig();
            c.javaHome = home.toFile();
            Engine e = new Engine(c);
            Hover h = analyse(e, "from java.util import ArrayList\nlst = ArrayList()\nlst.add(1)\n").hover(2, 5);
            assertNotNull(h, layout);
            assertTrue(h.markdown.contains("Adds one element."), layout + ": " + h.markdown);
            String doc = null;
            for (CompletionItem i : analyse(e, "from java.util import ArrayList\nlst = ArrayList()\nlst.\n").completion(2, 4)) {
                if (i.label.equals("ensureCapacity")) doc = i.documentation;
            }
            assertNotNull(doc, layout);
            assertTrue(doc.startsWith("Grows the list when needed."), doc);
        }
    }

    @Test
    void aDocPathBeatsTheJdkSourceZip() throws Exception {
        Path home = Files.createDirectories(tmp.resolve("jdk"));
        writeZip(home.resolve("src.zip"), "java/util/ArrayList.java",
                "package java.util;\npublic class ArrayList<E> {\n    /** From the JDK zip. */\n    public boolean add(E e) { return true; }\n}\n");
        Path mine = Files.createDirectories(tmp.resolve("mine/java/util"));
        Files.write(mine.resolve("ArrayList.java"), ("package java.util;\npublic class ArrayList<E> {\n"
                + "    /** From the doc path. */\n    public boolean add(E e) { return true; }\n}\n").getBytes(StandardCharsets.UTF_8));
        EngineConfig c = new EngineConfig();
        c.javaHome = home.toFile();
        c.docPaths.add(tmp.resolve("mine").toFile());
        Hover h = analyse(new Engine(c), "from java.util import ArrayList\nlst = ArrayList()\nlst.add(1)\n").hover(2, 5);
        assertTrue(h.markdown.contains("From the doc path."), h.markdown);
        assertFalse(h.markdown.contains("From the JDK zip."), h.markdown);
    }

    // ---- helpers ----------------------------------------------------------------------------

    private static File zip(Path out, File dir, String prefix) throws IOException {
        try (ZipOutputStream z = new ZipOutputStream(Files.newOutputStream(out))) {
            Files.walk(dir.toPath()).filter(Files::isRegularFile).forEach(p -> {
                try {
                    z.putNextEntry(new ZipEntry(prefix + dir.toPath().relativize(p).toString().replace('\\', '/')));
                    z.write(Files.readAllBytes(p));
                    z.closeEntry();
                } catch (IOException ex) {
                    throw new RuntimeException(ex);
                }
            });
        }
        return out.toFile();
    }

    private static File copyZip(File from, Path to, String prefix) throws IOException {
        try (ZipFile in = new ZipFile(from); ZipOutputStream z = new ZipOutputStream(Files.newOutputStream(to))) {
            for (Enumeration<? extends ZipEntry> en = in.entries(); en.hasMoreElements(); ) {
                ZipEntry e = en.nextElement();
                if (e.isDirectory()) continue;
                z.putNextEntry(new ZipEntry(prefix + e.getName()));
                try (InputStream is = in.getInputStream(e)) {
                    byte[] b = new byte[8192];
                    for (int n; (n = is.read(b)) > 0; ) z.write(b, 0, n);
                }
                z.closeEntry();
            }
        }
        return to.toFile();
    }

    private static void unzip(File zip, Path into) throws IOException {
        try (ZipFile in = new ZipFile(zip)) {
            for (Enumeration<? extends ZipEntry> en = in.entries(); en.hasMoreElements(); ) {
                ZipEntry e = en.nextElement();
                if (e.isDirectory()) continue;
                Path p = into.resolve(e.getName());
                Files.createDirectories(p.getParent());
                try (InputStream is = in.getInputStream(e); OutputStream os = Files.newOutputStream(p)) {
                    byte[] b = new byte[8192];
                    for (int n; (n = is.read(b)) > 0; ) os.write(b, 0, n);
                }
            }
        }
    }

    private static void writeZip(Path out, String entry, String text) throws IOException {
        try (ZipOutputStream z = new ZipOutputStream(Files.newOutputStream(out))) {
            z.putNextEntry(new ZipEntry(entry));
            z.write(text.getBytes(StandardCharsets.UTF_8));
            z.closeEntry();
        }
    }
}
