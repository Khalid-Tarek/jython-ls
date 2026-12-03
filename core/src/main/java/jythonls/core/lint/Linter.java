package jythonls.core.lint;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Map;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import jythonls.core.Analysis;
import jythonls.core.Diagnostic;
import jythonls.core.Engine;
import jythonls.core.EngineConfig;
import jythonls.core.host.DocumentContext;
import jythonls.core.host.HostHookAdapter;
import jythonls.core.types.TypeRef;
import jythonls.core.Range;
import jythonls.core.Severity;
import jythonls.core.model.Binder;
import jythonls.core.model.Scope;
import jythonls.core.model.ScopeKind;
import jythonls.core.model.Symbol;
import jythonls.core.model.SymbolKind;
import jythonls.core.parse.ParsedModule;
import jythonls.core.parse.Positions;
import org.python.antlr.PythonTree;
import org.python.antlr.Visitor;
import org.python.antlr.ast.AugAssign;
import org.python.antlr.ast.Assign;
import org.python.antlr.ast.DictComp;
import org.python.antlr.ast.ExceptHandler;
import org.python.antlr.ast.For;
import org.python.antlr.ast.GeneratorExp;
import org.python.antlr.ast.ListComp;
import org.python.antlr.ast.Module;
import org.python.antlr.ast.Name;
import org.python.antlr.ast.SetComp;
import org.python.antlr.ast.Str;
import org.python.antlr.ast.Tuple;
import org.python.antlr.ast.TryExcept;
import org.python.antlr.ast.With;
import org.python.antlr.ast.comprehension;
import org.python.antlr.base.excepthandler;
import org.python.antlr.base.expr;
import org.python.antlr.base.stmt;

/** Syntax errors, undefined names and unused imports and variables. Never throws. */
public final class Linter {
    private Linter() {}

    private static Engine defaultEngine;

    /** The engine behind the plain-text entry point: JDK classes only, shared by every call. */
    private static synchronized Engine defaultEngine() {
        if (defaultEngine == null) defaultEngine = newEngine(new ArrayList<java.io.File>(), null);
        return defaultEngine;
    }

    /** An engine that reads the globals option of {@link #lint(Engine, String, String, LintOptions)} and sees these jars and Jython install. */
    public static Engine newEngine(List<java.io.File> classpath, java.io.File jythonHome) {
        return newEngine(classpath, jythonHome, new ArrayList<java.io.File>());
    }

    /** Like {@link #newEngine(List, java.io.File)}, with Javadoc from these doc paths (see {@code EngineConfig.docPaths}). */
    public static Engine newEngine(List<java.io.File> classpath, java.io.File jythonHome, List<java.io.File> docPaths) {
        EngineConfig c = new EngineConfig();
        c.classpath.addAll(classpath);
        c.docPaths.addAll(docPaths);
        c.jythonHome = jythonHome;
        c.hook = new HostHookAdapter() {
            @Override
            public Map<String, TypeRef> globals(DocumentContext ctx) {
                Map<String, TypeRef> out = new HashMap<String, TypeRef>();
                String names = ctx.get(GLOBALS_KEY);
                if (names != null && !names.isEmpty()) {
                    for (String n : names.split(",")) out.put(n, TypeRef.unknown());
                }
                return out;
            }
        };
        return new Engine(c);
    }

    /** The document context that {@link #newEngine} turns into these globals. */
    public static DocumentContext context(java.util.Collection<String> globals) {
        Map<String, String> v = new HashMap<String, String>();
        v.put(GLOBALS_KEY, String.join(",", new java.util.TreeSet<String>(globals)));
        return new DocumentContext(v);
    }

    private static final String GLOBALS_KEY = "jls.globals";

    public static List<Diagnostic> lint(String uri, String text, LintOptions o) {
        return lint(defaultEngine(), uri, text, o);
    }

    public static List<Diagnostic> lint(Engine engine, String uri, String text, LintOptions o) {
        List<Diagnostic> out;
        try {
            out = engine.analyse(uri, text, context(o.globals)).diagnostics();
        } catch (Exception e) {
            out = new ArrayList<Diagnostic>(); // a half-typed file must never break the editor
        } catch (StackOverflowError e) {
            out = new ArrayList<Diagnostic>();
        }
        List<Diagnostic> kept = new ArrayList<Diagnostic>();
        for (Diagnostic d : out) {
            if (o.unusedHints || !(d.code.equals("unused-import") || d.code.equals("unused-variable"))) kept.add(d);
        }
        return kept;
    }

