package jythonls.core.infer;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Function;
import java.util.function.Supplier;
import jythonls.core.Diagnostic;
import jythonls.core.Range;
import jythonls.core.Severity;
import jythonls.core.host.CallSite;
import jythonls.core.host.DocumentContext;
import jythonls.core.host.HostHook;
import jythonls.core.java.ClassIndex;
import jythonls.core.java.JavaClassInfo;
import jythonls.core.java.JavaMember;
import jythonls.core.model.Builtins;
import jythonls.core.model.Scope;
import jythonls.core.model.ScopeKind;
import jythonls.core.model.Symbol;
import jythonls.core.parse.ParsedModule;
import jythonls.core.parse.Positions;
import jythonls.core.pylib.PyBuiltinTypes;
import jythonls.core.pylib.PyMember;
import jythonls.core.pylib.PyModuleInfo;
import jythonls.core.pylib.PyModules;
import jythonls.core.types.TypeKind;
import jythonls.core.types.TypeRef;
import org.python.antlr.ast.Assert;
import org.python.antlr.ast.Assign;
import org.python.antlr.ast.Attribute;
import org.python.antlr.ast.AugAssign;
import org.python.antlr.ast.BinOp;
import org.python.antlr.ast.BoolOp;
import org.python.antlr.ast.Break;
import org.python.antlr.ast.Call;
import org.python.antlr.ast.ClassDef;
import org.python.antlr.ast.Compare;
import org.python.antlr.ast.Continue;
import org.python.antlr.ast.Delete;
import org.python.antlr.ast.Dict;
import org.python.antlr.ast.DictComp;
import org.python.antlr.ast.Exec;
import org.python.antlr.ast.ExceptHandler;
import org.python.antlr.ast.Expr;
import org.python.antlr.ast.For;
import org.python.antlr.ast.FunctionDef;
import org.python.antlr.ast.GeneratorExp;
import org.python.antlr.ast.If;
import org.python.antlr.ast.IfExp;
import org.python.antlr.ast.Import;
import org.python.antlr.ast.ImportFrom;
import org.python.antlr.ast.Index;
import org.python.antlr.ast.Lambda;
import org.python.antlr.ast.ListComp;
import org.python.antlr.ast.Name;
import org.python.antlr.ast.Num;
import org.python.antlr.ast.Print;
import org.python.antlr.ast.Raise;
import org.python.antlr.ast.Repr;
import org.python.antlr.ast.Return;
import org.python.antlr.ast.SetComp;
import org.python.antlr.ast.Str;
import org.python.antlr.ast.Subscript;
import org.python.antlr.ast.TryExcept;
import org.python.antlr.ast.TryFinally;
import org.python.antlr.ast.Tuple;
import org.python.antlr.ast.UnaryOp;
import org.python.antlr.ast.While;
import org.python.antlr.ast.With;
import org.python.antlr.ast.Yield;
import org.python.antlr.ast.alias;
import org.python.antlr.ast.arguments;
import org.python.antlr.ast.comprehension;
import org.python.antlr.ast.keyword;
import org.python.antlr.ast.operatorType;
import org.python.antlr.base.excepthandler;
import org.python.antlr.base.expr;
import org.python.antlr.base.stmt;
import org.python.core.PyComplex;
import org.python.core.PyFloat;
import org.python.core.PyLong;
import org.python.core.PyUnicode;

/**
 * Flow-sensitive types for one module. Each scope is walked once in statement order carrying a
 * {@link FlowState}; branches are merged, loop bodies run twice. Function bodies run after the
 * scope that defines them, so module-level names inside functions have their end-of-module types.
 * Also collects the diagnostics that need types (flow, Java attribute, overload and import rules).
 */
public final class Evaluator {
    private static final TypeRef STR = py("str");
    private static final TypeRef UNICODE = py("unicode");
    private static final TypeRef INT = py("int");
    private static final TypeRef LONG = py("long");
    private static final TypeRef FLOAT = py("float");
    private static final TypeRef BOOL = py("bool");
    private static final TypeRef LIST = py("list");
    private static final TypeRef TUPLE = py("tuple");
    private static final TypeRef DICT = py("dict");
    private static final TypeRef SET = py("set");
    private static final TypeRef UNKNOWN = TypeRef.unknown();
    private static final TypeRef JAVA_STRING = TypeRef.javaInstance("java.lang.String");

    private final ParsedModule pm;
    private final Positions pos;
    private final Scope moduleScope;
    private final Supplier<ClassIndex> classesSupplier;
    private final Supplier<PyModules> modulesSupplier;
    private final HostHook hook;
    private final DocumentContext dctx;
    private final Map<String, TypeRef> hostGlobals;
    private final String[] lines;

    private final Map<String, Diagnostic> diags = new LinkedHashMap<String, Diagnostic>();
    private final TreeMap<Long, TypeRef> exprEnds = new TreeMap<Long, TypeRef>();
    private final List<Ctx> ctxs = new ArrayList<Ctx>();
    private final Map<String, Scope> scopeByRange = new HashMap<String, Scope>();
    private final Map<String, ClassInfo> userClasses = new HashMap<String, ClassInfo>();
    private final Deque<Work> queue = new ArrayDeque<Work>();
    private Ctx moduleCtx;
    private Map<FunctionDef, Map<String, TypeRef>> appliedHints = Collections.emptyMap();
    private final Map<FunctionDef, Calls> calls = new IdentityHashMap<FunctionDef, Calls>();
    private final Map<FunctionDef, Ctx> defCtx = new IdentityHashMap<FunctionDef, Ctx>();
    private final Set<String> unresolvedCalls = new HashSet<String>();
    private final Set<String> attributeRefs = new HashSet<String>();

    public Evaluator(ParsedModule pm, Scope moduleScope, Supplier<ClassIndex> classes, Supplier<PyModules> modules, HostHook hook,
                     DocumentContext dctx, Map<String, TypeRef> hostGlobals) {
        this.pm = pm;
        this.pos = pm.positions;
        this.moduleScope = moduleScope;
        this.classesSupplier = classes;
        this.modulesSupplier = modules;
        this.hook = hook;
        this.dctx = dctx;
        this.hostGlobals = hostGlobals;
        String norm = pm.text.startsWith("﻿") ? pm.text.substring(1) : pm.text;
        this.lines = norm.replace("\r\n", "\n").replace('\r', '\n').split("\n", -1);
        index(moduleScope);
    }

    private void index(Scope s) {
        for (Scope c : s.children()) {
            scopeByRange.put(c.range.toString() + c.kind, c);
            index(c);
        }
    }

    // ---- results ---------------------------------------------------------

    public List<Diagnostic> diagnostics() {
        return new ArrayList<Diagnostic>(diags.values());
    }

    /** Type of the expression that ends exactly at the position. */
    public TypeRef typeAt(int line, int col) {
        TypeRef t = exprEnds.get(key(line, col));
        return t == null ? UNKNOWN : t;
    }

    /** Names bound in the body of a module-level class, with their types (empty for unknown classes). */
    public Map<String, TypeRef> userClassMembers(String className) {
        ClassInfo ci = userClasses.get(className);
        if (ci == null || ci.body == null || ci.body.end == null) return Collections.emptyMap();
        return Collections.unmodifiableMap(ci.body.end.types);
    }

    /** Type of a name at a position: its type in the innermost scope there, as of the last statement before it. */
    public TypeRef typeOfName(String name, int line, int col) {
        Ctx c = ctxAt(line, col);
        if (c == null) return UNKNOWN;
        Map.Entry<Long, FlowState> snap = c.snaps.floorEntry(key(line, col));
        FlowState st = snap != null ? snap.getValue() : c.initial != null ? c.initial : c.end;
        if (st != null && st.types.containsKey(name)) return st.types.get(name);
        return lookupOuter(c, name);
    }

    private Ctx ctxAt(int line, int col) {
        Ctx best = moduleCtx;
        for (Ctx c : ctxs) {
            if (c == moduleCtx || c.range == null) continue;
            if (key(c.range.startLine, c.range.startCol) <= key(line, col)
                    && key(line, col) <= key(c.range.endLine, c.range.endCol)
                    && (best == moduleCtx || key(c.range.startLine, c.range.startCol)
                    >= key(best.range.startLine, best.range.startCol))) {
                best = c;
            }
        }
        return best;
    }

    private ClassIndex classes() {
        return classesSupplier.get();
    }

    private PyModules modules() {
        return modulesSupplier.get();
    }

    private static long key(int line, int col) {
        return ((long) line << 24) | col;
    }

    // ---- scopes ----------------------------------------------------------

    private static final class Ctx {
        final Scope bscope;
        final Ctx parent;
        final ScopeKind kind;
        final Range range;
        final Map<String, FuncInfo> defs = new HashMap<String, FuncInfo>();
        final TreeMap<Long, FlowState> snaps = new TreeMap<Long, FlowState>();
        final List<TypeRef> returns = new ArrayList<TypeRef>();
        java.util.Set<String> locals = Collections.emptySet();
        boolean lintable;
        boolean yields;
        FlowState initial, end, live;
        ClassDef owner; // the class whose body this is
        FunctionDef fn; // the function whose body this is

        Ctx(Scope bscope, Ctx parent, ScopeKind kind, Range range) {
            this.bscope = bscope;
            this.parent = parent;
            this.kind = kind;
            this.range = range;
        }

        FlowState state() {
            return end != null ? end : live;
        }
    }

