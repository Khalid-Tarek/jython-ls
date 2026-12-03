package jythonls.core.model;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Deque;
import java.util.List;
import java.util.Set;
import jythonls.core.Range;
import jythonls.core.parse.ParsedModule;
import jythonls.core.parse.Positions;
import org.python.antlr.PythonTree;
import org.python.antlr.Visitor;
import org.python.antlr.ast.AugAssign;
import org.python.antlr.ast.ClassDef;
import org.python.antlr.ast.DictComp;
import org.python.antlr.ast.Exec;
import org.python.antlr.ast.FunctionDef;
import org.python.antlr.ast.GeneratorExp;
import org.python.antlr.ast.Global;
import org.python.antlr.ast.Import;
import org.python.antlr.ast.ImportFrom;
import org.python.antlr.ast.Lambda;
import org.python.antlr.ast.Module;
import org.python.antlr.ast.Name;
import org.python.antlr.ast.SetComp;
import org.python.antlr.ast.Tuple;
import org.python.antlr.ast.alias;
import org.python.antlr.ast.arguments;
import org.python.antlr.ast.comprehension;
import org.python.antlr.ast.expr_contextType;
import org.python.antlr.base.expr;

/**
 * Builds the scope tree of a module with Python 2 rules.
 *
 * <p>Each scope is bound in two passes: first every binding in the scope is collected, then every
 * read is resolved, so a name bound anywhere in a scope counts. Nested scopes run after their
 * parent has finished, so a function body sees the whole module (late binding).
 */
public final class Binder {
    private final ParsedModule pm;
    private final Positions positions;
    private final Set<Integer> repaired;
    private final Scope module;
    private final Deque<Work> queue = new ArrayDeque<Work>();

    private Binder(ParsedModule pm, Scope module) {
        this.pm = pm;
        this.positions = pm.positions;
        this.repaired = pm.repairedLines;
        this.module = module;
    }

    /** Never throws; on a failure inside the analysis the scopes built so far are returned. */
    public static Scope bind(ParsedModule m, Set<String> hostGlobals) {
        Range all = m.positions.all();
        Scope builtins = new Scope(ScopeKind.MODULE, null, all);
        for (String n : Builtins.NAMES) builtins.declare(n, SymbolKind.BUILTIN);
        Scope host = new Scope(ScopeKind.MODULE, builtins, all);
        for (String n : hostGlobals) host.declare(n, SymbolKind.HOST);
        Scope module = new Scope(ScopeKind.MODULE, host, all);

        Binder b = new Binder(m, module);
        List<PythonTree> roots = new ArrayList<PythonTree>();
        if (m.ast instanceof Module) roots.addAll(((Module) m.ast).getInternalBody());
        b.queue.add(new Work(module, roots, null, null));
        while (!b.queue.isEmpty()) {
            try {
                b.process(b.queue.poll());
            } catch (Exception e) {
                // keep what was bound; a half-typed file must still give an answer
            } catch (StackOverflowError e) {
                // very deeply nested input
            }
        }
        return module;
    }

    private static final class Work {
        final Scope scope;
        final List<PythonTree> roots;
        final arguments args;
        final PythonTree owner;

        Work(Scope scope, List<PythonTree> roots, arguments args, PythonTree owner) {
            this.scope = scope;
            this.roots = roots;
            this.args = args;
            this.owner = owner;
        }
    }

    private void process(Work w) throws Exception {
        Walker collect = new Walker(w.scope, true);
        if (w.args != null) collect.defineParams(w.args, w.owner);
        collect.visitAll(w.roots);
        if (w.scope == module) declareGlobals();
        new Walker(w.scope, false).visitAll(w.roots);
    }

    /** Names declared {@code global} anywhere exist at module level before any read is resolved. */
    private void declareGlobals() throws Exception {
        new Visitor() {
            @Override
            public Object visitGlobal(Global g) throws Exception {
                for (String n : g.getInternalNames()) module.declare(n, SymbolKind.GLOBAL);
                return null;
            }
        }.visit(pm.ast);
    }

    private Range range(PythonTree node) {
        return positions.range(node);
    }

    private final class Walker extends Visitor {
        private final Scope scope;
        private final boolean collect;
        private int unpacking;

        Walker(Scope scope, boolean collect) {
            this.scope = scope;
            this.collect = collect;
        }