    /** Every diagnostic for an analysis, sorted by position then code. Never throws. */
    public static List<Diagnostic> lint(Analysis a) {
        List<Diagnostic> out = new ArrayList<Diagnostic>();
        try {
            ParsedModule pm = a.parsed();
            out.addAll(pm.syntaxErrors);
            Scope module = a.moduleScope();
            undefinedNames(module, false, out);
            unused(module, pm, Facts.scan(pm), out);
            out.addAll(a.inferenceDiagnostics());
        } catch (Exception e) {
            // report what we have; a half-typed file must never break the editor
        } catch (StackOverflowError e) {
            // very deeply nested input
        }
        Collections.sort(out, new Comparator<Diagnostic>() {
            public int compare(Diagnostic a, Diagnostic b) {
                int c = Integer.compare(a.range.startLine, b.range.startLine);
                if (c == 0) c = Integer.compare(a.range.startCol, b.range.startCol);
                return c != 0 ? c : a.code.compareTo(b.code);
            }
        });
        return out;
    }

    /** A star import or exec in a scope can bind any name there and in every scope inside it. */
    private static void undefinedNames(Scope s, boolean suppressed, List<Diagnostic> out) {
        suppressed = suppressed || s.hasStarImportOrExec();
        if (!suppressed) {
            for (Scope.Unresolved u : s.unresolved()) {
                out.add(new Diagnostic(u.range, Severity.ERROR, "undefined-name", "undefined name '" + u.name + "'"));
            }
        }
        for (Scope c : s.children()) undefinedNames(c, suppressed, out);
    }

    private static void unused(Scope s, ParsedModule pm, Facts f, List<Diagnostic> out) {
        if (!s.hasStarImportOrExec()) { // exec code may read any local
            for (Symbol sym : s.symbols().values()) {
                if (!sym.uses.isEmpty()) continue;
                if (sym.kind == SymbolKind.IMPORT && (s.kind == ScopeKind.MODULE || s.kind == ScopeKind.FUNCTION)) {
                    Range at = unusedImport(s, sym, pm, f);
                    if (at != null) {
                        out.add(new Diagnostic(at, Severity.HINT, "unused-import",
                                "'" + sym.name + "' imported but unused"));
                    }
                } else if (sym.kind == SymbolKind.VARIABLE && s.kind == ScopeKind.FUNCTION
                        && !sym.name.startsWith("_") && !sym.unpacked) {
                    for (Range d : sym.definitions) {
                        if (f.notAssignment.contains(d) || pm.repairedLines.contains(d.startLine)) continue;
                        out.add(new Diagnostic(d, Severity.HINT, "unused-variable",
                                "local variable '" + sym.name + "' is assigned but never used"));
                        break;
                    }
                }
            }
        }
        for (Scope c : s.children()) unused(c, pm, f, out);
    }

    private static Range unusedImport(Scope s, Symbol sym, ParsedModule pm, Facts f) {
        if (s.kind == ScopeKind.MODULE && f.exported.contains(sym.name)) return null;
        for (Range d : sym.definitions) {
            if (f.inImportErrorTry(d.startLine) || pm.repairedLines.contains(d.startLine)) return null;
        }
        return sym.definitions.isEmpty() ? null : sym.definitions.get(0);
    }

    /** What the scope model does not know: try/except ImportError spans, __all__, loop-like targets. */
    private static final class Facts extends Visitor {
        final Positions positions;
        final List<int[]> importErrorSpans = new ArrayList<int[]>();
        final Set<String> exported = new HashSet<String>();
        /** Names bound by for, with, except and comprehensions: not "assigned but never used" material. */
        final Set<Range> notAssignment = new HashSet<Range>();

        Facts(Positions positions) {
            this.positions = positions;
        }

        static Facts scan(ParsedModule pm) throws Exception {
            Facts f = new Facts(pm.positions);
            if (pm.ast instanceof Module) {
                for (stmt s : ((Module) pm.ast).getInternalBody()) f.exports(s);
            }
            f.visit(pm.ast);
            return f;
        }

