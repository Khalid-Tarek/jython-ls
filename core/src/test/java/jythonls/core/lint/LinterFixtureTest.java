package jythonls.core.lint;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.DynamicTest.dynamicTest;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import jythonls.core.Diagnostic;
import jythonls.core.Engine;
import jythonls.core.EngineConfig;
import jythonls.core.host.DocumentContext;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;

class LinterFixtureTest {
    private static final Pattern EXPECT = Pattern.compile("#\\s*((?:!\\S+\\s*)+)$");

    private static File[] fixtures() throws Exception {
        File dir = new File(LinterFixtureTest.class.getResource("/lint").toURI());
        File[] files = dir.listFiles();
        Arrays.sort(files);
        return files;
    }

    private static String read(File f) throws Exception {
        return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
    }

    /** Lines ending in {@code # !code1 !code2} expect exactly those codes on that line. */
    private static Set<String> expected(String text) {
        Set<String> out = new TreeSet<String>();
        String[] lines = text.split("\n", -1);
        for (int i = 0; i < lines.length; i++) {
            Matcher m = EXPECT.matcher(lines[i].trim());
            if (!m.find()) continue;
            for (String code : m.group(1).trim().split("\\s+")) out.add(i + ":" + code.substring(1));
        }
        return out;
    }

    private static Set<String> actual(List<Diagnostic> ds) {
        Set<String> out = new TreeSet<String>();
        for (Diagnostic d : ds) out.add(d.range.startLine + ":" + d.code);
        return out;
    }

    @TestFactory
    List<DynamicTest> fixtures_match_their_expectations() throws Exception {
        List<DynamicTest> tests = new ArrayList<DynamicTest>();
        for (final File f : fixtures()) {
            if (f.getName().equals("host.py")) continue; // needs options, see hostGlobalsSuppressUndefined
            tests.add(dynamicTest(f.getName(), new org.junit.jupiter.api.function.Executable() {
                public void execute() throws Throwable {
                    String text = read(f);
                    List<Diagnostic> ds;
                    if (text.startsWith("# classpath: testlib")) {
                        EngineConfig c = new EngineConfig();
                        c.classpath.add(new File(System.getProperty("testlib.jar")));
                        ds = Linter.lint(new Engine(c).analyse("file:///" + f.getName(), text, DocumentContext.EMPTY));
                    } else {
                        ds = Linter.lint("file:///" + f.getName(), text, new LintOptions());
                    }
                    assertEquals(expected(text), actual(ds), ds.toString());
                }
            }));
        }
        return tests;
    }

    @Test
    void hostGlobalsSuppressUndefined() throws Exception {
        String text = read(new File(LinterFixtureTest.class.getResource("/lint/host.py").toURI()));
        LintOptions o = new LintOptions();
        o.globals.add("context");
        o.globals.add("service");
        assertEquals(new ArrayList<Diagnostic>(), Linter.lint("u", text, o));

        List<Diagnostic> ds = Linter.lint("u", text, new LintOptions());
        assertEquals(new TreeSet<String>(Arrays.asList("0:undefined-name", "1:undefined-name")), actual(ds));
    }

    @Test
    void neverThrows() throws Exception {
        String text = read(new File(LinterFixtureTest.class.getResource("/lint/broken-bracket.py").toURI()));
        for (int i = 0; i <= text.length(); i++) {
            assertNotNull(Linter.lint("u", text.substring(0, i), new LintOptions()));
        }
    }

    @Test
    void unusedHintsCanBeSwitchedOff() throws Exception {
        String text = read(new File(LinterFixtureTest.class.getResource("/lint/unused.py").toURI()));
        LintOptions o = new LintOptions();
        o.unusedHints = false;
        assertEquals(new ArrayList<Diagnostic>(), Linter.lint("u", text, o));
    }

    @Test
    void sortedByPositionThenCode() {
        List<Diagnostic> ds = Linter.lint("u", "print b\nprint a\nimport os\nx = (\n", new LintOptions());
        assertTrue(ds.size() >= 3);
        for (int i = 1; i < ds.size(); i++) {
            Diagnostic p = ds.get(i - 1), d = ds.get(i);
            int c = Integer.compare(p.range.startLine, d.range.startLine);
            if (c == 0) c = Integer.compare(p.range.startCol, d.range.startCol);
            if (c == 0) c = p.code.compareTo(d.code);
            assertTrue(c <= 0, ds.toString());
        }
    }

    @Test
    void messagesAndSeverities() {
        List<Diagnostic> ds = Linter.lint("u", "import os\ndef f():\n  x = 1\n  return y\n", new LintOptions());
        List<String> lines = new ArrayList<String>();
        for (Diagnostic d : ds) lines.add(d.toString());
        Collections.sort(lines);
        assertEquals(Arrays.asList(
                "1:8 hint unused-import 'os' imported but unused",
                "3:3 hint unused-variable local variable 'x' is assigned but never used",
                "4:10 error undefined-name undefined name 'y'"), lines);
    }

    @Test
    void usesOfSymbolSurviveHostGlobalsSet() {
        Set<String> g = new HashSet<String>(Arrays.asList("context"));
        LintOptions o = new LintOptions();
        o.globals = g;
        assertEquals(0, Linter.lint("u", "context.x = 1\n", o).size());
    }
}