    /** What the calls of one function pass, per parameter; see {@link #hints()}. */
    private static final class Calls {
        boolean poisoned;
        final Map<String, Set<TypeRef>> seen = new HashMap<String, Set<TypeRef>>();
        final Set<String> omitted = new HashSet<String>();
        /** Arguments that are just a parameter of the calling function: that parameter's types flow here. */
        final Map<String, Set<Dep>> deps = new HashMap<String, Set<Dep>>();
    }

    private static final class Dep {
        final FunctionDef fn;
        final String param;

        Dep(FunctionDef fn, String param) {
            this.fn = fn;
            this.param = param;
        }

        @Override
        public boolean equals(Object o) {
            return o instanceof Dep && ((Dep) o).fn == fn && ((Dep) o).param.equals(param);
        }

        @Override
        public int hashCode() {
            return System.identityHashCode(fn) * 31 + param.hashCode();
        }
    }

    private static final class FuncInfo {
        final FunctionDef node;
        final Ctx declCtx;
        TypeRef ret;
        boolean probing;

        FuncInfo(FunctionDef node, Ctx declCtx) {
            this.node = node;
            this.declCtx = declCtx;
        }
    }

    private static final class ClassInfo {
        final ClassDef node;
        final Ctx declCtx;
        Ctx body;

        ClassInfo(ClassDef node, Ctx declCtx) {
            this.node = node;
            this.declCtx = declCtx;
        }
    }

    private static final class Work {
        final Ctx ctx;
        final FunctionDef fn;
        final ClassDef cls;
        final FuncInfo info;
        final ClassInfo cinfo;

        Work(Ctx ctx, FunctionDef fn, ClassDef cls, FuncInfo info, ClassInfo cinfo) {
            this.ctx = ctx;
            this.fn = fn;
            this.cls = cls;
            this.info = info;
            this.cinfo = cinfo;
        }
    }

    private Ctx newCtx(Scope b, Ctx parent, ScopeKind kind, Range range) {
        Ctx c = new Ctx(b, parent, kind, range);
        if (b != null) {
            c.locals = b.symbols().keySet();
            c.lintable = kind == ScopeKind.FUNCTION && !b.hasStarImportOrExec();
        }
        return c;
    }

    // ---- driver ----------------------------------------------------------

    /** Walks the module and every function and class body in it. Never throws. */
    public void run() {
        try {
            moduleCtx = newCtx(moduleScope, null, ScopeKind.MODULE, pos.all());
            ctxs.add(moduleCtx);
            Run r = new Run(moduleCtx, false);
            FlowState st = new FlowState();
            for (Map.Entry<String, TypeRef> g : hostGlobals.entrySet()) st.set(g.getKey(), g.getValue());
            moduleCtx.initial = st.copy();
            r.setState(st);
            if (pm.ast instanceof org.python.antlr.ast.Module) {
                r.block(((org.python.antlr.ast.Module) pm.ast).getInternalBody());
            }
            moduleCtx.end = r.st;
            while (!queue.isEmpty()) {
                Work w = queue.poll();
                try {
                    if (w.fn != null) runFunction(w);
                    else runClass(w);
                } catch (RuntimeException e) {
                    // one broken body must not stop the rest
                }
            }
        } catch (RuntimeException e) {
            // keep what was found
        } catch (StackOverflowError e) {
            // very deeply nested input
        }
    }

    private Scope scopeFor(org.python.antlr.PythonTree node, ScopeKind kind) {
        return scopeByRange.get(pos.range(node).toString() + kind);
    }

    private void runFunction(Work w) {
        FunctionDef f = w.fn;
        Ctx c = newCtx(scopeFor(f, ScopeKind.FUNCTION), w.ctx, ScopeKind.FUNCTION, pos.range(f));
        ctxs.add(c);
        if (pm.repairedLines.contains(pos.range(f).startLine)) c.lintable = false;
        c.fn = f;
        Run r = new Run(c, false);
        r.setState(paramState(c, f, true));
        c.initial = r.st.copy();
        r.block(f.getInternalBody());
        if (!r.st.dead) c.returns.add(TypeRef.none());
        c.end = r.st;
        w.info.ret = returnType(c);
    }

    private void runClass(Work w) {
        ClassDef cd = w.cls;
        Ctx c = newCtx(scopeFor(cd, ScopeKind.CLASS), w.ctx, ScopeKind.CLASS, pos.range(cd));
        ctxs.add(c);
        w.cinfo.body = c;
        c.owner = cd;
        Run r = new Run(c, false);
        r.setState(new FlowState());
        c.initial = r.st.copy();
        r.block(cd.getInternalBody());
        c.end = r.st;
    }

    private FlowState paramState(Ctx c, FunctionDef f, boolean report) {
        FlowState st = new FlowState();
        arguments a = f.getInternalArgs();
        if (a == null) return st;
        List<expr> args = a.getInternalArgs();
        Map<String, TypeRef> hint = appliedHints.get(f);
        Run lit = new Run(c, true); // literal defaults only; no facts
        lit.setState(new FlowState());
        for (int i = 0; i < args.size(); i++) {
            TypeRef t = assumed(lit, a, i);
            expr p = args.get(i);
            if (hint != null && p instanceof Name && hint.containsKey(((Name) p).getInternalId())) {
                t = hint.get(((Name) p).getInternalId());
            }
            bindParam(st, p, t);
        }
        if (a.getInternalVarargName() != null) st.set(a.getInternalVarargName().getInternalId(), TUPLE);
        else if (a.getInternalVararg() != null) st.set(a.getInternalVararg(), TUPLE);
        if (a.getInternalKwargName() != null) st.set(a.getInternalKwargName().getInternalId(), DICT);
        else if (a.getInternalKwarg() != null) st.set(a.getInternalKwarg(), DICT);
        typeCommentParams(c, f, st, report);
        if (c.bscope != null) { // tuple parameters and anything else the binder calls a parameter
            for (Symbol s : c.bscope.symbols().values()) {
                if (s.kind == jythonls.core.model.SymbolKind.PARAMETER && !st.assigned.contains(s.name)) {
                    st.set(s.name, UNKNOWN);
                }
            }
        }
        return st;
    }

    // ---- PEP 484 type comments --------------------------------------------------

    private final Map<Integer, TypeComments.Comment> commentCache = new HashMap<Integer, TypeComments.Comment>();

    private TypeComments.Comment typeComment(int line) {
        if (line < 0 || line >= lines.length) return null;
        if (!commentCache.containsKey(line)) commentCache.put(line, TypeComments.of(lines[line], line));
        return commentCache.get(line);
    }

    /** Parameter types written as {@code # type: (A, B) -> C} below the def, or as {@code a,  # type: A} per argument. */
    private void typeCommentParams(Ctx c, FunctionDef f, FlowState st, boolean report) {
        arguments a = f.getInternalArgs();
        List<stmt> body = f.getInternalBody();
        if (a == null || body == null || body.isEmpty()) return;
        Range fr = pos.range(f);
        int end = pos.range(body.get(0)).startLine;
        boolean method = c.parent != null && c.parent.kind == ScopeKind.CLASS;
        Function<String, TypeRef> scope = n -> lookupOuter(c, n);
        List<expr> args = a.getInternalArgs();
        for (int line = fr.startLine; line < end; line++) {
            TypeComments.Comment cm = typeComment(line);
            if (cm == null) continue;
            TypeComments.Signature sig = TypeComments.signature(cm);
            if (sig != null) {
                int off = args.size() - sig.params.size();
                for (int k = 0; k < sig.params.size(); k++) {
                    TypeRef t = resolveType(sig.params.get(k), scope, c, report);
                    int i = off + k;
                    if (t.kind != TypeKind.UNKNOWN && (off == 0 || (off == 1 && method)) && i < args.size()
                            && args.get(i) instanceof Name) {
                        st.set(((Name) args.get(i)).getInternalId(), t);
                    }
                }
                resolveType(sig.returns, scope, c, report);
                continue;
            }
            if (cm.text.startsWith("(")) continue;
            TypeComments.Node n = TypeComments.parse(cm.text, line, cm.col);
            int hash = TypeComments.hashColumn(lines[line]);
            Name owner = null;
            for (expr e : args) {
                if (!(e instanceof Name)) continue;
                Range r = pos.range(e);
                if (r.endLine == line && r.endCol <= hash) owner = (Name) e;
            }
            if (n == null || owner == null) continue;
            TypeRef t = resolveType(n, scope, c, report);
            if (t.kind != TypeKind.UNKNOWN) st.set(owner.getInternalId(), t);
        }
    }

    /** The type in {@code x = foo()  # type: T} on the last line of the assignment, or null. */
    private TypeRef declaredType(Assign a, Run run) {
        Range r = pos.range(a);
        TypeComments.Comment cm = typeComment(r.endLine);
        if (cm == null || cm.text.startsWith("(")) return null;
        TypeComments.Node n = TypeComments.parse(cm.text, r.endLine, cm.col);
        if (n == null) return null;
        TypeRef t = resolveType(n, name -> {
            TypeRef x = run.st.types.get(name);
            return x != null ? x : lookupOuter(run.ctx, name);
        }, run.ctx, run.facts());
        return t.kind == TypeKind.UNKNOWN ? null : t;
    }

