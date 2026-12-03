package jythonls.core.features;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.util.Arrays;
import jythonls.core.Engine;
import jythonls.core.EngineConfig;
import jythonls.core.host.DocumentContext;
import org.junit.jupiter.api.Test;

class SignaturesTest {
    private static final Engine ENGINE = engine();

    private static Engine engine() {
        EngineConfig c = new EngineConfig();
        c.classpath.add(new File(System.getProperty("testlib.jar")));
        return new Engine(c);
    }

    static SignatureHelp help(String marked) {
        int i = marked.indexOf('|');
        String text = marked.substring(0, i) + marked.substring(i + 1);
        String before = marked.substring(0, i);
        int line = before.length() - before.replace("\n", "").length();
        int col = i - (before.lastIndexOf('\n') + 1);
        return ENGINE.analyse("file:///t.py", text, DocumentContext.EMPTY).signatureHelp(line, col);
    }

    private static final String ACCOUNT = "from testlib import Account\na = Account()\n";

    @Test
    void overloadsAndActiveParam() {
        SignatureHelp h = help(ACCOUNT + "a.set(\"k\", |");
        assertNotNull(h);
        assertEquals(3, h.signatures.size());
        assertEquals(1, h.activeParameter);
        SignatureHelp.Sig active = h.signatures.get(h.activeSignature);
        assertTrue(active.params.size() >= 2, active.label);
        SignatureHelp.Sig three = null;
        for (SignatureHelp.Sig s : h.signatures) if (s.params.size() == 3) three = s;
        assertEquals("set(String key, String value, long flags)", three.label);
        assertEquals(Arrays.asList("String key", "String value", "long flags"), three.params);
        assertTrue(three.doc.startsWith("Sets a value with flags."), three.doc);
        for (SignatureHelp.Sig s : h.signatures) {
            if (s.label.equals("set(String key, int value)")) assertEquals("Sets an integer value.", s.doc);
            for (String p : s.params) assertTrue(s.label.contains(p), p + " in " + s.label);
        }
    }

    @Test
    void activeSignatureFollowsArgumentTypes() {
        SignatureHelp h = help(ACCOUNT + "a.set(\"k\", 5, |");
        assertEquals(2, h.activeParameter);
        assertEquals(3, h.signatures.get(h.activeSignature).params.size()); // only the 3-arg overload has a third parameter
        SignatureHelp i = help(ACCOUNT + "a.set(\"k\", 5|");
        String label = i.signatures.get(i.activeSignature).label;
        assertTrue(label.contains("int value") || label.contains("long flags"), label);
        SignatureHelp s = help(ACCOUNT + "a.set(\"k\", \"v\", |");
        assertEquals("set(String key, String value, long flags)", s.signatures.get(s.activeSignature).label);
    }

    @Test
    void constructorSignature() {
        SignatureHelp h = help("from testlib import Account\nAccount(|");
        assertEquals(1, h.signatures.size());
        assertEquals("Account()", h.signatures.get(0).label);
        SignatureHelp l = help("from java.util import ArrayList\nx = ArrayList(|");
        boolean typeOnly = false;
        for (SignatureHelp.Sig s : l.signatures) {
            typeOnly |= s.label.equals("ArrayList(int)");
            assertFalse(s.label.contains("arg0"), s.label);
        }
        assertTrue(typeOnly, l.signatures.toString());
    }

    @Test
    void pythonFunctionSignature() {
        SignatureHelp h = help("def f(a, b=1):\n    \"\"\"Doc.\"\"\"\n    pass\nf(1, |");
        assertEquals(1, h.signatures.size());
        assertEquals("f(a, b=1)", h.signatures.get(0).label);
        assertEquals(Arrays.asList("a", "b=1"), h.signatures.get(0).params);
        assertEquals("Doc.", h.signatures.get(0).doc);
        assertEquals(1, h.activeParameter);
    }

    @Test
    void multiLineAndNestedCalls() {
        SignatureHelp h = help(ACCOUNT + "a.set(\"k\",\n      foo(1, 2),\n      |");
        assertNotNull(h);
        assertEquals(2, h.activeParameter);
        assertNull(help(ACCOUNT + "a.set(foo(1, |")); // foo is unknown: nothing to show for it
    }

    @Test
    void noHelpOutsideACall() {
        assertNull(help("x = 1|"));
        assertNull(help("x = (1, |"));
        assertNull(help(ACCOUNT + "a.set(\"k\", # |"));
        assertEquals(0, help(ACCOUNT + "a.set(\"k|").activeParameter); // inside a string argument is still that call
    }
}
