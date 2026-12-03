package jythonls.core.features;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import jythonls.core.Analysis;
import jythonls.core.Engine;
import jythonls.core.EngineConfig;
import jythonls.core.host.DocumentContext;
import org.junit.jupiter.api.Test;

/** The imported java.lang.String is the Java class; only values Jython converts are Python str. */
class JavaStringTest {
    private static final Engine ENGINE = engine();

    private static Engine engine() {
        try {
            EngineConfig c = new EngineConfig();
            c.classpath.add(new File(System.getProperty("testlib.jar")));
            c.docPaths.add(new File(JavaStringTest.class.getResource("/docs/java8").toURI()));
            return new Engine(c);
        } catch (java.net.URISyntaxException e) {
            throw new IllegalStateException(e);
        }
    }

    private static final String IMP = "from java.lang import String\n";

    private static Analysis at(String marked, int[] pos) {
        int i = marked.indexOf('|');
        String text = marked.substring(0, i) + marked.substring(i + 1);
        String before = marked.substring(0, i);
        pos[0] = before.length() - before.replace("\n", "").length();
        pos[1] = i - (before.lastIndexOf('\n') + 1);
        return ENGINE.analyse("file:///t.py", text, DocumentContext.EMPTY);
    }

    private static String hover(String marked) {
        int[] p = new int[2];
        Hover h = at(marked, p).hover(p[0], p[1]);
        assertNotNull(h, marked);
        return h.markdown;
    }

    private static List<String> complete(String marked) {
        int[] p = new int[2];
        List<String> out = new ArrayList<String>();
        for (CompletionItem i : at(marked, p).completion(p[0], p[1])) out.add(i.label);
        return out;
    }

    @Test
    void staticMembersOfTheClass() {
        assertTrue(hover(IMP + "String.valu|eOf(1)").contains("Turns an int into text."));
        assertTrue(hover(IMP + "String.for|mat(\"%d\", 1)").contains("Formats text with a pattern."));
        List<String> c = complete(IMP + "String.|");
        assertTrue(c.contains("valueOf") && c.contains("format") && c.contains("join") && c.contains("copyValueOf"), c.toString());
    }

    @Test
    void signatureHelpOnStatics() {
        int[] p = new int[2];
        SignatureHelp h = at(IMP + "String.format(|", p).signatureHelp(p[0], p[1]);
        assertNotNull(h);
        assertTrue(h.signatures.get(0).label.startsWith("format("), h.signatures.get(0).label);
    }

    @Test
    void instanceBuiltWithTheConstructorIsAJavaString() {
        String pre = IMP + "s = String(\"x\")\n";
        assertTrue(hover(pre + "s.tr|im()").contains("Cuts the blanks off both ends."));
        List<String> c = complete(pre + "s.|");
        assertTrue(c.contains("trim") && c.contains("toUpperCase") && c.contains("equalsIgnoreCase"), c.toString());
        assertTrue(hover(IMP + "String(\"x\").tr|im()").contains("Cuts the blanks"));
    }

    @Test
    void convertedAndLiteralStringsStayPython() {
        assertTrue(complete("s = \"x\"\ns.|").contains("upper"));
        assertTrue(hover("s = \"x\"\ns.up|per()").contains("upper"));
        String sc = "from testlib import Account\na = Account()\ns = a.getName()\ns.|";
        assertTrue(complete(sc).contains("upper"), complete(sc).toString());
    }
}