        void visitAll(List<? extends PythonTree> nodes) throws Exception {
            if (nodes == null) return;
            for (PythonTree n : nodes) {
                if (n != null) visit(n);
            }
        }

        private void define(String name, SymbolKind kind, Range at) {
            Symbol s = scope.globalNames.contains(name) && scope != module
                    ? module.declare(name, SymbolKind.GLOBAL)
                    : scope.declare(name, kind);
            s.definitions.add(at);
            if (unpacking > 0) s.unpacked = true;
        }

        private void use(String name, Range at) {
            if (repaired.contains(at.startLine)) return; // placeholder code the repair made up
            Symbol s = scope.globalNames.contains(name) && scope != module
                    ? module.resolve(name)
                    : scope.resolve(name);
            if (s == null && scope.kind == ScopeKind.CLASS && "__module__".equals(name)) return; // set by the class statement
            if (s != null) s.uses.add(at);
            else scope.unresolved().add(new Scope.Unresolved(name, at));
        }

        void defineParams(arguments a, PythonTree owner) {
            if (a.getInternalArgs() != null) {
                for (expr e : a.getInternalArgs()) defineParamNames(e);
            }
            extra(a.getInternalVarargName(), a.getInternalVararg(), owner);
            extra(a.getInternalKwargName(), a.getInternalKwarg(), owner);
        }

        private void extra(Name node, String name, PythonTree owner) {
            if (node != null) define(node.getInternalId(), SymbolKind.PARAMETER, range(node));
            else if (name != null) define(name, SymbolKind.PARAMETER, range(owner));
        }

        private void defineParamNames(PythonTree e) {
            if (e instanceof Name) {
                define(((Name) e).getInternalId(), SymbolKind.PARAMETER, range(e));
            } else if (e instanceof Tuple) { // Python 2 tuple parameters: def f((a, b))
                for (expr x : ((Tuple) e).getInternalElts()) defineParamNames(x);
            }
        }

        private Scope child(ScopeKind kind, PythonTree node, List<PythonTree> roots, arguments args) {
            Scope c = new Scope(kind, scope, range(node));
            queue.add(new Work(c, roots, args, node));
            return c;
        }

        @Override
        public Object visitName(Name n) {
            String id = n.getInternalId();
            if (id == null) return null;
            expr_contextType c = n.getInternalCtx();
            boolean store = c == expr_contextType.Store || c == expr_contextType.AugStore;
            if (collect) {
                if (store) define(id, SymbolKind.VARIABLE, range(n));
                else if (c == expr_contextType.Param) define(id, SymbolKind.PARAMETER, range(n));
            } else if (!store && c != expr_contextType.Param) {
                use(id, range(n));
            }
            return null;
        }

        @Override
        public Object visitAugAssign(AugAssign n) throws Exception {
            expr t = n.getInternalTarget();
            if (t instanceof Name) { // x += 1 both reads and binds x
                Name x = (Name) t;
                if (collect) define(x.getInternalId(), SymbolKind.VARIABLE, range(x));
                else use(x.getInternalId(), range(x));
            } else if (t != null) {
                visit(t);
            }
            if (n.getInternalValue() != null) visit(n.getInternalValue());
            return null;
        }

        @Override
        public Object visitTuple(Tuple n) throws Exception {
            return unpack(n, n.getInternalCtx());
        }

        @Override
        public Object visitList(org.python.antlr.ast.List n) throws Exception {
            return unpack(n, n.getInternalCtx());
        }

        private Object unpack(PythonTree n, expr_contextType ctx) throws Exception {
            boolean store = ctx == expr_contextType.Store;
            if (store) unpacking++;
            try {
                traverse(n);
            } finally {
                if (store) unpacking--;
            }
            return null;
        }

        @Override
        public Object visitFunctionDef(FunctionDef f) throws Exception {
            visitAll(f.getInternalDecorator_list());
            arguments a = f.getInternalArgs();
            if (a != null) visitAll(a.getInternalDefaults());
            Name nameNode = f.getInternalNameNode();
            Range nameAt = nameNode != null ? positions.range(nameNode)
                    : positions.rangeOfName(f, f.getInternalName());
            if (collect) {
                define(f.getInternalName(), SymbolKind.FUNCTION, nameAt);
            } else {
                Scope c = child(ScopeKind.FUNCTION, f, new ArrayList<PythonTree>(f.getInternalBody()), a);
                // the repair rewrote this header, so the parameter list is unknown
                if (repaired.contains(nameAt.startLine)) c.markStarImportOrExec();
            }
            return null;
        }

