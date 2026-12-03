package jythonls.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import jythonls.core.host.DocumentContext;
import org.junit.jupiter.api.Test;

class EngineTest {
    private static Engine engine() {
        EngineConfig c = new EngineConfig();
        c.classpath.add(new File(System.getProperty("testlib.jar")));
        return new Engine(c);
    }

    @Test
    void cachesAndIsThreadSafe() throws Exception {
        final Engine e = engine();
        Analysis a = e.analyse("u", "x = 1\n", DocumentContext.EMPTY);
        assertSame(a, e.analyse("u", "x = 1\n", DocumentContext.EMPTY));
        assertTrue(a != e.analyse("u", "x = 2\n", DocumentContext.EMPTY));

        ExecutorService pool = Executors.newFixedThreadPool(8);
        List<Future<Integer>> fs = new ArrayList<Future<Integer>>();
        for (int i = 0; i < 8; i++) {
            final int n = i;
            fs.add(pool.submit(new Callable<Integer>() {
                public Integer call() {
                    String text = "from testlib import Account\na = Account()\nb = a.items()\nprint c" + n + "\n";
                    Analysis an = e.analyse("u" + n, text, DocumentContext.EMPTY);
                    an.typeOfName("a", 3, 0);
                    return an.diagnostics().size();
                }
            }));
        }
        for (Future<Integer> f : fs) assertEquals(Integer.valueOf(1), f.get()); // the undefined c<n>
        pool.shutdown();
    }
}