    /**
     * An instance of what the name denotes. Unknown for names that are bound to something this tool cannot
     * see into (an import from another module); a name nothing binds is reported when {@code report}.
     */
    private TypeRef resolveType(TypeComments.Node n, Function<String, TypeRef> scope, Ctx at, boolean report) {
        if (n == null || n.ellipsis) return UNKNOWN;
        List<TypeRef> args = new ArrayList<TypeRef>();
        for (TypeComments.Node a : n.args) args.add(resolveType(a, scope, at, report));
        if (n.name.isEmpty()) return UNKNOWN;
        String[] parts = n.name.split("\\.");
        TypeRef head = scope.apply(parts[0]);
        TypeRef t = null;
        if (head.kind == TypeKind.JAVA_CLASS) {
            String cur = head.name;
            for (int i = 1; i < parts.length && cur != null; i++) cur = innerClass(cur, parts[i]);
            t = cur == null ? null : TypeRef.javaInstance(cur);
        } else if (head.kind == TypeKind.JAVA_PACKAGE) {
            t = javaFrom(head.name, parts, 1);
        } else if (head.kind == TypeKind.PY_CLASS && parts.length == 1 && !head.name.startsWith("builtins.")) {
            t = TypeRef.pyInstance(head.name);
        }
        if (t == null) {
            String simple = n.name.startsWith("typing.") ? n.name.substring(7) : n.name;
            t = builtinType(simple, args);
        }
        if (t == null) t = javaFrom(parts[0], parts, 1);
        if (t == null && (head.kind != TypeKind.UNKNOWN || bound(at, parts[0]))) t = UNKNOWN; // cannot see into it
        if (t == null) {
            if (report) {
                Range r = new Range(n.line, n.startCol, n.line, n.endCol);
                diags.put("unresolved-type-comment@" + r, new Diagnostic(r, Severity.WARNING,
                        "unresolved-type-comment", "cannot resolve type '" + n.name + "' in type comment"));
            }
            return UNKNOWN;
        }
        if (args.size() == 1 && args.get(0).kind != TypeKind.UNKNOWN && args.get(0).kind != TypeKind.NONE
                && (t.equals(LIST) || t.equals(SET) || t.kind == TypeKind.JAVA_INSTANCE)) {
            t = t.withElement(args.get(0));
        }
        return t;
    }

    private TypeRef builtinType(String name, List<TypeRef> args) {
        switch (name) {
            case "None": return TypeRef.none();
            case "str": return STR;
            case "unicode": case "Text": return UNICODE;
            case "int": return INT;
            case "long": return LONG;
            case "float": return FLOAT;
            case "bool": return BOOL;
            case "list": case "List": return LIST;
            case "dict": case "Dict": return DICT;
            case "tuple": case "Tuple": return TUPLE;
            case "set": case "Set": return SET;
            case "file": return py("file");
            case "Optional": return args.size() == 1 ? TypeRef.union(args.get(0), TypeRef.none()) : UNKNOWN;
            case "Union": return args.isEmpty() ? UNKNOWN : TypeRef.union(args.toArray(new TypeRef[0]));
            case "Any": case "object": case "basestring": case "Callable": case "Iterable": case "Sequence":
            case "Iterator": case "Mapping": case "Type": case "Generator":
                return UNKNOWN;
            default: return null;
        }
    }

    /** {@code parts[from..]} walked down from a package or class path; an instance of the class it ends on, or null. */
    private TypeRef javaFrom(String start, String[] parts, int from) {
        String cur = start;
        boolean isClass = false;
        for (int i = from; i < parts.length; i++) {
            if (isClass) {
                cur = innerClass(cur, parts[i]);
                if (cur == null) return null;
            } else if (classes().isPackage(cur + "." + parts[i])) {
                cur = cur + "." + parts[i];
            } else if (classes().classesIn(cur).contains(parts[i])) {
                cur = cur + "." + parts[i];
                isClass = true;
            } else {
                return null;
            }
        }
        return isClass ? TypeRef.javaInstance(cur) : null;
    }

    private String innerClass(String cls, String name) {
        JavaClassInfo ci = classes().classInfo(cls);
        if (ci == null) return null;
        for (JavaMember m : ci.named(name, true)) if (m.kind == JavaMember.Kind.INNER_CLASS) return m.type.name;
        return null;
    }

    /** Whether something in scope at {@code c} binds the name (an import, a class, a def, a host global, a builtin). */
    private boolean bound(Ctx c, String name) {
        if (hostGlobals.containsKey(name) || Builtins.NAMES.contains(name)) return true;
        for (Ctx p = c; p != null; p = p.parent) {
            if (p != c && p.kind == ScopeKind.CLASS) continue;
            if (p.bscope != null && p.bscope.symbols().containsKey(name)) return true;
        }
        return false;
    }

    /** The default value's type when it is a literal; what a parameter is taken to be before any call is looked at. */
    private TypeRef assumed(Run lit, arguments a, int i) {
        List<expr> defaults = a.getInternalDefaults();
        int firstDefault = a.getInternalArgs().size() - defaults.size();
        if (i < firstDefault) return UNKNOWN;
        expr d = defaults.get(i - firstDefault);
        boolean literal = d instanceof Num || d instanceof Str || (d instanceof Name && isBoolName((Name) d))
                || d instanceof org.python.antlr.ast.List || d instanceof Dict || d instanceof Tuple
                || d instanceof org.python.antlr.ast.Set;
        return literal ? lit.eval(d) : UNKNOWN;
    }

    // ---- call-site hints ------------------------------------------------------

    /** Parameter types a previous run found from the calls in this file; applied by {@link #paramState}. */
    public void applyHints(Map<FunctionDef, Map<String, TypeRef>> hints) {
        appliedHints = hints;
    }

    /**
     * Parameter types implied by the calls seen in this run, only where they differ from what a parameter is
     * taken to be without them (its literal default or unknown). A parameter every call gives the same known
     * type takes it; mixed known types make a union; any unknown argument, call through {@code *args}, or use of
     * the function as a value makes it unknown. Empty when there is nothing to say, so no second run is needed.
     */
    public Map<FunctionDef, Map<String, TypeRef>> hints() {
        Map<FunctionDef, Map<String, TypeRef>> out = new IdentityHashMap<FunctionDef, Map<String, TypeRef>>();
        for (Map.Entry<FunctionDef, Calls> e : calls.entrySet()) {
            FunctionDef f = e.getKey();
            Calls cs = e.getValue();
            Ctx dc = defCtx.get(f);
            arguments a = f.getInternalArgs();
            if (dc == null || a == null) continue;
            Run lit = new Run(dc, true);
            lit.setState(new FlowState());
            Map<String, TypeRef> m = new HashMap<String, TypeRef>();
            List<expr> args = a.getInternalArgs();
            for (int i = 0; i < args.size(); i++) {
                if (!(args.get(i) instanceof Name)) continue;
                String p = ((Name) args.get(i)).getInternalId();
                List<TypeRef> ts = new ArrayList<TypeRef>();
                collect(new Dep(f, p), ts, new HashSet<Dep>());
                if (ts.isEmpty()) continue;
                TypeRef t = TypeRef.union(ts.toArray(new TypeRef[0]));
                if (t.kind == TypeKind.NONE) t = UNKNOWN;
                if (!t.equals(assumed(lit, a, i))) m.put(p, t);
            }
            if (!m.isEmpty()) out.put(f, m);
        }
        return out;
    }

    /** Every type the parameter can receive, following arguments that are only another parameter; UNKNOWN when unsure. */
    private void collect(Dep d, List<TypeRef> out, Set<Dep> visiting) {
        if (!visiting.add(d)) return; // a cycle adds nothing of its own
        Calls cs = calls.get(d.fn);
        Ctx dc = defCtx.get(d.fn);
        arguments a = d.fn.getInternalArgs();
        if (cs == null || dc == null || a == null) {
            out.add(UNKNOWN);
            return;
        }
        boolean method = dc.kind == ScopeKind.CLASS;
        if (cs.poisoned || (method && (attributeRefs.contains(d.fn.getInternalName())
                || unresolvedCalls.contains(d.fn.getInternalName())))) {
            out.add(UNKNOWN);
            return;
        }
        int index = -1;
        List<expr> args = a.getInternalArgs();
        for (int i = 0; i < args.size(); i++) {
            if (args.get(i) instanceof Name && ((Name) args.get(i)).getInternalId().equals(d.param)) index = i;
        }
        if (index < 0) {
            out.add(UNKNOWN);
            return;
        }
        if (cs.seen.containsKey(d.param)) out.addAll(cs.seen.get(d.param));
        if (cs.omitted.contains(d.param)) out.add(defaultOf(dc, a, index));
        if (cs.deps.containsKey(d.param)) for (Dep next : cs.deps.get(d.param)) collect(next, out, visiting);
    }

    private TypeRef defaultOf(Ctx dc, arguments a, int i) {
        List<expr> defaults = a.getInternalDefaults();
        int first = a.getInternalArgs().size() - defaults.size();
        if (i < first) return UNKNOWN;
        try {
            Run r = new Run(dc, true);
            r.setState(dc.state() == null ? new FlowState() : dc.state().copy());
            return r.eval(defaults.get(i - first));
        } catch (RuntimeException e) {
            return UNKNOWN;
        }
    }

    private Calls callsOf(FunctionDef f) {
        Calls c = calls.get(f);
        if (c == null) {
            c = new Calls();
            calls.put(f, c);
        }
        return c;
    }

    private static FunctionDef method(ClassDef cd, String name) {
        FunctionDef found = null;
        if (cd != null && cd.getInternalBody() != null) {
            for (stmt s : cd.getInternalBody()) {
                if (s instanceof FunctionDef && name.equals(((FunctionDef) s).getInternalName())) found = (FunctionDef) s;
            }
        }
        return found;
    }

