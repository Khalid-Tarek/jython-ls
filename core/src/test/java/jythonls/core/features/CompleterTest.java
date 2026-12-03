package jythonls.core.features;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import jythonls.core.Analysis;
import jythonls.core.Engine;
import jythonls.core.EngineConfig;
import jythonls.core.Range;
import jythonls.core.host.CallSite;
import jythonls.core.host.DocumentContext;
import jythonls.core.host.HostHook;
import jythonls.core.host.HostHookAdapter;
import jythonls.core.host.Snippet;
import jythonls.core.types.TypeRef;
import org.junit.jupiter.api.Test;

class CompleterTest {
    private static final TypeRef ACCOUNT = TypeRef.javaInstance("testlib.Account");

    private static EngineConfig config(HostHook hook, boolean jythonHome) {
        EngineConfig c = new EngineConfig();
        c.classpath.add(new File(System.getProperty("testlib.jar")));
        if (jythonHome) c.jythonHome = new File(System.getProperty("jython.standalone"));
        if (hook != null) c.hook = hook;
        return c;
    }

    private static final Engine ENGINE = new Engine(config(null, false));

    private static List<CompletionItem> complete(Engine e, DocumentContext ctx, String marked) {
        int i = marked.indexOf('|');
        String text = marked.substring(0, i) + marked.substring(i + 1);
        String before = marked.substring(0, i);
        int line = before.length() - before.replace("\n", "").length();
        int col = i - (before.lastIndexOf('\n') + 1);
        Analysis a = e.analyse("file:///t.py", text, ctx);
        return a.completion(line, col);
    }

    private static List<CompletionItem> complete(String marked) {
        return complete(ENGINE, DocumentContext.EMPTY, marked);
    }

    private static List<String> labels(List<CompletionItem> items) {
        List<String> out = new ArrayList<String>();
        for (CompletionItem i : items) out.add(i.label);
        return out;
    }

    private static CompletionItem item(List<CompletionItem> items, String label) {
        for (CompletionItem i : items) if (i.label.equals(label)) return i;
        return null;
    }

    private static void assertHas(List<CompletionItem> items, String... names) {
        for (String n : names) assertTrue(labels(items).contains(n), n + " in " + labels(items));
    }

    private static void assertLacks(List<CompletionItem> items, String... names) {
        for (String n : names) assertFalse(labels(items).contains(n), n + " in " + labels(items));
    }

    private static void assertNoPlaceholder(List<CompletionItem> items) {
        for (CompletionItem i : items) {
            assertFalse(i.label.contains("__jls__"), i.label);
            assertFalse(String.valueOf(i.detail).contains("__jls__"), String.valueOf(i.detail));
        }
    }

    @Test
    void fromPackageImport() {
        List<CompletionItem> r = complete("from java.util import Arr|");
        assertHas(r, "ArrayList", "Arrays");
        assertLacks(r, "HashMap", "getName", "len", "for", "ArrayPrefixHelpers"); // not public
        for (CompletionItem i : r) assertTrue(i.kind == CompletionKind.CLASS || i.kind == CompletionKind.INTERFACE
                    || i.kind == CompletionKind.PACKAGE, i.label);
        Range rep = item(r, "ArrayList").replace;
        assertEquals(new Range(0, 22, 0, 25), rep); // replaces "Arr"
    }

    @Test
    void fromImportAfterComma() {
        assertHas(complete("from java.util import List, Arr|"), "ArrayList");
    }

    @Test
    void bareFrom() {
        List<CompletionItem> r = complete("from |");
        assertHas(r, "java", "javax", "testlib");
        assertLacks(r, "len", "for", "def", "ifmain", "_ast", "__builtin__");
        for (CompletionItem i : r) {
            assertTrue(i.kind == CompletionKind.PACKAGE || i.kind == CompletionKind.MODULE, i.label + " " + i.kind);
        }
    }

    @Test
    void fromImportParenthesisedAcrossLines() {
        List<CompletionItem> r = complete("from java.util import (List,\n    Arr|");
        assertHas(r, "ArrayList", "Arrays");
        assertLacks(r, "HashMap", "len");
        assertEquals(new Range(1, 4, 1, 7), item(r, "ArrayList").replace);
        assertHas(complete("from java.util import (\n    Arr|"), "ArrayList");
        assertTrue(complete("x = foo(\n    Arr|").stream().noneMatch(i -> i.label.equals("ArrayList")));
    }