        @Override
        public Object visitLambda(Lambda l) throws Exception {
            arguments a = l.getInternalArgs();
            if (a != null) visitAll(a.getInternalDefaults());
            if (!collect) {
                child(ScopeKind.LAMBDA, l, new ArrayList<PythonTree>(Arrays.asList(l.getInternalBody())), a);
            }
            return null;
        }

        @Override
        public Object visitClassDef(ClassDef c) throws Exception {
            visitAll(c.getInternalDecorator_list());
            visitAll(c.getInternalBases());
            if (collect) {
                Name nameNode = c.getInternalNameNode();
                Range at = nameNode != null ? positions.range(nameNode)
                        : positions.rangeOfName(c, c.getInternalName());
                define(c.getInternalName(), SymbolKind.CLASS, at);
            } else {
                child(ScopeKind.CLASS, c, new ArrayList<PythonTree>(c.getInternalBody()), null);
            }
            return null;
        }

        @Override
        public Object visitGeneratorExp(GeneratorExp g) throws Exception {
            return generator(g, g.getInternalGenerators(), g.getInternalElt());
        }

        @Override
        public Object visitSetComp(SetComp g) throws Exception {
            return generator(g, g.getInternalGenerators(), g.getInternalElt());
        }

        @Override
        public Object visitDictComp(DictComp g) throws Exception {
            return generator(g, g.getInternalGenerators(), g.getInternalKey(), g.getInternalValue());
        }

        /** Own scope in Python 2; only the first iterable is evaluated in the enclosing scope. */
        private Object generator(PythonTree node, List<comprehension> gens, PythonTree... elts) throws Exception {
            if (gens == null || gens.isEmpty()) return null;
            if (gens.get(0).getInternalIter() != null) visit(gens.get(0).getInternalIter());
            if (collect) return null;
            List<PythonTree> roots = new ArrayList<PythonTree>();
            for (int i = 0; i < gens.size(); i++) {
                comprehension c = gens.get(i);
                roots.add(c.getInternalTarget());
                if (i > 0) roots.add(c.getInternalIter());
                if (c.getInternalIfs() != null) roots.addAll(c.getInternalIfs());
            }
            roots.addAll(Arrays.asList(elts));
            child(ScopeKind.GENERATOR, node, roots, null);
            return null;
        }

        @Override
        public Object visitImport(Import n) {
            if (!collect) return null;
            for (alias a : n.getInternalNames()) {
                String name = a.getInternalAsname();
                if (name != null) {
                    Name node = a.getInternalAsnameNode();
                    define(name, SymbolKind.IMPORT, range(node != null ? node : a));
                } else {
                    String full = a.getInternalName();
                    int dot = full.indexOf('.');
                    List<Name> parts = a.getInternalNameNodes();
                    Name head = parts != null && !parts.isEmpty() ? parts.get(0) : null;
                    define(dot < 0 ? full : full.substring(0, dot), SymbolKind.IMPORT, range(head != null ? head : a));
                }
            }
            return null;
        }

        @Override
        public Object visitImportFrom(ImportFrom n) {
            if (!collect || "__future__".equals(n.getInternalModule())) return null;
            for (alias a : n.getInternalNames()) {
                String name = a.getInternalName();
                if ("*".equals(name)) {
                    scope.markStarImportOrExec();
                    continue;
                }
                Name node = a.getInternalAsname() != null ? a.getInternalAsnameNode() : null;
                if (node == null && a.getInternalNameNodes() != null && !a.getInternalNameNodes().isEmpty()) {
                    node = a.getInternalNameNodes().get(0);
                }
                String bound = a.getInternalAsname() != null ? a.getInternalAsname() : name;
                define(bound, SymbolKind.IMPORT, range(node != null ? node : a));
            }
            return null;
        }

        @Override
        public Object visitGlobal(Global g) {
            if (collect && scope != module) scope.globalNames.addAll(g.getInternalNames());
            return null;
        }

        @Override
        public Object visitExec(Exec e) throws Exception {
            if (collect) scope.markStarImportOrExec();
            traverse(e);
            return null;
        }
    }
}