    private static boolean isBoolName(Name n) {
        return "True".equals(n.getInternalId()) || "False".equals(n.getInternalId());
    }

    private void bindParam(FlowState st, expr e, TypeRef t) {
        if (e instanceof Name) st.set(((Name) e).getInternalId(), t);
        else if (e instanceof Tuple) for (expr x : ((Tuple) e).getInternalElts()) bindParam(st, x, UNKNOWN);
    }

    private TypeRef returnType(Ctx c) {
        if (c.yields) return UNKNOWN;
        if (c.returns.isEmpty()) return TypeRef.none();
        return TypeRef.union(c.returns.toArray(new TypeRef[0]));
    }

    /** Return type of a Python function, probing its body (without recording facts) when not yet run. */
    private TypeRef returnOf(FuncInfo f) {
        if (f.ret != null) return f.ret;
        if (f.probing) return UNKNOWN;
        f.probing = true;
        try {
            Ctx c = newCtx(scopeFor(f.node, ScopeKind.FUNCTION), f.declCtx, ScopeKind.FUNCTION, pos.range(f.node));
            Run r = new Run(c, true);
            r.setState(paramState(c, f.node, false));
            r.block(f.node.getInternalBody());
            if (!r.st.dead) c.returns.add(TypeRef.none());
            f.ret = returnType(c);
        } catch (RuntimeException e) {
            f.ret = UNKNOWN;
        } finally {
            f.probing = false;
        }
        return f.ret;
    }

    private FuncInfo findDef(Ctx c, String name) {
        for (Ctx p = c; p != null; p = p.parent) {
            if (p != c && p.kind == ScopeKind.CLASS) continue;
            FuncInfo f = p.defs.get(name);
            if (f != null) return f;
        }
        return null;
    }

    // ---- name lookup -----------------------------------------------------

    private TypeRef lookupOuter(Ctx c, String name) {
        for (Ctx p = c.parent; p != null; p = p.parent) {
            if (p.kind == ScopeKind.CLASS) continue;
            FlowState s = p.state();
            if (s != null && s.types.containsKey(name)) return s.types.get(name);
            if (p.bscope != null && p.bscope.symbols().containsKey(name)) return UNKNOWN;
        }
        if (c.kind == ScopeKind.MODULE) {
            FlowState s = c.state();
            if (s != null && s.types.containsKey(name)) return s.types.get(name);
        }
        return builtin(name);
    }

    private static TypeRef builtin(String name) {
        if ("None".equals(name)) return TypeRef.none();
        if ("True".equals(name) || "False".equals(name)) return BOOL;
        if (Builtins.NAMES.contains(name) && !name.startsWith("_") && !Character.isUpperCase(name.charAt(0))) {
            return TypeRef.pyFunction("builtins." + name);
        }
        return UNKNOWN;
    }

    private static TypeRef py(String n) {
        return TypeRef.pyInstance("builtins." + n);
    }

    // ---- the walker ------------------------------------------------------

    private final class Loop {
        final List<FlowState> breaks = new ArrayList<FlowState>();
        final List<FlowState> continues = new ArrayList<FlowState>();
    }

    private final class Run {
        final Ctx ctx;
        final boolean probe;
        FlowState st;
        int quiet;
        expr callFunc;
        final Deque<Loop> loops = new ArrayDeque<Loop>();

        Run(Ctx ctx, boolean probe) {
            this.ctx = ctx;
            this.probe = probe;
        }

        void setState(FlowState s) {
            st = s;
            ctx.live = s;
        }

        boolean facts() {
            return !probe && quiet == 0;
        }

        Range range(org.python.antlr.PythonTree n) {
            return pos.range(n);
        }

        boolean repaired(Range r) {
            return pm.repairedLines.contains(r.startLine);
        }

        // -- statements --

        void block(List<stmt> body) {
            if (body == null) return;
            for (stmt s : body) {
                if (st.dead) break;
                Range r = range(s);
                if (!probe) ctx.snaps.put(key(r.startLine, r.startCol), st.copy());
                exec(s);
                if (!probe) ctx.snaps.put(key(r.endLine, r.endCol), st.copy());
            }
        }

        void exec(stmt s) {
            if (s instanceof Expr) {
                eval(((Expr) s).getInternalValue());
            } else if (s instanceof Assign) {
                Assign a = (Assign) s;
                expr v = a.getInternalValue();
                List<TypeRef> parts = null;
                TypeRef t;
                if (v instanceof Tuple || v instanceof org.python.antlr.ast.List) {
                    List<expr> elts = v instanceof Tuple ? ((Tuple) v).getInternalElts()
                            : ((org.python.antlr.ast.List) v).getInternalElts();
                    parts = new ArrayList<TypeRef>();
                    for (expr e : elts) parts.add(eval(e));
                    t = collection(v instanceof Tuple ? TUPLE : LIST, parts);
                    record(v, t);
                } else {
                    t = eval(v);
                }
                TypeRef declared = declaredType(a, this);
                if (declared != null) {
                    t = declared;
                    parts = null;
                }
                for (expr target : a.getInternalTargets()) bind(target, t, parts);
            } else if (s instanceof AugAssign) {
                AugAssign a = (AugAssign) s;
                TypeRef v = eval(a.getInternalValue());
                TypeRef old = a.getInternalTarget() instanceof Name ? eval(a.getInternalTarget()) : UNKNOWN;
                if (!(a.getInternalTarget() instanceof Name)) eval(a.getInternalTarget());
                bind(a.getInternalTarget(), binop(old, a.getInternalOp(), v), null);
            } else if (s instanceof Print) {
                Print p = (Print) s;
                if (p.getInternalDest() != null) eval(p.getInternalDest());
                evalAll(p.getInternalValues());
            } else if (s instanceof Return) {
                Return r = (Return) s;
                TypeRef t = r.getInternalValue() == null ? TypeRef.none() : eval(r.getInternalValue());
                ctx.returns.add(t);
                st.dead = true;
            } else if (s instanceof If) {
                If i = (If) s;
                eval(i.getInternalTest());
                FlowState entry = st;
                setState(entry.copy());
                block(i.getInternalBody());
                FlowState a = st;
                setState(entry.copy());
                block(i.getInternalOrelse());
                setState(FlowState.merge(a, st));
            } else if (s instanceof While) {
                While w = (While) s;
                loop(null, null, w.getInternalTest(), w.getInternalBody(), w.getInternalOrelse(),
                        isTrue(w.getInternalTest()));
            } else if (s instanceof For) {
                For f = (For) s;
                TypeRef it = eval(f.getInternalIter());
                loop(f.getInternalTarget(), elementOf(it), null, f.getInternalBody(), f.getInternalOrelse(), false);
            } else if (s instanceof TryExcept) {
                tryExcept((TryExcept) s);
            } else if (s instanceof TryFinally) {
                TryFinally t = (TryFinally) s;
                FlowState entry = st.copy();
                block(t.getInternalBody());
                FlowState after = st;
                // the finally block runs on every path, including the ones that return or raise
                FlowState live = after.copy();
                live.dead = false;
                setState(FlowState.merge(entry, live));
                block(t.getInternalFinalbody());
                if (after.dead) {
                    st.dead = true;
                }
            } else if (s instanceof With) {
                With w = (With) s;
                TypeRef ctxt = eval(w.getInternalContext_expr());
                if (w.getInternalOptional_vars() != null) {
                    bind(w.getInternalOptional_vars(), ctxt.equals(py("file")) ? ctxt : UNKNOWN, null);
                }
                block(w.getInternalBody());
            } else if (s instanceof FunctionDef) {
                function((FunctionDef) s);
            } else if (s instanceof ClassDef) {
                classDef((ClassDef) s);
            } else if (s instanceof Import) {
                imports((Import) s);
            } else if (s instanceof ImportFrom) {
                importFrom((ImportFrom) s);
            } else if (s instanceof Raise) {
                Raise r = (Raise) s;
                if (r.getInternalType() != null) eval(r.getInternalType());
                if (r.getInternalInst() != null) eval(r.getInternalInst());
                if (r.getInternalTback() != null) eval(r.getInternalTback());
                st.dead = true;
            } else if (s instanceof Assert) {
                Assert a = (Assert) s;
                eval(a.getInternalTest());
                if (a.getInternalMsg() != null) eval(a.getInternalMsg());
            } else if (s instanceof Delete) {
                for (expr t : ((Delete) s).getInternalTargets()) {
                    if (t instanceof Name) st.remove(((Name) t).getInternalId());
                    else eval(t);
                }
            } else if (s instanceof Break) {
                if (!loops.isEmpty()) loops.peek().breaks.add(st.copy());
                st.dead = true;
            } else if (s instanceof Continue) {
                if (!loops.isEmpty()) loops.peek().continues.add(st.copy());
                st.dead = true;
            } else if (s instanceof Exec) {
                Exec e = (Exec) s;
                eval(e.getInternalBody());
                if (e.getInternalGlobals() != null) eval(e.getInternalGlobals());
                if (e.getInternalLocals() != null) eval(e.getInternalLocals());
            }
        }

        boolean isTrue(expr test) {
            if (test instanceof Name) return "True".equals(((Name) test).getInternalId());
            if (test instanceof Num) return !String.valueOf(((Num) test).getInternalN()).equals("0");
            return false;
        }