        boolean inImportErrorTry(int line) {
            for (int[] span : importErrorSpans) {
                if (line >= span[0] && line <= span[1]) return true;
            }
            return false;
        }

        private void exports(stmt s) {
            expr value = null;
            if (s instanceof Assign) {
                Assign a = (Assign) s;
                for (expr t : a.getInternalTargets()) {
                    if (t instanceof Name && "__all__".equals(((Name) t).getInternalId())) value = a.getInternalValue();
                }
            } else if (s instanceof AugAssign) {
                AugAssign a = (AugAssign) s;
                if (a.getInternalTarget() instanceof Name
                        && "__all__".equals(((Name) a.getInternalTarget()).getInternalId())) {
                    value = a.getInternalValue();
                }
            }
            List<expr> elts = null;
            if (value instanceof org.python.antlr.ast.List) elts = ((org.python.antlr.ast.List) value).getInternalElts();
            if (value instanceof Tuple) elts = ((Tuple) value).getInternalElts();
            if (elts == null) return;
            for (expr e : elts) {
                if (e instanceof Str) exported.add(String.valueOf(((Str) e).getInternalS()));
            }
        }

        private void targets(PythonTree t) {
            if (t instanceof Name) {
                notAssignment.add(positions.range(t));
            } else if (t instanceof Tuple) {
                for (expr e : ((Tuple) t).getInternalElts()) targets(e);
            } else if (t instanceof org.python.antlr.ast.List) {
                for (expr e : ((org.python.antlr.ast.List) t).getInternalElts()) targets(e);
            }
        }

        private void generators(List<comprehension> gens) {
            if (gens == null) return;
            for (comprehension c : gens) {
                if (c.getInternalTarget() != null) targets(c.getInternalTarget());
            }
        }

        @Override
        public Object visitFor(For f) throws Exception {
            if (f.getInternalTarget() != null) targets(f.getInternalTarget());
            traverse(f);
            return null;
        }

        @Override
        public Object visitWith(With w) throws Exception {
            if (w.getInternalOptional_vars() != null) targets(w.getInternalOptional_vars());
            traverse(w);
            return null;
        }

        @Override
        public Object visitExceptHandler(ExceptHandler h) throws Exception {
            if (h.getInternalName() != null) targets(h.getInternalName());
            traverse(h);
            return null;
        }

        @Override
        public Object visitListComp(ListComp n) throws Exception {
            generators(n.getInternalGenerators());
            traverse(n);
            return null;
        }

        @Override
        public Object visitGeneratorExp(GeneratorExp n) throws Exception {
            generators(n.getInternalGenerators());
            traverse(n);
            return null;
        }

        @Override
        public Object visitSetComp(SetComp n) throws Exception {
            generators(n.getInternalGenerators());
            traverse(n);
            return null;
        }

        @Override
        public Object visitDictComp(DictComp n) throws Exception {
            generators(n.getInternalGenerators());
            traverse(n);
            return null;
        }

        @Override
        public Object visitTryExcept(TryExcept t) throws Exception {
            List<stmt> body = t.getInternalBody();
            List<excepthandler> handlers = t.getInternalHandlers();
            if (body != null && !body.isEmpty() && handlers != null && !handlers.isEmpty() && catchesImportError(handlers)) {
                int from = positions.range(body.get(0)).startLine;
                int to = positions.range(handlers.get(0)).startLine - 1;
                importErrorSpans.add(new int[] {from, Math.max(from, to)});
            }
            traverse(t);
            return null;
        }

        private static boolean catchesImportError(List<excepthandler> handlers) {
            for (excepthandler h : handlers) {
                if (!(h instanceof ExceptHandler)) continue;
                expr type = ((ExceptHandler) h).getInternalType();
                if (type == null || isImportError(type)) return true; // bare except catches it too
                if (type instanceof Tuple) {
                    for (expr e : ((Tuple) type).getInternalElts()) {
                        if (isImportError(e)) return true;
                    }
                }
            }
            return false;
        }

        private static boolean isImportError(expr e) {
            return e instanceof Name && "ImportError".equals(((Name) e).getInternalId());
        }
    }
}