    @Test
    void importDotted() {
        List<CompletionItem> r = complete("import java.ut|");
        assertHas(r, "util");
        assertLacks(r, "lang", "len");
    }

    @Test
    void memberOfJavaInstance() {
        List<CompletionItem> r = complete("from testlib import Account\na = Account()\na.|");
        assertHas(r, "getName", "name", "set", "baseMethod", "active", "toString");
        assertLacks(r, "MAX", "len", "for");
        assertEquals("3 overloads", item(r, "set").detail);
        assertEquals(CompletionKind.PROPERTY, item(r, "name").kind);
        assertEquals(CompletionKind.METHOD, item(r, "getName").kind);
        assertEquals(1, Collections.frequency(labels(r), "set"));
        assertNoPlaceholder(r);
    }

    @Test
    void memberPrefixFilters() {
        List<CompletionItem> r = complete("from testlib import Account\na = Account()\nx = a.getN|");
        assertEquals(Collections.singletonList("getName"), labels(r));
        assertEquals(new Range(2, 6, 2, 10), r.get(0).replace);
    }

    @Test
    void staticMembers() {
        List<CompletionItem> r = complete("from testlib import Account\nAccount.|");
        assertHas(r, "MAX", "Item");
        assertLacks(r, "getName", "Account");
    }

    @Test
    void unknownReceiverIsEmpty() {
        assertTrue(complete("def f(p):\n  p.|").isEmpty());
        assertTrue(complete("x = nosuch.|").isEmpty());
    }

    @Test
    void halfTypedAfterOpenParenAbove() {
        List<CompletionItem> r = complete("from testlib import Account\nx = foo(\na = Account()\na.|");
        assertHas(r, "getName");
        assertNoPlaceholder(r);
    }

    @Test
    void halfTypedInsideCallAndCompoundHeader() {
        assertHas(complete("from testlib import Account\na = Account()\nprint foo(a.|"), "getName");
        assertHas(complete("from testlib import Account\na = Account()\nif a.|"), "getName");
        assertHas(complete("from testlib import Account\na = Account()\nfor x in a.items().|"), "size");
    }

    @Test
    void statementStartHasSnippetsAndScope() {
        List<CompletionItem> r = complete("def f(a):\n    x = 1\n    |");
        assertHas(r, "a", "x", "f", "len", "for", "while", "def", "ifmain", "try/except", "print");
        assertTrue(item(r, "for") != null);
        boolean snippet = false;
        for (CompletionItem i : r) snippet |= i.kind == CompletionKind.SNIPPET && i.label.equals("for") && i.snippet;
        assertTrue(snippet);
        assertNoPlaceholder(r);

        List<CompletionItem> e = complete("def f(a):\n    x = |");
        assertHas(e, "a", "len", "not", "lambda", "None", "True");
        assertLacks(e, "class", "def", "ifmain");
        for (CompletionItem i : e) assertFalse(i.kind == CompletionKind.SNIPPET, i.label);
    }

    @Test
    void localsAreSortedBeforeBuiltins() {
        List<CompletionItem> r = complete("def f(abc):\n    |");
        assertTrue(item(r, "abc").sortText.compareTo(item(r, "len").sortText) < 0);
    }

    private static final HostHook FAKE = new HostHookAdapter() {
        @Override
        public Map<String, TypeRef> globals(DocumentContext ctx) {
            return Collections.singletonMap("acct", ACCOUNT.withTag("A"));
        }

        @Override
        public List<CompletionItem> stringArgument(CallSite call, String prefix, DocumentContext ctx) {
            List<CompletionItem> out = new ArrayList<CompletionItem>();
            if ("child".equals(call.method) && call.argIndex == 0 && "acct".equals(call.receiverText)
                    && call.receiverType.name.equals("testlib.Account")) {
                out.add(new CompletionItem("CUSTOMER", CompletionKind.VALUE));
                out.add(new CompletionItem("ORDER", CompletionKind.VALUE));
            }
            return out;
        }

        @Override
        public List<Snippet> snippets(DocumentContext ctx, Analysis a) {
            if (!"object".equals(ctx.get("kind"))) return Collections.emptyList();
            return Collections.singletonList(new Snippet("onadd", "Object add handler", "def onadd(${1:context}):\n    $0"));
        }
    };