        void loop(expr target, TypeRef elem, expr test, List<stmt> body, List<stmt> orelse, boolean forever) {
            FlowState entry = st.copy();
            Loop lp = new Loop();
            loops.push(lp);
            // first pass from the entry state
            setState(entry.copy());
            if (target != null) bind(target, elem, null);
            if (test != null) eval(test);
            block(body);
            FlowState end1 = st;
            List<FlowState> heads = new ArrayList<FlowState>();
            heads.add(entry);
            heads.add(end1);
            heads.addAll(lp.continues);
            FlowState start2 = FlowState.merge(heads.toArray(new FlowState[0]));
            // second pass from the merge of the entry and the first pass
            lp.breaks.clear();
            lp.continues.clear();
            setState(start2.copy());
            if (target != null) bind(target, elem, null);
            if (test != null) eval(test);
            block(body);
            FlowState end2 = st;
            loops.pop();
            List<FlowState> exits = new ArrayList<FlowState>();
            if (forever && !lp.breaks.isEmpty()) {
                exits.addAll(lp.breaks);
            } else {
                exits.add(start2);
                exits.add(end2);
                exits.addAll(lp.continues);
                exits.addAll(lp.breaks);
            }
            setState(FlowState.merge(exits.toArray(new FlowState[0])));
            if (!forever) block(orelse);
        }

        void tryExcept(TryExcept t) {
            FlowState entry = st.copy();
            setState(entry.copy());
            block(t.getInternalBody());
            FlowState bodyEnd = st;
            FlowState hStart = FlowState.merge(entry, bodyEnd);
            List<FlowState> outs = new ArrayList<FlowState>();
            setState(bodyEnd.copy());
            if (!st.dead) block(t.getInternalOrelse());
            outs.add(st);
            for (excepthandler h : t.getInternalHandlers()) {
                if (!(h instanceof ExceptHandler)) continue;
                ExceptHandler eh = (ExceptHandler) h;
                setState(hStart.copy());
                if (eh.getInternalType() != null) eval(eh.getInternalType());
                if (eh.getInternalName() != null) bind(eh.getInternalName(), UNKNOWN, null);
                block(eh.getInternalBody());
                outs.add(st);
            }
            setState(FlowState.merge(outs.toArray(new FlowState[0])));
        }

        void function(FunctionDef f) {
            if (f.getInternalDecorator_list() != null) evalAll(f.getInternalDecorator_list());
            arguments a = f.getInternalArgs();
            if (a != null && a.getInternalDefaults() != null) evalAll(a.getInternalDefaults());
            String name = f.getInternalName();
            FuncInfo info = new FuncInfo(f, ctx);
            ctx.defs.put(name, info);
            if (!probe) {
                defCtx.put(f, ctx);
                if (f.getInternalDecorator_list() != null && !f.getInternalDecorator_list().isEmpty()) callsOf(f).poisoned = true;
            }
            st.set(name, TypeRef.pyFunction(name));
            if (!probe) queue.add(new Work(ctx, f, null, info, null));
        }

        void classDef(ClassDef c) {
            if (c.getInternalDecorator_list() != null) evalAll(c.getInternalDecorator_list());
            if (c.getInternalBases() != null) evalAll(c.getInternalBases());
            String name = c.getInternalName();
            ClassInfo info = new ClassInfo(c, ctx);
            if (ctx.kind == ScopeKind.MODULE) userClasses.put(name, info);
            st.set(name, TypeRef.pyClass(name));
            if (!probe) queue.add(new Work(ctx, null, c, null, info));
        }

        // -- binding --

        void bind(expr target, TypeRef t, List<TypeRef> parts) {
            if (target instanceof Name) {
                st.set(((Name) target).getInternalId(), t);
            } else if (target instanceof Tuple || target instanceof org.python.antlr.ast.List) {
                List<expr> elts = target instanceof Tuple ? ((Tuple) target).getInternalElts()
                        : ((org.python.antlr.ast.List) target).getInternalElts();
                TypeRef elem = elementOf(t);
                for (int i = 0; i < elts.size(); i++) {
                    TypeRef part = parts != null && parts.size() == elts.size() ? parts.get(i) : elem;
                    bind(elts.get(i), part, null);
                }
            } else if (target instanceof Attribute) {
                Attribute at = (Attribute) target;
                attribute(eval(at.getInternalValue()), at.getInternalAttr(), at);
            } else if (target instanceof Subscript) {
                Subscript sub = (Subscript) target;
                eval(sub.getInternalValue());
                evalSlice(sub.getInternalSlice());
            }
        }

        // -- expressions --

        void evalAll(List<? extends expr> es) {
            if (es == null) return;
            for (expr e : es) if (e != null) eval(e);
        }

        void record(expr e, TypeRef t) {
            if (probe) return;
            Range r = range(e);
            exprEnds.put(key(r.endLine, r.endCol), t);
        }

        TypeRef eval(expr e) {
            TypeRef t = eval0(e);
            if (e instanceof Name || e instanceof Attribute || e instanceof Call || e instanceof Subscript
                    || e instanceof Str || e instanceof Num) {
                record(e, t);
            }
            return t;
        }

        private TypeRef eval0(expr e) {
            if (e == null) return UNKNOWN;
            if (e instanceof Name) {
                TypeRef t = name((Name) e);
                if (t.kind == TypeKind.PY_FUNCTION && e != callFunc && !probe) { // the function is passed around: unseen calls
                    FuncInfo fi = t.name.indexOf('.') < 0 && t.name.indexOf('#') < 0 && !t.name.startsWith("<") ? findDef(ctx, t.name) : null;
                    if (fi != null) callsOf(fi.node).poisoned = true;
                }
                return t;
            }
            if (e instanceof Num) {
                Object n = ((Num) e).getInternalN();
                return n instanceof PyFloat ? FLOAT : n instanceof PyLong ? LONG : n instanceof PyComplex ? UNKNOWN : INT;
            }
            if (e instanceof Str) return ((Str) e).getInternalS() instanceof PyUnicode ? UNICODE : STR;
            if (e instanceof Attribute) {
                Attribute a = (Attribute) e;
                if (e != callFunc && !probe) attributeRefs.add(a.getInternalAttr());
                return attribute(eval(a.getInternalValue()), a.getInternalAttr(), a);
            }
            if (e instanceof Call) return call((Call) e);
            if (e instanceof Subscript) {
                Subscript s = (Subscript) e;
                TypeRef v = eval(s.getInternalValue());
                boolean slice = evalSlice(s.getInternalSlice());
                if (slice) return v.kind == TypeKind.PY_INSTANCE || v.kind == TypeKind.JAVA_ARRAY ? v : UNKNOWN;
                return v.kind == TypeKind.JAVA_ARRAY || (v.kind == TypeKind.PY_INSTANCE && v.element != null)
                        || v.kind == TypeKind.JAVA_INSTANCE ? orUnknown(v.element) : strOrUnknown(v);
            }
            if (e instanceof org.python.antlr.ast.List) return collection(LIST, evalEach(((org.python.antlr.ast.List) e).getInternalElts()));
            if (e instanceof Tuple) return collection(TUPLE, evalEach(((Tuple) e).getInternalElts()));
            if (e instanceof org.python.antlr.ast.Set) return collection(SET, evalEach(((org.python.antlr.ast.Set) e).getInternalElts()));
            if (e instanceof Dict) {
                Dict d = (Dict) e;
                evalAll(d.getInternalKeys());
                evalAll(d.getInternalValues());
                return DICT;
            }
            if (e instanceof BinOp) {
                BinOp b = (BinOp) e;
                TypeRef l = eval(b.getInternalLeft());
                TypeRef r = eval(b.getInternalRight());
                return binop(l, b.getInternalOp(), r);
            }
            if (e instanceof BoolOp) {
                List<TypeRef> ts = evalEach(((BoolOp) e).getInternalValues());
                return TypeRef.union(ts.toArray(new TypeRef[0]));
            }
            if (e instanceof Compare) {
                Compare c = (Compare) e;
                eval(c.getInternalLeft());
                evalAll(c.getInternalComparators());
                return BOOL;
            }
            if (e instanceof UnaryOp) {
                UnaryOp u = (UnaryOp) e;
                TypeRef o = eval(u.getInternalOperand());
                return u.getInternalOp() == org.python.antlr.ast.unaryopType.Not ? BOOL : o;
            }
            if (e instanceof IfExp) {
                IfExp i = (IfExp) e;
                eval(i.getInternalTest());
                return TypeRef.union(eval(i.getInternalBody()), eval(i.getInternalOrelse()));
            }
            if (e instanceof Lambda) {
                Lambda l = (Lambda) e;
                arguments a = l.getInternalArgs();
                if (a != null && a.getInternalDefaults() != null) evalAll(a.getInternalDefaults());
                FlowState saved = st;
                setState(saved.copy());
                quiet++;
                try {
                    for (expr p : a == null ? new ArrayList<expr>() : a.getInternalArgs()) bindParam(st, p, UNKNOWN);
                    if (a != null && a.getInternalVarargName() != null) st.set(a.getInternalVarargName().getInternalId(), TUPLE);
                    if (a != null && a.getInternalKwargName() != null) st.set(a.getInternalKwargName().getInternalId(), DICT);
                    eval(l.getInternalBody());
                } finally {
                    quiet--;
                    setState(saved);
                }
                return TypeRef.pyFunction("<lambda>");
            }
            if (e instanceof ListComp) {
                ListComp lc = (ListComp) e;
                generators(lc.getInternalGenerators()); // Python 2: the targets leak into this scope
                TypeRef el = eval(lc.getInternalElt());
                return el.kind == TypeKind.UNKNOWN ? LIST : LIST.withElement(el);
            }
            if (e instanceof GeneratorExp) {
                GeneratorExp g = (GeneratorExp) e;
                scoped(g.getInternalGenerators(), g.getInternalElt(), null);
                return UNKNOWN;
            }
            if (e instanceof SetComp) {
                SetComp g = (SetComp) e;
                scoped(g.getInternalGenerators(), g.getInternalElt(), null);
                return SET;
            }
            if (e instanceof DictComp) {
                DictComp g = (DictComp) e;
                scoped(g.getInternalGenerators(), g.getInternalKey(), g.getInternalValue());
                return DICT;
            }
            if (e instanceof Repr) {
                eval(((Repr) e).getInternalValue());
                return STR;
            }
            if (e instanceof Yield) {
                ctx.yields = true;
                if (((Yield) e).getInternalValue() != null) eval(((Yield) e).getInternalValue());
                return UNKNOWN;
            }
            return UNKNOWN;
        }

