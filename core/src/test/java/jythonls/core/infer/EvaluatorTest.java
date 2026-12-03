package jythonls.core.infer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import jythonls.core.Analysis;
import jythonls.core.Engine;
import jythonls.core.EngineConfig;
import jythonls.core.features.CompletionItem;
import jythonls.core.host.CallSite;
import jythonls.core.host.DocumentContext;
import jythonls.core.host.HostHook;
import jythonls.core.host.HostHookAdapter;
import jythonls.core.types.TypeKind;
import jythonls.core.types.TypeRef;
import org.junit.jupiter.api.Test;

class EvaluatorTest {
    static final TypeRef STR = TypeRef.pyInstance("builtins.str");
    static final TypeRef ACCOUNT = TypeRef.javaInstance("testlib.Account");
    static final TypeRef ITEM = TypeRef.javaInstance("testlib.Account$Item");

    static EngineConfig config(HostHook hook) {
        EngineConfig c = new EngineConfig();
        c.classpath.add(new File(System.getProperty("testlib.jar")));
        if (hook != null) c.hook = hook;
        return c;
    }

    static final Engine ENGINE = new Engine(config(null));

    /** Text with a {@code |} cursor marker; the position is the marker's. */
    static final class Marked {
        final String text;
        final int line, col;

        Marked(String marked) {
            int i = marked.indexOf('|');
            text = marked.substring(0, i) + marked.substring(i + 1);
            String before = marked.substring(0, i);
            line = before.length() - before.replace("\n", "").length();
            col = i - (before.lastIndexOf('\n') + 1);
        }
    }

    private static TypeRef typeOf(Engine e, String marked, String name) {
        Marked m = new Marked(marked);
        Analysis a = e.analyse("file:///t.py", m.text, DocumentContext.EMPTY);
        return a.typeOfName(name, m.line, m.col);
    }

    private static TypeRef typeOf(String marked, String name) {
        return typeOf(ENGINE, marked, name);
    }

    @Test
    void literalsAndBuiltins() {
        String src = "s = \"x\"\nn = len(s)\nparts = s.split(\",\")\n|";
        assertEquals(STR, typeOf(src, "s"));
        assertEquals(TypeRef.pyInstance("builtins.int"), typeOf(src, "n"));
        TypeRef parts = typeOf(src, "parts");
        assertEquals("builtins.list", parts.name);
        assertEquals(STR, parts.element);
    }

    @Test
    void javaConstructionAndMethods() {
        String src = "from testlib import Account\na = Account()\nnm = a.getName()\nits = a.items()\n"
                + "for it in its:\n    pass\narr = a.itemArray()\nfirst = arr[0]\n|";
        assertEquals(ACCOUNT, typeOf(src, "a"));
        assertEquals(TypeRef.javaInstance("java.lang.String"), typeOf(src, "nm"));
        TypeRef its = typeOf(src, "its");
        assertEquals("java.util.List", its.name);
        assertEquals(ITEM, its.element);
        assertEquals(ITEM, typeOf(src, "it"));
        assertEquals(ITEM, typeOf(src, "first"));
    }

    @Test
    void beanPropertyType() {
        String src = "from testlib import Account\na = Account()\nn = a.name\nb = a.active\n|";
        assertEquals(TypeRef.javaInstance("java.lang.String"), typeOf(src, "n"));
        assertEquals(TypeRef.pyInstance("builtins.bool"), typeOf(src, "b"));
    }

    @Test
    void reassignmentChangesType() {
        String head = "from testlib import Account\nx = \"a\"\n";
        assertEquals(STR, typeOf(head + "|x = Account()\n", "x"));
        assertEquals(ACCOUNT, typeOf(head + "x = Account()\n|", "x"));
    }

    @Test
    void branchesUnion() {
        String src = "from testlib import Account\nif cond:\n    x = \"s\"\nelse:\n    x = Account()\n|";
        TypeRef x = typeOf(src, "x");
        assertEquals(TypeKind.UNION, x.kind);
        assertTrue(x.options.contains(STR));
        assertTrue(x.options.contains(ACCOUNT));
    }

    @Test
    void whileLoopMoveNext() {
        Engine e = new Engine(config(new HostHookAdapter() {
            @Override
            public Map<String, TypeRef> globals(DocumentContext ctx) {
                return Collections.singletonMap("s", TypeRef.javaInstance("testlib.Cursor"));
            }
        }));
        String src = "m = s.first()\nwhile m:\n    k = m\n    |m = s.next()\n";
        assertEquals(ACCOUNT, typeOf(e, src, "m"));
        assertEquals(ACCOUNT, typeOf(e, src, "k"));
    }

    private static final HostHook TAGGING = new HostHookAdapter() {
        @Override
        public Map<String, TypeRef> globals(DocumentContext ctx) {
            return Collections.singletonMap("acct", ACCOUNT.withTag("A"));
        }

        @Override
        public TypeRef returnType(CallSite call, DocumentContext ctx) {
            if ("child".equals(call.method) && call.receiverType.name != null
                    && call.receiverType.name.equals("testlib.Account") && !call.stringArgs.isEmpty()
                    && call.stringArgs.get(0) != null) {
                return ACCOUNT.withTag(call.stringArgs.get(0));
            }
            return null;
        }

        @Override
        public List<CompletionItem> stringArgument(CallSite call, String prefix, DocumentContext ctx) {
            return Collections.emptyList();
        }
    };

    @Test
    void hostGlobalsAndReturnType() {
        Engine e = new Engine(config(TAGGING));
        String src = "c = acct.child(\"X\")\ny = c\nd = y.child(\"Y\")\ne = c.getName()\nf = acct.baseMethod\n|";
        assertEquals("A", typeOf(e, src, "acct").tag);
        assertEquals("X", typeOf(e, src, "c").tag);
        assertEquals("X", typeOf(e, src, "y").tag);
        assertEquals("Y", typeOf(e, src, "d").tag);
        TypeRef str = typeOf(e, src, "e");
        assertEquals(TypeRef.javaInstance("java.lang.String"), str);
        assertNull(str.tag);
    }

    @Test
    void functionReturnTypes() {
        String src = "from testlib import Account\ndef f():\n    return Account()\nv = f()\n|";
        assertEquals(ACCOUNT, typeOf(src, "v"));
    }

    @Test
    void moduleNamesInsideFunctionsUseEndOfModule() {
        String src = "from testlib import Account\ndef f():\n    z = a\n    |\na = Account()\n";
        assertEquals(ACCOUNT, typeOf(src, "z"));
    }

    @Test
    void unknownStaysUnknown() {
        String src = "def g(p):\n    return p.foo()\nv = g(1)\n|";
        assertEquals(TypeKind.UNKNOWN, typeOf(src, "v").kind);
    }

    @Test
    void typeAtEndOfExpression() {
        Marked m = new Marked("from testlib import Account\na = Account()\nx = a.getName()|\n");
        Analysis an = ENGINE.analyse("file:///t.py", m.text, DocumentContext.EMPTY);
        assertEquals(TypeRef.javaInstance("java.lang.String"), an.typeAt(m.line, m.col));
        assertTrue(new HashMap<String, String>().isEmpty());
    }
}