    @Test
    void insideStringUsesHook() {
        Engine e = new Engine(config(FAKE, false));
        List<CompletionItem> r = complete(e, DocumentContext.EMPTY, "c = acct.child(\"OR|");
        assertEquals(Collections.singletonList("ORDER"), labels(r));
        assertEquals(new Range(0, 16, 0, 18), r.get(0).replace);

        assertEquals(2, complete(e, DocumentContext.EMPTY, "c = acct.child(\"|\")").size());
        assertTrue(complete(e, DocumentContext.EMPTY, "c = acct.other(\"|\")").isEmpty());
        assertTrue(complete(e, DocumentContext.EMPTY, "c = acct.child(1, \"|\")").isEmpty());
        assertTrue(complete("x = \"a|\"").isEmpty());
    }

    @Test
    void insideCommentIsEmpty() {
        assertTrue(complete("x = 1  # Acc|").isEmpty());
        assertTrue(complete("from testlib import Account\na = Account()\na.getName()  # a.|").isEmpty());
    }

    @Test
    void hostSnippetGated() {
        Engine e = new Engine(config(FAKE, false));
        Map<String, String> obj = new HashMap<String, String>();
        obj.put("kind", "object");
        assertHas(complete(e, new DocumentContext(obj), "|"), "onadd", "for");
        Map<String, String> adhoc = new HashMap<String, String>();
        adhoc.put("kind", "adhoc");
        assertLacks(complete(e, new DocumentContext(adhoc), "|"), "onadd");
        assertHas(complete(e, new DocumentContext(adhoc), "|"), "for", "acct");
    }

    @Test
    void pythonModuleMembers() {
        Engine e = new Engine(config(null, true));
        List<CompletionItem> r = complete(e, DocumentContext.EMPTY, "import json\njson.|");
        assertHas(r, "dumps", "loads");
        assertEquals(CompletionKind.FUNCTION, item(r, "dumps").kind);
        assertNotNull(item(r, "dumps").documentation);
        assertHas(complete(e, DocumentContext.EMPTY, "import js|"), "json");
        assertHas(complete(e, DocumentContext.EMPTY, "from json import du|"), "dumps");
    }

    @Test
    void builtinTypeMembers() {
        List<CompletionItem> r = complete("s = \"x\"\ns.|");
        assertHas(r, "split", "startswith");
        assertLacks(r, "len");
        assertHas(complete("parts = \"a,b\".split(\",\")\nparts.|"), "append");
    }

    @Test
    void unionShowsEveryOption() {
        List<CompletionItem> r = complete("from testlib import Account\nif cond:\n    x = \"\"\nelse:\n    x = Account()\nx.|");
        assertHas(r, "split", "getName");
        assertTrue(item(r, "getName").detail.contains("Account"), item(r, "getName").detail);
    }

    @Test
    void importCompletionLoadsNoClasses() {
        final int[] loads = {0};
        final jythonls.core.java.JarClassSource inner = new jythonls.core.java.JarClassSource(
                Collections.singletonList(new File(System.getProperty("jython.standalone"))), null);
        EngineConfig c = new EngineConfig();
        c.includeJdk = false;
        c.extraSources.add(new jythonls.core.java.ClassSource() {
            public java.util.Set<String> packages() { return inner.packages(); }
            public List<String> classes(String pkg) { return inner.classes(pkg); }
            public Class<?> load(String fqn) { loads[0]++; return inner.load(fqn); }
            public int accessFlags(String fqn) { return inner.accessFlags(fqn); }
        });
        List<CompletionItem> r = complete(new Engine(c), DocumentContext.EMPTY, "from org.python.core import Py|");
        assertHas(r, "Py", "PyObject");
        assertLacks(r, "PyIdentityTuple", "PyMapSet"); // package-private
        assertEquals(0, loads[0]);
    }
}