        private TypeRef orUnknown(TypeRef t) {
            return t == null ? UNKNOWN : t;
        }

        private TypeRef strOrUnknown(TypeRef v) {
            return v.equals(STR) || v.equals(UNICODE) ? v : UNKNOWN;
        }

        /** @return true for a slice (x[a:b]), false for an index */
        boolean evalSlice(org.python.antlr.base.slice s) {
            if (s instanceof Index) {
                eval(((Index) s).getInternalValue());
                return false;
            }
            if (s instanceof org.python.antlr.ast.Slice) {
                org.python.antlr.ast.Slice sl = (org.python.antlr.ast.Slice) s;
                if (sl.getInternalLower() != null) eval(sl.getInternalLower());
                if (sl.getInternalUpper() != null) eval(sl.getInternalUpper());
                if (sl.getInternalStep() != null) eval(sl.getInternalStep());
                return true;
            }
            if (s instanceof org.python.antlr.ast.ExtSlice) {
                for (org.python.antlr.base.slice x : ((org.python.antlr.ast.ExtSlice) s).getInternalDims()) evalSlice(x);
            }
            return true;
        }

        List<TypeRef> evalEach(List<expr> es) {
            List<TypeRef> out = new ArrayList<TypeRef>();
            if (es != null) for (expr e : es) out.add(eval(e));
            return out;
        }

        void generators(List<comprehension> gens) {
            if (gens == null) return;
            for (comprehension c : gens) {
                TypeRef it = eval(c.getInternalIter());
                if (c.getInternalTarget() != null) bind(c.getInternalTarget(), elementOf(it), null);
                if (c.getInternalIfs() != null) evalAll(c.getInternalIfs());
            }
        }

        /** Generator expressions, set and dict comprehensions have their own scope: bind in a copy. */
        void scoped(List<comprehension> gens, expr a, expr b) {
            FlowState saved = st;
            setState(saved.copy());
            try {
                generators(gens);
                if (a != null) eval(a);
                if (b != null) eval(b);
            } finally {
                setState(saved);
            }
        }

        TypeRef name(Name n) {
            String id = n.getInternalId();
            if (id == null) return UNKNOWN;
            Range r = range(n);
            if (facts() && ctx.lintable && ctx.locals.contains(id) && !repaired(r)) {
                boolean never = !st.maybe.contains(id);
                boolean some = !never && !st.assigned.contains(id);
                flag("used-before-assignment", r, Severity.ERROR,
                        "local variable '" + id + "' referenced before assignment", never);
                flag("possibly-unbound", r, Severity.WARNING, "'" + id + "' may be unbound", some);
            }
            TypeRef t = st.types.get(id);
            if (t != null) return t;
            if (ctx.locals.contains(id) && ctx.kind != ScopeKind.MODULE) return UNKNOWN;
            return lookupOuter(ctx, id);
        }

        void flag(String code, Range r, Severity sev, String msg, boolean problem) {
            String k = code + "@" + r;
            if (problem) diags.put(k, new Diagnostic(r, sev, code, msg));
            else diags.remove(k);
        }

        // -- attributes and calls --

        TypeRef attribute(TypeRef recv, String name, expr node) {
            if (recv.isConvertedString()) recv = STR;
            switch (recv.kind) {
                case JAVA_PACKAGE: {
                    String sub = recv.name + "." + name;
                    if (classes().isPackage(sub)) return TypeRef.javaPackage(sub);
                    if (classes().classesIn(recv.name).contains(name)) return TypeRef.javaClass(sub);
                    return UNKNOWN;
                }
                case JAVA_CLASS:
                case JAVA_INSTANCE:
                    return javaAttribute(recv, name, node);
                case PY_MODULE: {
                    PyModuleInfo mi = modules().module(recv.name);
                    if (mi != null) for (PyMember m : mi.members()) if (m.name.equals(name)) return m.type;
                    return modules().exists(recv.name + "." + name) ? TypeRef.pyModule(recv.name + "." + name) : UNKNOWN;
                }
                case PY_INSTANCE:
                case PY_CLASS: {
                    if (recv.name.startsWith("builtins.")) {
                        String t = recv.name.substring(9);
                        for (PyMember m : PyBuiltinTypes.members(t)) if (m.name.equals(name)) return m.type;
                        return UNKNOWN;
                    }
                    ClassInfo ci = userClasses.get(recv.name);
                    if (ci != null && ci.body != null && ci.body.end != null) {
                        TypeRef t = ci.body.end.types.get(name);
                        return t == null ? UNKNOWN : t;
                    }
                    return UNKNOWN;
                }
                case UNION: {
                    List<TypeRef> ts = new ArrayList<TypeRef>();
                    for (TypeRef o : recv.options) ts.add(attribute(o, name, null));
                    return TypeRef.union(ts.toArray(new TypeRef[0]));
                }
                default:
                    return UNKNOWN;
            }
        }

        private TypeRef javaAttribute(TypeRef recv, String name, expr node) {
            JavaClassInfo ci = classes().classInfo(recv.name);
            if (ci == null) return UNKNOWN;
            boolean isClass = recv.kind == TypeKind.JAVA_CLASS;
            List<JavaMember> ms = isClass ? ci.named(name, true) : ci.named(name, false);
            if (ms.isEmpty()) ms = isClass ? ci.named(name, false) : ci.named(name, true);
            Range r = node == null ? null : range(node);
            if (ms.isEmpty()) {
                if (r != null && facts() && !repaired(r)) {
                    boolean flag = !name.startsWith("_") && ci.isComplete() && notPythonAdded(ci, name);
                    flag("unknown-attribute", attributeRange(node), Severity.WARNING,
                            "'" + recv + "' has no attribute '" + name + "'", flag);
                }
                return UNKNOWN;
            }
            if (r != null && facts()) flag("unknown-attribute", attributeRange(node), Severity.WARNING, "", false);
            JavaMember m = ms.get(0);
            switch (m.kind) {
                case FIELD:
                case BEAN_PROPERTY:
                    return isClass && m.kind == JavaMember.Kind.BEAN_PROPERTY ? UNKNOWN : m.type;
                case INNER_CLASS:
                    return TypeRef.javaClass(m.type.name);
                default:
                    return TypeRef.pyFunction(recv.name + "#" + name);
            }
        }

        /** Jython adds list, set and dict methods to Java collections and maps; other special classes are not checked. */
        private boolean notPythonAdded(JavaClassInfo ci, String name) {
            if (!ci.hasPythonBehaviour()) return true;
            String kind = ci.pythonKind();
            if (kind == null) return false;
            for (String t : kind.equals("dict") ? new String[] {"dict"} : new String[] {"list", "set"}) {
                for (PyMember m : PyBuiltinTypes.members(t)) if (m.name.equals(name)) return false;
            }
            return true;
        }

        /** The attribute name itself (after the last dot), so the squiggle sits on it. */
        Range attributeRange(expr node) {
            Range r = range(node);
            if (node instanceof Attribute) {
                String a = ((Attribute) node).getInternalAttr();
                return new Range(r.endLine, Math.max(0, r.endCol - a.length()), r.endLine, r.endCol);
            }
            return r;
        }

        TypeRef call(Call c) {
            expr func = c.getInternalFunc();
            List<TypeRef> argTypes = new ArrayList<TypeRef>();
            List<String> strings = new ArrayList<String>();
            for (expr a : c.getInternalArgs()) {
                argTypes.add(eval(a));
                strings.add(a instanceof Str ? String.valueOf(((Str) a).getInternalS()) : null);
            }
            boolean dynamic = c.getInternalStarargs() != null || c.getInternalKwargs() != null
                    || (c.getInternalKeywords() != null && !c.getInternalKeywords().isEmpty());
            Map<String, TypeRef> kwTypes = new LinkedHashMap<String, TypeRef>();
            if (c.getInternalKeywords() != null) {
                for (keyword k : c.getInternalKeywords()) kwTypes.put(k.getInternalArg(), eval(k.getInternalValue()));
            }
            if (c.getInternalStarargs() != null) eval(c.getInternalStarargs());
            if (c.getInternalKwargs() != null) eval(c.getInternalKwargs());

            TypeRef result;
            if (func instanceof Attribute) {
                Attribute at = (Attribute) func;
                TypeRef recv = eval(at.getInternalValue());
                TypeRef member = attribute(recv, at.getInternalAttr(), at);
                record(func, member);
                track(c, recv, argTypes, kwTypes);
                TypeRef h = hook(new CallSite(text(at.getInternalValue()), recv, at.getInternalAttr(), argTypes,
                        strings, -1, range(c)));
                result = h != null ? h : callMethod(recv, member, at.getInternalAttr(), argTypes, dynamic, c);
            } else {
                callFunc = func;
                TypeRef ft = eval(func);
                track(c, ft, argTypes, kwTypes);
                String id = func instanceof Name ? ((Name) func).getInternalId() : "";
                TypeRef h = func instanceof Name ? hook(new CallSite("", UNKNOWN, id, argTypes, strings, -1, range(c))) : null;
                result = h != null ? h : callValue(ft, id, argTypes, dynamic, c);
            }
            return result;
        }

