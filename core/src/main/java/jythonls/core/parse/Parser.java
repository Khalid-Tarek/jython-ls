package jythonls.core.parse;

import java.lang.reflect.Constructor;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import jythonls.core.Diagnostic;
import jythonls.core.Range;
import jythonls.core.Severity;
import org.python.antlr.BaseParser;
import org.python.antlr.ListErrorHandler;
import org.python.antlr.PythonTree;
import org.python.antlr.ast.Module;
import org.python.antlr.base.mod;
import org.python.antlr.base.stmt;

/** Wraps Jython's own parser. Never throws; always returns a non-null {@code ast}. */
public final class Parser {
    // ponytail: each round re-parses the whole file, so cost is O(errors * size) and only the first 50 errors are found; fine for scripts
    private static final int MAX_ROUNDS = 50;

    private Parser() {}

    public static ParsedModule parse(String uri, String text) {
        Positions positions = new Positions(text);
        String src = Positions.normalize(text);
        if (!src.isEmpty() && !src.endsWith("\n")) src += "\n";

        // Jython's lexer joins lines inside an unclosed bracket, so one broken line can swallow the
        // rest of the file, and its recovery after an error is noisy. So: report the first error of
        // the text, replace that statement with a placeholder (same line count) and parse again,
        // until the text parses clean. One diagnostic per round, and the AST of the last round
        // keeps every statement that could be kept.
        List<Diagnostic> errors = new ArrayList<Diagnostic>();
        Set<Integer> repaired = new HashSet<Integer>();
        String cur = src;
        mod ast;
        for (int round = 0;; round++) {
            List<Diagnostic> pass = new ArrayList<Diagnostic>();
            ast = parseOnce(uri, cur, positions, pass);
            if (pass.isEmpty() || round == MAX_ROUNDS) break;
            Diagnostic first = firstError(pass, openBrackets(cur, cur.length()), positions);
            errors.add(first);
            String next = blankCulprit(cur, first.range.startLine, repaired);
            if (next.equals(cur)) break;
            cur = next;
        }
        // node offsets refer to the repaired text
        Positions astPositions = cur.equals(src) ? positions : new Positions(cur);
        return new ParsedModule(uri, text, ast, errors, astPositions, repaired);
    }

    /** The earliest of the parser's errors and an unclosed bracket. */
    private static Diagnostic firstError(List<Diagnostic> pass, List<int[]> open, Positions positions) {
        Diagnostic first = pass.get(0);
        for (Diagnostic d : pass) {
            if (before(d.range.startLine, d.range.startCol, first.range.startLine, first.range.startCol)) first = d;
        }
        if (!open.isEmpty()) {
            int[] o = open.get(0);
            if (!before(first.range.startLine, first.range.startCol, o[0], o[1])) {
                return new Diagnostic(positions.point(o[0] + 1, o[1]), Severity.ERROR, "syntax",
                        "'" + (char) o[2] + "' was never closed");
            }
        }
        return first;
    }

    private static boolean before(int line, int col, int otherLine, int otherCol) {
        return line < otherLine || (line == otherLine && col < otherCol);
    }

    /**
     * Replaces the statement start that opened the bracket still open at {@code line} (else the line
     * itself) with a placeholder, and blanks the rest of that statement up to {@code line}.
     */
    private static String blankCulprit(String src, int line, Set<Integer> repaired) {
        String[] lines = src.split("\n", -1);
        line = Math.min(line, lines.length - 1);
        int offset = 0;
        for (int i = 0; i < line; i++) offset += lines[i].length() + 1;
        List<int[]> open = openBrackets(src, offset);
        int from = line, to = line;
        if (!open.isEmpty()) {
            from = open.get(0)[0];
            to = line - 1;
        }
        if (from <= to) {
            String ph = placeholder(lines[from]);
            if (ph.isEmpty()) repaired.remove(from); else repaired.add(from);
            lines[from] = ph;
            for (int i = from + 1; i <= to; i++) lines[i] = "";
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < lines.length; i++) {
            sb.append(lines[i]);
            if (i < lines.length - 1) sb.append('\n');
        }
        return sb.toString();
    }

