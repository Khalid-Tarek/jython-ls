package jythonls.core;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Random;
import jythonls.core.host.DocumentContext;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** Timing budget for a large script against the JDK, a jar with sources and the Jython standalone jar. */
@Tag("perf")
class PerformanceTest {
    private interface Query { void run(Analysis a, int line, int col); }

    @Test
    void largeScriptStaysResponsive() {
        EngineConfig c = new EngineConfig();
        c.classpath.add(new File(System.getProperty("testlib.jar")));
        c.classpath.add(new File(System.getProperty("jython.standalone")));
        c.jythonHome = new File(System.getProperty("jython.standalone"));

        // A host has its Jython runtime up and its JVM warm; here the one-off start of both (several seconds
        // on a loaded machine) is paid by a throwaway engine so the numbers below are about our work.
        Engine warm = new Engine(c);
        warm.modules().topLevel();
        for (int i = 0; i < 3; i++) {
            warm.analyse("file:///warm" + i + ".py", script(20, null, null, null) + "# " + i + "\n", DocumentContext.EMPTY).diagnostics();
        }

        long t0 = System.nanoTime();
        Engine e = new Engine(c);
        e.classes();
        e.modules();
        double build = ms(t0);

        // a typical script: 200 lines, analysed once, asserted
        long ts = System.nanoTime();
        e.analyse("file:///small.py", script(20, null, null, null), DocumentContext.EMPTY).diagnostics();
        double smallMs = ms(ts);

        List<int[]> sets = new ArrayList<int[]>(), adds = new ArrayList<int[]>(), dots = new ArrayList<int[]>();
        String text = script(200, sets, adds, dots);
        int line = text.split("\n").length;

        long t1 = System.nanoTime();
        Analysis first = e.analyse("file:///big.py", text, DocumentContext.EMPTY);
        int diags = first.diagnostics().size();
        double firstMs = ms(t1);

        Random rnd = new Random(42);
        double[] complete = time(first, rnd, dots, new Query() {
            public void run(Analysis a, int l, int col) { a.completion(l, col); }
        });
        double[] hover = time(first, rnd, adds, new Query() {
            public void run(Analysis a, int l, int col) { a.hover(l, col); }
        });
        double[] signature = time(first, rnd, sets, new Query() {
            public void run(Analysis a, int l, int col) { a.signatureHelp(l, col); }
        });
        first.semanticTokens(); // warm
        List<Double> tokenTimes = new ArrayList<Double>();
        for (int i = 0; i < 10; i++) {
            long tt = System.nanoTime();
            first.semanticTokens();
            tokenTimes.add(ms(tt));
        }
        Collections.sort(tokenTimes);
        double tokensMs = tokenTimes.get(tokenTimes.size() - 1);
        // not asserted: re-analysing the whole document after an edit is bounded by Jython's own parser
        // ponytail: Jython's ANTLR parser parses the whole file on every edit, so re-analysis is O(file size)
        // (about 0.7 s for 2000 lines); upgrade path: re-parse only the changed top-level statement chunks
        // and reuse the cached ASTs of the rest.
        double[] edits2000 = reanalyse(e, text);
        double[] edits500 = reanalyse(e, script(50, null, null, null));

        System.out.println("PERF lines=" + line + " diagnostics=" + diags);
        System.out.printf("PERF engine build (jdk+testlib+jython-standalone index, modules): %.0f ms%n", build);
        System.out.printf("PERF first analyse, 200 lines: %.0f ms%n", smallMs);
        System.out.printf("PERF first analyse, 2000 lines (not asserted): %.0f ms%n", firstMs);
        System.out.printf("PERF complete  p50=%.1f ms p95=%.1f ms%n", complete[0], complete[1]);
        System.out.printf("PERF hover     p50=%.1f ms p95=%.1f ms%n", hover[0], hover[1]);
        System.out.printf("PERF signature p50=%.1f ms p95=%.1f ms%n", signature[0], signature[1]);
        System.out.printf("PERF semantic tokens, 2000 lines: max of 10 = %.1f ms%n", tokensMs);
        System.out.printf("PERF re-analyse after an edit, 500 lines (not asserted) p50=%.0f ms p95=%.0f ms%n", edits500[0], edits500[1]);
        System.out.printf("PERF re-analyse after an edit, 2000 lines (not asserted) p50=%.0f ms p95=%.0f ms%n", edits2000[0], edits2000[1]);

        assertTrue(build < 3000, "engine build " + build);
        assertTrue(smallMs < 500, "first analyse of 200 lines " + smallMs);
        assertTrue(complete[1] < 100, "complete p95 " + complete[1]);
        assertTrue(hover[1] < 100, "hover p95 " + hover[1]);
        assertTrue(signature[1] < 100, "signature p95 " + signature[1]);
        assertTrue(tokensMs < 150, "semantic tokens " + tokensMs);
    }

    /** {@code functions} ten-line functions using Account, ArrayList and str; the lists get query positions. */
    private static String script(int functions, List<int[]> sets, List<int[]> adds, List<int[]> dots) {
        StringBuilder src = new StringBuilder("from testlib import Account\nfrom java.util import ArrayList\nimport json\n");
        int line = 3;
        for (int i = 0; i < functions; i++) {
            String[] body = {
                "def f" + i + "(a, n):",
                "    acc = Account()",
                "    acc.set(\"k\", \"v\", " + i + ")",
                "    lst = ArrayList()",
                "    lst.add(n)",
                "    s = \"x,y\"",
                "    parts = s.split(\",\")",
                "    name = acc.getName()",
                "    text = name.upper() + str(len(parts))",
                "    return parts",
            };
            if (sets != null) {
                sets.add(new int[] {line + 2, 4 + 4 + 8}); // after the first argument's comma
                adds.add(new int[] {line + 4, 4 + 4});
                dots.add(new int[] {line + 7, 4 + 11 + 4});
            }
            for (String b : body) src.append(b).append('\n');
            line += body.length;
        }
        return src.toString();
    }

    /** 20 analyses of the text plus one changed comment line each: p50 and p95 in milliseconds. */
    private static double[] reanalyse(Engine e, String text) {
        e.analyse("file:///edit.py", text + "# warm\n", DocumentContext.EMPTY).diagnostics();
        List<Double> edits = new ArrayList<Double>();
        for (int i = 0; i < 20; i++) {
            long t = System.nanoTime();
            e.analyse("file:///edit.py", text + "# edit " + i + "\n", DocumentContext.EMPTY).diagnostics();
            edits.add(ms(t));
        }
        Collections.sort(edits);
        return new double[] {edits.get(10), edits.get(19)};
    }

    /** 200 queries at random spots of the analysed document: p50 and p95 in milliseconds. */
    private static double[] time(Analysis a, Random rnd, List<int[]> spots, Query q) {
        List<Double> times = new ArrayList<Double>();
        for (int i = 0; i < 200; i++) {
            int[] s = spots.get(rnd.nextInt(spots.size()));
            long t = System.nanoTime();
            q.run(a, s[0], s[1]);
            times.add(ms(t));
        }
        Collections.sort(times);
        return new double[] {times.get(times.size() / 2), times.get((int) (times.size() * 0.95))};
    }

    private static double ms(long since) { return (System.nanoTime() - since) / 1e6; }
}