        /** Remembers what this call passes to the Python function it reaches, for {@link Evaluator#hints()}. */
        void track(Call c, TypeRef recvOrFunc, List<TypeRef> args, Map<String, TypeRef> kw) {
            if (probe) return;
            expr func = c.getInternalFunc();
            FunctionDef target = null;
            int skip = 0;
            boolean poison = false;
            if (func instanceof Attribute) {
                Attribute at = (Attribute) func;
                String name = at.getInternalAttr();
                ClassDef cd = null;
                if ((recvOrFunc.kind == TypeKind.PY_INSTANCE || recvOrFunc.kind == TypeKind.PY_CLASS)
                        && !recvOrFunc.name.startsWith("builtins.")) {
                    ClassInfo ci = userClasses.get(recvOrFunc.name);
                    cd = ci == null ? null : ci.node;
                    if (recvOrFunc.kind == TypeKind.PY_INSTANCE) skip = 1;
                    else poison = true; // Class.method(obj, ...): self is passed by hand
                } else if (isSelf(at.getInternalValue())) {
                    cd = ctx.parent.owner;
                    skip = 1;
                } else if (recvOrFunc.kind == TypeKind.UNKNOWN) {
                    unresolvedCalls.add(name);
                }
                target = method(cd, name);
            } else if (recvOrFunc.kind == TypeKind.PY_FUNCTION) {
                String n = recvOrFunc.name;
                if (n.indexOf('.') < 0 && n.indexOf('#') < 0 && !n.startsWith("<")) {
                    FuncInfo fi = findDef(ctx, n);
                    target = fi == null ? null : fi.node;
                }
            } else if (recvOrFunc.kind == TypeKind.PY_CLASS && !recvOrFunc.name.startsWith("builtins.")) {
                ClassInfo ci = userClasses.get(recvOrFunc.name);
                target = ci == null ? null : method(ci.node, "__init__");
                skip = 1;
            }
            if (target == null || target.getInternalArgs() == null) return;
            Calls cs = callsOf(target);
            boolean star = c.getInternalStarargs() != null || c.getInternalKwargs() != null;
            if (poison || star || quiet > 0) {
                cs.poisoned = true;
                return;
            }
            List<expr> params = target.getInternalArgs().getInternalArgs();
            Map<String, expr> kwExprs = new HashMap<String, expr>();
            if (c.getInternalKeywords() != null) for (keyword k : c.getInternalKeywords()) kwExprs.put(k.getInternalArg(), k.getInternalValue());
            for (int i = skip; i < params.size(); i++) {
                if (!(params.get(i) instanceof Name)) continue;
                String p = ((Name) params.get(i)).getInternalId();
                int j = i - skip;
                TypeRef t = j < args.size() ? args.get(j) : kw.get(p);
                expr ae = j < args.size() ? c.getInternalArgs().get(j) : kwExprs.get(p);
                Dep dep = t != null && t.kind == TypeKind.UNKNOWN ? passThrough(ae) : null;
                if (t == null) {
                    cs.omitted.add(p);
                } else if (dep != null) {
                    Set<Dep> ds = cs.deps.get(p);
                    if (ds == null) {
                        ds = new LinkedHashSet<Dep>();
                        cs.deps.put(p, ds);
                    }
                    ds.add(dep);
                } else {
                    Set<TypeRef> seen = cs.seen.get(p);
                    if (seen == null) {
                        seen = new LinkedHashSet<TypeRef>();
                        cs.seen.put(p, seen);
                    }
                    seen.add(t);
                }
            }
        }

        /** The enclosing function's parameter when the argument is that name and nothing rebinds it; else null. */
        Dep passThrough(expr e) {
            if (!(e instanceof Name) || ctx.fn == null || ctx.bscope == null) return null;
            Symbol sym = ctx.bscope.symbols().get(((Name) e).getInternalId());
            if (sym == null || sym.kind != jythonls.core.model.SymbolKind.PARAMETER || sym.definitions.size() != 1) return null;
            return new Dep(ctx.fn, sym.name);
        }

        /** {@code self} inside a method: the first parameter of a function that sits directly in a class body. */
        boolean isSelf(expr e) {
            if (!(e instanceof Name) || ctx.kind != ScopeKind.FUNCTION || ctx.fn == null || ctx.parent == null
                    || ctx.parent.kind != ScopeKind.CLASS || ctx.parent.owner == null) {
                return false;
            }
            arguments a = ctx.fn.getInternalArgs();
            return a != null && !a.getInternalArgs().isEmpty() && a.getInternalArgs().get(0) instanceof Name
                    && ((Name) a.getInternalArgs().get(0)).getInternalId().equals(((Name) e).getInternalId());
        }

        TypeRef hook(CallSite site) {
            try {
                return hook.returnType(site, dctx);
            } catch (RuntimeException e) {
                return null; // host code must not break analysis
            }
        }

        String text(expr e) {
            Range r = range(e);
            if (r.startLine != r.endLine) return "";
            if (r.startLine >= lines.length || r.endCol > lines[r.startLine].length()) return "";
            return lines[r.startLine].substring(r.startCol, r.endCol);
        }

        TypeRef callMethod(TypeRef recv, TypeRef member, String name, List<TypeRef> args, boolean dynamic, Call c) {
            if (recv.isConvertedString()) recv = STR;
            if (recv.kind == TypeKind.JAVA_INSTANCE || recv.kind == TypeKind.JAVA_CLASS) {
                JavaClassInfo ci = classes().classInfo(recv.name);
                if (ci == null) return UNKNOWN;
                boolean isClass = recv.kind == TypeKind.JAVA_CLASS;
                List<JavaMember> ms = new ArrayList<JavaMember>();
                for (JavaMember m : ci.named(name, isClass)) if (m.kind == JavaMember.Kind.METHOD) ms.add(m);
                if (ms.isEmpty() && !isClass) {
                    for (JavaMember m : ci.named(name, true)) if (m.kind == JavaMember.Kind.METHOD) ms.add(m);
                }
                if (member.kind == TypeKind.JAVA_CLASS) return TypeRef.javaInstance(member.name); // inner class
                if (ms.isEmpty()) return UNKNOWN;
                Range r = range(c);
                if (facts() && !repaired(r) && !(isClass && ci.named(name, true).isEmpty())) {
                    flag("no-matching-overload", r, Severity.WARNING,
                            "no overload of '" + name + "' takes " + args.size() + " argument"
                                    + (args.size() == 1 ? "" : "s"),
                            !dynamic && ci.isComplete() && accepting(ms, args.size()).isEmpty());
                }
                TypeRef t = choose(ms, args);
                if (t.kind == TypeKind.JAVA_INSTANCE && recv.tag != null && t.tag == null && t.name.equals(recv.name)) {
                    t = t.withTag(recv.tag); // host tags survive calls that return the receiver's own type
                }
                return t;
            }
            if (recv.kind == TypeKind.PY_INSTANCE && recv.name.startsWith("builtins.")) {
                return PyBuiltinTypes.returnTypeOf(recv.name.substring(9), name);
            }
            if (recv.kind == TypeKind.PY_INSTANCE || recv.kind == TypeKind.PY_CLASS) {
                ClassInfo ci = userClasses.get(recv.name);
                if (ci != null && ci.body != null) {
                    FuncInfo f = ci.body.defs.get(name);
                    if (f != null) return returnOf(f);
                }
                return callValue(member, name, args, dynamic, c);
            }
            return callValue(member, name, args, dynamic, c);
        }

        TypeRef callValue(TypeRef ft, String name, List<TypeRef> args, boolean dynamic, Call c) {
            switch (ft.kind) {
                case PY_FUNCTION: {
                    String n = ft.name;
                    if (n.startsWith("builtins.")) return PyBuiltinTypes.builtinFunctionReturn(n.substring(9));
                    if (n.indexOf('.') >= 0 || n.indexOf('#') >= 0 || n.startsWith("<")) return UNKNOWN;
                    FuncInfo f = findDef(ctx, n);
                    return f == null ? UNKNOWN : returnOf(f);
                }
                case PY_CLASS:
                    return TypeRef.pyInstance(ft.name);
                case JAVA_CLASS: {
                    JavaClassInfo ci = classes().classInfo(ft.name);
                    Range r = range(c);
                    if (ci != null && facts() && !repaired(r)) {
                        boolean none = !dynamic && !ci.isInterface && ci.isComplete()
                                && !ci.constructors().isEmpty() && accepting(ci.constructors(), args.size()).isEmpty();
                        flag("no-matching-overload", r, Severity.WARNING,
                                "no constructor of '" + ft + "' takes " + args.size() + " argument"
                                        + (args.size() == 1 ? "" : "s"), none);
                    }
                    TypeRef made = TypeRef.javaInstance(ft.name);
                    return ft.name.equals("java.lang.String") ? made.withTag(TypeRef.JAVA_STRING_OBJECT) : made;
                }
                default:
                    return UNKNOWN;
            }
        }

        // -- imports --