    private static final Pattern TARGETS =
            Pattern.compile("\\G\\s*(?:[A-Za-z_]\\w*\\s*,\\s*)*[A-Za-z_]\\w*\\s*=(?!=)");
    private static final Pattern DEF = Pattern.compile("^\\s*def\\s+[A-Za-z_]\\w*");
    private static final Pattern CLASS = Pattern.compile("^\\s*class\\s+[A-Za-z_]\\w*");

    /**
     * A line that parses on its own and keeps the names the broken statement bound: {@code x = 0}
     * for assignments, {@code def f():} and {@code class C:} for headers (so an indented body still
     * parses), {@code if 0:} for other headers, else {@code pass}. Returns "" when that is the line
     * already (an orphan that is still wrong).
     */
    private static String placeholder(String line) {
        int n = 0;
        while (n < line.length() && (line.charAt(n) == ' ' || line.charAt(n) == '\t')) n++;
        String ph;
        Matcher def = DEF.matcher(line);
        Matcher cls = CLASS.matcher(line);
        if (def.find()) {
            ph = line.substring(0, def.end()) + "():";
        } else if (cls.find()) {
            ph = line.substring(0, cls.end()) + ":";
        } else if (line.trim().endsWith(":")) {
            ph = line.substring(0, n) + "if 0:";
        } else {
            Matcher t = TARGETS.matcher(line);
            int end = 0;
            while (t.find()) end = t.end();
            ph = end > 0 ? line.substring(0, end) + " 0" : line.substring(0, n) + "pass";
        }
        return ph.equals(line) ? "" : ph;
    }

    /** Brackets still open before {@code end}, outermost first, as {line, col, char}. Skips strings and comments. */
    private static List<int[]> openBrackets(String s, int end) {
        List<int[]> stack = new ArrayList<int[]>();
        int line = 0, lineStart = 0;
        for (int i = 0; i < end; i++) {
            char c = s.charAt(i);
            if (c == '\n') {
                line++;
                lineStart = i + 1;
            } else if (c == '#') {
                while (i + 1 < end && s.charAt(i + 1) != '\n') i++;
            } else if (c == '\'' || c == '"') {
                String triple = new String(new char[] {c, c, c});
                boolean isTriple = s.startsWith(triple, i);
                i += isTriple ? 3 : 1;
                for (; i < end; i++) {
                    char d = s.charAt(i);
                    if (d == '\\') {
                        i++;
                        if (i < end && s.charAt(i) == '\n') {
                            line++;
                            lineStart = i + 1;
                        }
                    } else if (d == '\n') {
                        line++;
                        lineStart = i + 1;
                        if (!isTriple) break;
                    } else if (d == c && (!isTriple || s.startsWith(triple, i))) {
                        if (isTriple) i += 2;
                        break;
                    }
                }
            } else if (c == '(' || c == '[' || c == '{') {
                stack.add(new int[] {line, i - lineStart, c});
            } else if ((c == ')' || c == ']' || c == '}') && !stack.isEmpty()) {
                stack.remove(stack.size() - 1);
            }
        }
        return stack;
    }

    private static mod parseOnce(String uri, String src, Positions positions, List<Diagnostic> errors) {
        mod ast = null;
        try {
            BaseParser p = newParser(src, uri, new Collector(positions, errors));
            ast = p.parseModule();
        } catch (Exception e) {
            thrown(errors, positions, message(e));
        } catch (StackOverflowError e) {
            thrown(errors, positions, "input too deeply nested");
        }
        return ast != null ? ast : new Module(new PythonTree(), new ArrayList<stmt>());
    }

    /** The parser gave up: report it at the end of the text, and only if nothing more specific was reported. */
    private static void thrown(List<Diagnostic> errors, Positions positions, String msg) {
        if (errors.isEmpty()) {
            Range end = positions.point(Integer.MAX_VALUE, Integer.MAX_VALUE);
            errors.add(new Diagnostic(end, Severity.ERROR, "syntax", msg));
        }
    }

    private static String message(Throwable e) {
        String m = e.getMessage();
        return m != null ? m : e.getClass().getSimpleName();
    }

