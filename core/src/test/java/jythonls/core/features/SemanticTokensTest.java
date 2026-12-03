package jythonls.core.features;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import jythonls.core.Analysis;
import jythonls.core.Engine;
import jythonls.core.EngineConfig;
import jythonls.core.host.DocumentContext;
import jythonls.core.host.HostHookAdapter;
import jythonls.core.types.TypeRef;
import org.junit.jupiter.api.Test;

class SemanticTokensTest {
    private static EngineConfig config() {
        EngineConfig c = new EngineConfig();
        c.classpath.add(new File(System.getProperty("testlib.jar")));
        c.jythonHome = new File(System.getProperty("jython.standalone"));
        return c;
    }

    private static final Engine ENGINE = new Engine(config());

    private static List<String> tokens(Engine e, String text) {
        Analysis a = e.analyse("file:///t.py", text, DocumentContext.EMPTY);
        return SemanticTokens.decode(a.semanticTokens());
    }

    private static final String FIXTURE = ""
            + "import json\n"
            + "from java.util import ArrayList, List, Date\n"
            + "from java.util.concurrent import TimeUnit\n"
            + "from testlib import Account\n"
            + "MAX = 3\n"
            + "def helper(arg):\n"
            + "    acc = Account()\n"
            + "    acc.set('k', 'v', 1)\n"
            + "    n = len(arg) + MAX\n"
            + "    return json.dumps(acc.name), Account.MAX, TimeUnit.SECONDS\n"
            + "class K(object):\n"
            + "    def m(self):\n"
            + "        self.v = 1\n"
            + "        return self.v\n"
            + "d = Date().getYear()\n";

    @Test
    void classifiesFixture() {
        List<String> got = tokens(ENGINE, FIXTURE);
        // one per row of the plan's table: namespace (json, java.util), class, interface, function, method,
        // property, variable, parameter, enumMember; modifiers declaration, readonly, static, defaultLibrary, deprecated
        assertEquals(Arrays.asList(
            "1:8 4 namespace",
            "2:6 4 namespace",
            "2:11 4 namespace",
            "2:23 9 class",
            "2:34 4 interface",
            "2:40 4 class",
            "3:6 4 namespace",
            "3:11 4 namespace",
            "3:16 10 namespace",
            "3:34 8 class",
            "4:6 7 namespace",
            "4:21 7 class",
            "5:1 3 variable declaration,readonly",
            "6:5 6 function declaration",
            "6:12 3 parameter declaration",
            "7:5 3 variable declaration",
            "7:11 7 class",
            "8:5 3 variable",
            "8:9 3 method",
            "9:5 1 variable declaration",
            "9:9 3 function defaultLibrary",
            "9:13 3 parameter",
            "9:20 3 variable readonly",
            "10:12 4 namespace",
            "10:17 5 function",
            "10:23 3 variable",
            "10:27 4 property",
            "10:34 7 class",
            "10:42 3 property readonly,static",
            "10:47 8 class",
            "10:56 7 enumMember readonly,static",
            "11:7 1 class declaration",
            "11:9 6 class defaultLibrary",
            "12:9 1 method declaration",
            "12:11 4 parameter declaration",
            "13:9 4 parameter",
            "13:14 1 property",
            "14:16 4 parameter",
            "14:21 1 property",
            "15:1 1 variable declaration",
            "15:5 4 class",
            "15:12 7 method deprecated"), got);
    }

    @Test
    void encodingIsRelativeAndSorted() {
        Analysis a = ENGINE.analyse("file:///t.py", "x = 1\ny = x\n", DocumentContext.EMPTY);
        int[] d = a.semanticTokens();
        // x (decl), y (decl), x (use): line delta, start delta, length, type, modifiers
        assertEquals("[0, 0, 1, 6, 1, 1, 0, 1, 6, 1, 0, 4, 1, 6, 0]", Arrays.toString(d));
        assertEquals(0, d.length % 5);
        assertEquals(9, SemanticTokens.TOKEN_TYPES.size());
        assertEquals(Arrays.asList("declaration", "readonly", "static", "defaultLibrary", "deprecated"),
                SemanticTokens.TOKEN_MODIFIERS);
    }

    @Test
    void brokenFileStillTokenizes() {
        List<String> got = tokens(ENGINE, "def f(a):\n    return a\nx = (1,\ny = f(x)\n");
        assertTrue(got.contains("1:5 1 function declaration"), got.toString());
        assertTrue(got.contains("2:12 1 parameter"), got.toString());
    }

    @Test
    void unknownAttributesHaveNoToken() {
        List<String> got = tokens(ENGINE, "from testlib import Account\na = Account()\na.nothing\nzzz.foo\nmystery(1)\n");
        // only the known names get tokens: `a` on line 3, nothing for `.nothing`, `zzz`, `.foo`, `mystery`
        assertEquals(Arrays.asList("1:6 7 namespace", "1:21 7 class", "2:1 1 variable declaration", "2:5 7 class",
                "3:1 1 variable"), got);
        EngineConfig c = config();
        c.hook = new HostHookAdapter() {
            @Override
            public java.util.Map<String, TypeRef> globals(DocumentContext ctx) {
                return Collections.singletonMap("context", TypeRef.javaInstance("java.util.ArrayList"));
            }
        };
        got = tokens(new Engine(c), "context.size()\n");
        assertEquals(Arrays.asList("1:1 7 variable defaultLibrary", "1:9 4 method"), got);
    }
}