        void imports(Import imp) {
            for (alias a : imp.getInternalNames()) {
                String full = a.getInternalName();
                Range r = aliasRange(a, imp);
                if (facts() && !repaired(r)) checkImportPath(full, r);
                String asname = a.getInternalAsname();
                int dot = full.indexOf('.');
                String head = dot < 0 ? full : full.substring(0, dot);
                if (asname != null) st.set(asname, resolveDotted(full));
                else st.set(head, resolveDotted(head));
            }
        }

        void importFrom(ImportFrom imp) {
            String mod = imp.getInternalModule();
            if (mod == null || "__future__".equals(mod) || (imp.getInternalLevel() != null && imp.getInternalLevel() > 0)) {
                for (alias a : imp.getInternalNames()) bindName(a, UNKNOWN);
                return;
            }
            for (alias a : imp.getInternalNames()) {
                String name = a.getInternalName();
                if ("*".equals(name)) continue;
                Range r = aliasRange(a, imp);
                TypeRef t = UNKNOWN;
                if (classes().isPackage(mod)) {
                    String sub = mod + "." + name;
                    if (classes().classesIn(mod).contains(name)) t = TypeRef.javaClass(sub);
                    else if (classes().isPackage(sub)) t = TypeRef.javaPackage(sub);
                    else if (facts() && !repaired(r)) {
                        flag("unresolved-import", r, Severity.ERROR,
                                "cannot import name '" + name + "' from package '" + mod + "'", true);
                    }
                } else if (isJavaClass(mod)) {
                    JavaClassInfo ci = classes().classInfo(mod);
                    List<JavaMember> ms = ci == null ? new ArrayList<JavaMember>() : ci.named(name, true);
                    if (ci != null && ms.isEmpty()) ms = ci.named(name, false);
                    if (!ms.isEmpty()) {
                        JavaMember m = ms.get(0);
                        t = m.kind == JavaMember.Kind.INNER_CLASS ? TypeRef.javaClass(m.type.name)
                                : m.kind == JavaMember.Kind.FIELD ? m.type : TypeRef.pyFunction(mod + "#" + name);
                    } else if (ci != null && ci.isComplete() && facts() && !repaired(r)) {
                        flag("unresolved-import", r, Severity.ERROR,
                                "cannot import name '" + name + "' from class '" + mod + "'", true);
                    }
                } else {
                    PyModuleInfo mi = modules().module(mod);
                    if (mi != null) {
                        for (PyMember m : mi.members()) if (m.name.equals(name)) t = m.type;
                        if (t.kind == TypeKind.UNKNOWN && modules().exists(mod + "." + name)) {
                            t = TypeRef.pyModule(mod + "." + name);
                        }
                    }
                }
                bindName(a, t);
            }
        }

        /** The dotted name in the source; alias nodes carry no position of their own. */
        Range aliasRange(alias a, stmt owner) {
            List<Name> parts = a.getInternalNameNodes();
            if (parts == null || parts.isEmpty()) return range(owner);
            Range first = range(parts.get(0)), last = range(parts.get(parts.size() - 1));
            return new Range(first.startLine, first.startCol, last.endLine, last.endCol);
        }

        private void bindName(alias a, TypeRef t) {
            String name = a.getInternalName();
            if ("*".equals(name)) return;
            st.set(a.getInternalAsname() != null ? a.getInternalAsname() : name, t);
        }

        boolean isJavaClass(String dotted) {
            int dot = dotted.lastIndexOf('.');
            return dot > 0 && classes().isPackage(dotted.substring(0, dot))
                    && classes().classesIn(dotted.substring(0, dot)).contains(dotted.substring(dot + 1));
        }

        TypeRef resolveDotted(String dotted) {
            if (classes().isPackage(dotted)) return TypeRef.javaPackage(dotted);
            if (isJavaClass(dotted)) return TypeRef.javaClass(dotted);
            if (modules().exists(dotted)) return TypeRef.pyModule(dotted);
            return UNKNOWN;
        }

        /** {@code import a.b.c}: flagged only where the namespace is closed (java, javax, a jar only, or a Lib module). */
        void checkImportPath(String full, Range r) {
            String[] parts = full.split("\\.");
            String root = parts[0];
            boolean problem = false;
            String bad = full;
            if (classes().isPackage(root) && (root.equals("java") || root.equals("javax") || !classes().jdkHasRoot(root))) {
                String prefix = root;
                for (int i = 1; i < parts.length; i++) {
                    String next = prefix + "." + parts[i];
                    if (classes().isPackage(next)) {
                        prefix = next;
                        continue;
                    }
                    if (!classes().classesIn(prefix).contains(parts[i])) {
                        problem = true;
                        bad = next;
                    }
                    break; // a class: what follows is its inner classes
                }
            } else if (modules().isLibModule(root) && !modules().exists(full)) {
                problem = true;
            }
            flag("unresolved-import", r, Severity.ERROR, "no module or package named '" + bad + "'", problem);
        }
    }

    // ---- type helpers ----------------------------------------------------

    private static TypeRef collection(TypeRef base, List<TypeRef> elems) {
        if (elems.isEmpty()) return base;
        TypeRef first = elems.get(0);
        for (TypeRef t : elems) if (!t.equals(first)) return base;
        return first.kind == TypeKind.UNKNOWN ? base : base.withElement(first);
    }

    private TypeRef elementOf(TypeRef t) {
        switch (t.kind) {
            case JAVA_ARRAY:
                return t.element == null ? UNKNOWN : t.element;
            case JAVA_INSTANCE: {
                if (t.element != null) return t.element;
                if (t.name.equals("java.lang.String")) return STR;
                JavaClassInfo ci = classes().classInfo(t.name);
                TypeRef e = ci == null ? null : ci.iterableElement();
                return e == null ? UNKNOWN : e;
            }
            case PY_INSTANCE:
                if (t.element != null) return t.element;
                return t.equals(STR) || t.equals(UNICODE) ? t : UNKNOWN;
            default:
                return UNKNOWN;
        }
    }

    private TypeRef binop(TypeRef l, operatorType op, TypeRef r) {
        if (l.kind != TypeKind.PY_INSTANCE || r.kind != TypeKind.PY_INSTANCE) return UNKNOWN;
        if (l.equals(r) && (l.equals(STR) || l.equals(UNICODE) || l.equals(INT) || l.equals(LONG) || l.equals(FLOAT)
                || l.name.equals("builtins.list") || l.name.equals("builtins.tuple"))) {
            return l;
        }
        if (op == operatorType.Mod && (l.equals(STR) || l.equals(UNICODE))) return l;
        if (op == operatorType.Mult && (l.equals(STR) || l.equals(UNICODE)) && !r.equals(FLOAT)) return l;
        if (op == operatorType.Mult && (r.equals(STR) || r.equals(UNICODE)) && !l.equals(FLOAT)) return r;
        Set<String> numeric = new java.util.HashSet<String>(Arrays.asList("builtins.int", "builtins.long",
                "builtins.float", "builtins.bool"));
        if (numeric.contains(l.name) && numeric.contains(r.name)) {
            if (l.equals(FLOAT) || r.equals(FLOAT)) return FLOAT;
            if (l.equals(LONG) || r.equals(LONG)) return LONG;
            return INT;
        }
        return UNKNOWN;
    }

    // ---- overloads -------------------------------------------------------

    private static List<JavaMember> accepting(List<JavaMember> ms, int n) {
        List<JavaMember> out = new ArrayList<JavaMember>();
        for (JavaMember m : ms) {
            int p = m.paramTypes.size();
            if (p == n || (m.varargs && n >= p - 1)) out.add(m);
        }
        return out;
    }

    /** Overload by argument count, then by known argument types (first match). */
    private TypeRef choose(List<JavaMember> ms, List<TypeRef> args) {
        List<JavaMember> byCount = accepting(ms, args.size());
        if (byCount.isEmpty()) return UNKNOWN;
        for (JavaMember m : byCount) {
            if (m.paramTypes.size() == args.size() && fits(m, args)) return m.type;
        }
        TypeRef first = byCount.get(0).type;
        for (JavaMember m : byCount) if (!m.type.equals(first)) return UNKNOWN;
        return first;
    }

    private boolean fits(JavaMember m, List<TypeRef> args) {
        for (int i = 0; i < args.size(); i++) {
            if (!compatible(m.paramTypes.get(i), args.get(i))) return false;
        }
        return true;
    }

    private boolean compatible(TypeRef param, TypeRef arg) {
        if (arg.kind == TypeKind.UNKNOWN || param.kind == TypeKind.UNKNOWN) return true;
        if (arg.kind == TypeKind.NONE) return param.kind != TypeKind.PY_INSTANCE;
        if (param.kind == TypeKind.PY_INSTANCE) {
            if (arg.kind != TypeKind.PY_INSTANCE) return false;
            if (param.equals(arg)) return true;
            boolean pn = param.equals(INT) || param.equals(LONG) || param.equals(FLOAT);
            boolean an = arg.equals(INT) || arg.equals(LONG) || arg.equals(FLOAT) || arg.equals(BOOL);
            return pn && an || param.equals(BOOL);
        }
        if (param.kind == TypeKind.JAVA_INSTANCE) {
            if (param.name.equals("java.lang.String")) {
                return arg.equals(STR) || arg.equals(UNICODE) || arg.equals(JAVA_STRING);
            }
            if (param.name.equals("java.lang.Object")) return true;
            if (arg.kind == TypeKind.JAVA_INSTANCE) return classes().isAssignable(param.name, arg.name);
            return arg.kind == TypeKind.PY_INSTANCE ? false : true;
        }
        return true;
    }
}