    /*
     * Jython 2.7.1 bundles ANTLR as org.python.antlr.runtime.*, 2.7.2+ uses org.antlr.runtime.*.
     * The three ANTLR-typed calls (stream, parser constructor, error handler) therefore go through
     * reflection, so one compiled jar works with the Jython of the host.
     */
    private static BaseParser newParser(String src, String uri, InvocationHandler handler) throws Exception {
        ClassLoader cl = BaseParser.class.getClassLoader();
        Class<?> streamClass = null;
        for (String name : new String[] {"org.antlr.runtime.ANTLRStringStream", "org.python.antlr.runtime.ANTLRStringStream"}) {
            try {
                streamClass = Class.forName(name, true, cl);
                break;
            } catch (ClassNotFoundException e) {
                // try the other package
            }
        }
        if (streamClass == null) throw new ClassNotFoundException("ANTLRStringStream");
        Object stream = streamClass.getConstructor(String.class).newInstance(src);
        BaseParser p = null;
        for (Constructor<?> c : BaseParser.class.getConstructors()) {
            Class<?>[] t = c.getParameterTypes();
            if (t.length == 3 && t[0].isAssignableFrom(streamClass) && t[1] == String.class && t[2] == String.class) {
                p = (BaseParser) c.newInstance(stream, uri, "utf-8");
            }
        }
        if (p == null) throw new NoSuchMethodException("BaseParser(CharStream, String, String)");
        Class<?> iface = Class.forName("org.python.antlr.ErrorHandler", true, cl);
        Object proxy = Proxy.newProxyInstance(iface.getClassLoader(), new Class<?>[] {iface}, handler);
        BaseParser.class.getMethod("setAntlrErrorHandler", iface).invoke(p, proxy);
        return p;
    }

    /**
     * Error handler that turns every reported error into a diagnostic instead of printing it to
     * stderr; everything else (recovery) is delegated to Jython's own {@code ListErrorHandler}.
     */
    private static final class Collector implements InvocationHandler {
        private final Positions positions;
        private final List<Diagnostic> out;
        private final Object delegate = new ListErrorHandler();
        private Range last;

        Collector(Positions positions, List<Diagnostic> out) {
            this.positions = positions;
            this.out = out;
        }

        @Override
        public Object invoke(Object proxy, Method m, Object[] args) throws Throwable {
            if (m.getName().equals("reportError") && args != null && args.length == 2) {
                reportError(args[0], args[1]);
                return null;
            }
            if (m.getName().equals("error") && args != null && args.length >= 2 && args[0] instanceof String) {
                error((String) args[0], (PythonTree) args[1]);
                return null;
            }
            try {
                m.setAccessible(true);
                return m.invoke(delegate, args);
            } catch (InvocationTargetException e) {
                throw e.getCause();
            }
        }

        private void reportError(Object recognizer, Object e) throws Exception {
            String msg;
            try {
                Object names = recognizer.getClass().getMethod("getTokenNames").invoke(recognizer);
                Method getMessage = null;
                for (Method c : recognizer.getClass().getMethods()) {
                    if (c.getName().equals("getErrorMessage") && c.getParameterTypes().length == 2) getMessage = c;
                }
                msg = SyntaxMessages.friendly((String) getMessage.invoke(recognizer, e, names));
            } catch (Exception ex) {
                msg = "invalid syntax";
            }
            int line = e.getClass().getField("line").getInt(e);
            int col = e.getClass().getField("charPositionInLine").getInt(e);
            Range at = positions.point(line, col);
            // ANTLR hides errors reported while it is still recovering (its state is protected): skip repeats at one spot
            if (at.equals(last)) return;
            last = at;
            out.add(new Diagnostic(at, Severity.ERROR, "syntax", msg));
        }

        private void error(String message, PythonTree t) {
            // "Internal Parser Error" is the parser's echo of an error it already reported, at 1:1
            if (t == null || "Internal Parser Error".equals(message)) return;
            out.add(new Diagnostic(positions.range(t), Severity.ERROR, "syntax", message));
        }
    }
}
