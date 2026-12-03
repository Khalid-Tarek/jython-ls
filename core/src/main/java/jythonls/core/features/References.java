package jythonls.core.features;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import jythonls.core.Analysis;
import jythonls.core.Range;
import jythonls.core.java.JavaClassInfo;
import jythonls.core.java.JavaMember;
import jythonls.core.model.Scope;
import jythonls.core.model.Symbol;
import jythonls.core.model.SymbolKind;
import jythonls.core.parse.Positions;
import jythonls.core.types.TypeKind;
import jythonls.core.types.TypeRef;
import org.python.antlr.PythonTree;
import org.python.antlr.Visitor;
import org.python.antlr.ast.Assign;
import org.python.antlr.ast.Attribute;
import org.python.antlr.ast.Call;
import org.python.antlr.ast.ClassDef;
import org.python.antlr.ast.FunctionDef;
import org.python.antlr.ast.Global;
import org.python.antlr.ast.Import;
import org.python.antlr.ast.ImportFrom;
import org.python.antlr.ast.Name;
import org.python.antlr.ast.alias;
import org.python.antlr.ast.expr_contextType;
import org.python.antlr.base.expr;
import org.python.antlr.base.stmt;

/**
 * Every occurrence of the symbol under the cursor in this document. A Python name is its binder
 * {@link Symbol} (so a local and a module name never mix); {@code x.member} is a Java member or an
 * attribute of a class defined in the file. ponytail: attributes are matched on the exact class only,
 * not through base classes or subclasses of classes in the file.
 */
public final class References {
    private References() {}

    /** What the cursor is on. */
    static final class Target {
        enum Kind { SYMBOL, PY_ATTR, JAVA }

        Kind kind;
        String word;
        Range at;
        Symbol symbol;
        String javaOwner;
        List<Highlight> hits = new ArrayList<Highlight>();
        /** Whether a rename may touch it; otherwise {@code why} says what it is. */
        boolean renameable = true;
        String why;
    }

    /** Never throws; empty when the cursor is not on a symbol. */
    public static List<Location> find(Analysis a, int line, int col, boolean includeDeclaration) {
        List<Location> out = new ArrayList<Location>();
        for (Highlight h : highlights(a, line, col)) {
            if (includeDeclaration || !h.declaration) out.add(new Location(a.parsed().uri, h.range));
        }
        return out;
    }

    public static List<Highlight> highlight(Analysis a, int line, int col) { return highlights(a, line, col); }

    static List<Highlight> highlights(Analysis a, int line, int col) {
        Target t = target(a, line, col);
        return t == null ? Collections.<Highlight>emptyList() : t.hits;
    }

    /** Null when nothing referable is under the cursor or on any failure. */
    static Target target(Analysis a, int line, int col) {
        try {
            return compute(a, line, col);
        } catch (RuntimeException | StackOverflowError | LinkageError e) {
            return null;
        }
    }

    private static Target compute(Analysis a, int line, int col) {
        String[] lines = a.parsed().text.replace("\r\n", "\n").replace('\r', '\n').split("\n", -1);
        if (line < 0 || line >= lines.length) return null;
        String text = lines[line];
        col = Math.max(0, Math.min(col, text.length()));
        int start = col, end = col;
        while (start > 0 && Hovers.isIdent(text.charAt(start - 1))) start--;
        while (end < text.length() && Hovers.isIdent(text.charAt(end))) end++;
        if (start == end) return null;
        String word = text.substring(start, end);
        if (Character.isDigit(word.charAt(0)) || Hovers.KEYWORDS.contains(word) || Hovers.inStringOrComment(text, start)) {
            return null;
        }
        Range at = new Range(line, start, line, end);
        if (a.parsed().repairedLines.contains(line)) return null; // the placeholder code there is not the user's text

        List<AttrNode> attrs = attributes(a);
        if (start > 0 && text.charAt(start - 1) == '.') {
            AttrNode n = null;
            for (AttrNode x : attrs) if (x.name.equals(at)) n = x;
            return n == null ? null : attribute(a, attrs, n, at);
        }
        Symbol sym = symbolAt(a, at, word);
        if (sym == null) return null;
        if (sym.scope.kind == jythonls.core.model.ScopeKind.CLASS) {
            ClassDef c = classOf(a, sym.scope);
            if (c != null) {
                Target t = new Target();
                t.kind = Target.Kind.PY_ATTR;
                t.word = word;
                t.at = at;
                t.symbol = sym;
                collectPyAttr(a, attrs, c.getInternalName(), word, t.hits);
                return t;
            }
        }
        Target t = new Target();
        t.kind = Target.Kind.SYMBOL;
        t.word = word;
        t.at = at;
        t.symbol = sym;
        if (sym.kind == SymbolKind.BUILTIN) {
            t.renameable = false;
            t.why = "it is a built-in";
        } else if (sym.kind == SymbolKind.HOST) {
            t.renameable = false;
            t.why = "it is a global provided by the host";
        } else if (sym.kind == SymbolKind.IMPORT && !allAliases(a, sym)) {
            t.renameable = false;
            t.why = "it names an imported Java class or module (rename the alias after 'as' instead)";
        }
        Map<Range, Highlight> hits = new LinkedHashMap<Range, Highlight>();
        for (Range r : sym.definitions) put(a, hits, r, word, true, true);
        for (Range r : sym.uses) put(a, hits, r, word, false, false);
        for (Range r : globalDeclarations(a, sym)) put(a, hits, r, word, true, true);
        t.hits.addAll(hits.values());
        sortByPosition(t.hits);
        return t;
    }

    private static void put(Analysis a, Map<Range, Highlight> hits, Range r, String word, boolean write, boolean decl) {
        if (r.startLine != r.endLine || r.endCol - r.startCol != word.length()) return; // not the bare name (*args fallback)
        if (a.parsed().repairedLines.contains(r.startLine)) return;
        Highlight prev = hits.get(r);
        // `x += 1` is both a binding and a read: it stays a write, and since it is read it is not a pure declaration
        hits.put(r, prev == null ? new Highlight(r, write, decl) : new Highlight(r, write || prev.write, decl && prev.declaration));
    }

    // ---- symbols ------------------------------------------------------------------------

    private static Symbol symbolAt(Analysis a, Range at, String word) {
        Scope root = a.moduleScope();
        while (root.parent != null) root = root.parent; // builtins and host globals are enclosing scopes
        Symbol hit = scan(root, at);
        if (hit != null) return hit;
        for (Global g : globals(a)) {
            for (String n : g.getInternalNames()) {
                if (n.equals(word) && a.parsed().positions.rangeOfName(g, n).equals(at)) {
                    return a.moduleScope().symbols().get(word);
                }
            }
        }
        return null;
    }

    private static Symbol scan(Scope s, Range at) {
        for (Symbol sym : s.symbols().values()) {
            if (sym.definitions.contains(at) || sym.uses.contains(at)) return sym;
        }
        for (Scope c : s.children()) {
            Symbol found = scan(c, at);
            if (found != null) return found;
        }
        return null;
    }

    /** The {@code global x} statements' names that belong to this module-level symbol. */
    private static List<Range> globalDeclarations(Analysis a, Symbol sym) {
        List<Range> out = new ArrayList<Range>();
        if (sym.scope != a.moduleScope()) return out;
        for (Global g : globals(a)) {
            if (g.getInternalNames().contains(sym.name)) out.add(a.parsed().positions.rangeOfName(g, sym.name));
        }
        return out;
    }

    private static List<Global> globals(Analysis a) {
        final List<Global> out = new ArrayList<Global>();
        try {
            new Visitor() {
                @Override
                public Object visitGlobal(Global g) {
                    out.add(g);
                    return null;
                }
            }.visit((PythonTree) a.parsed().ast);
        } catch (Exception e) {
            // keep what was found
        }
        return out;
    }

    /** True when every binding of this import symbol is the {@code as} name of an import. */
    private static boolean allAliases(Analysis a, Symbol sym) {
        final List<Range> aliases = new ArrayList<Range>();
        final Positions pos = a.parsed().positions;
        try {
            new Visitor() {
                @Override
                public Object visitImport(Import n) {
                    for (alias al : n.getInternalNames()) {
                        if (al.getInternalAsnameNode() != null) aliases.add(pos.range(al.getInternalAsnameNode()));
                    }
                    return null;
                }

                @Override
                public Object visitImportFrom(ImportFrom n) {
                    for (alias al : n.getInternalNames()) {
                        if (al.getInternalAsnameNode() != null) aliases.add(pos.range(al.getInternalAsnameNode()));
                    }
                    return null;
                }
            }.visit((PythonTree) a.parsed().ast);
        } catch (Exception e) {
            return false;
        }
        for (Range r : sym.definitions) if (!aliases.contains(r)) return false;
        return !sym.definitions.isEmpty();
    }

    private static ClassDef classOf(Analysis a, Scope classScope) {
        final Positions pos = a.parsed().positions;
        final Range want = classScope.range;
        final ClassDef[] found = new ClassDef[1];
        try {
            new Visitor() {
                @Override
                public Object visitClassDef(ClassDef c) throws Exception {
                    if (found[0] == null && pos.range(c).equals(want)) found[0] = c;
                    traverse(c);
                    return null;
                }
            }.visit((PythonTree) a.parsed().ast);
        } catch (Exception e) {
            return null;
        }
        return found[0];
    }

    // ---- attributes ---------------------------------------------------------------------

    /** An {@code x.name} expression: where the name is, and what x is. */
    static final class AttrNode {
        final Attribute node;
        final String attr;
        final Range name;
        final boolean store;
        final int valueEndLine, valueEndCol;
        TypeRef recv;

        AttrNode(Attribute node, Range name, boolean store, int valueEndLine, int valueEndCol) {
            this.node = node;
            this.attr = node.getInternalAttr();
            this.name = name;
            this.store = store;
            this.valueEndLine = valueEndLine;
            this.valueEndCol = valueEndCol;
        }
    }

    static List<AttrNode> attributes(final Analysis a) {
        final List<AttrNode> out = new ArrayList<AttrNode>();
        final Positions pos = a.parsed().positions;
        final String[] lines = a.parsed().text.replace("\r\n", "\n").replace('\r', '\n').split("\n", -1);
        try {
            new Visitor() {
                @Override
                public Object visitAttribute(Attribute at) throws Exception {
                    String name = at.getInternalAttr();
                    Range r = pos.range(at);
                    Range v = pos.range(at.getInternalValue());
                    if (name != null && r.startLine == r.endLine && r.endCol - name.length() >= 0
                            && !a.parsed().repairedLines.contains(r.endLine)) {
                        Range n = new Range(r.endLine, r.endCol - name.length(), r.endLine, r.endCol);
                        String line = lines[n.startLine];
                        if (line.startsWith(name, n.startCol)) {
                            expr_contextType c = at.getInternalCtx();
                            out.add(new AttrNode(at, n, c == expr_contextType.Store || c == expr_contextType.AugStore,
                                    v.endLine, v.endCol));
                        }
                    }
                    traverse(at);
                    return null;
                }
            }.visit((PythonTree) a.parsed().ast);
        } catch (Exception e) {
            // keep what was found
        }
        return out;
    }

    static TypeRef receiver(Analysis a, AttrNode n) {
        if (n.recv != null) return n.recv;
        TypeRef t = a.typeAt(n.valueEndLine, n.valueEndCol);
        if (t.kind == TypeKind.UNKNOWN) {
            expr v = n.node.getInternalValue();
            if (v instanceof Name) {
                String cls = Definitions.enclosingClassOfSelf(a, ((Name) v).getInternalId(), n.name.startLine);
                if (cls != null) t = TypeRef.pyInstance(cls);
            } else if (v instanceof Call && ((Call) v).getInternalFunc() instanceof Name) {
                String id = ((Name) ((Call) v).getInternalFunc()).getInternalId();
                if (Definitions.findClass(a.parsed().ast, id) != null) t = TypeRef.pyInstance(id);
            }
        }
        n.recv = t;
        return t;
    }

    private static Target attribute(Analysis a, List<AttrNode> all, AttrNode n, Range at) {
        TypeRef recv = receiver(a, n);
        Target t = new Target();
        t.word = n.attr;
        t.at = at;
        switch (recv.kind) {
            case JAVA_INSTANCE:
            case JAVA_CLASS: {
                JavaMember m = javaMember(a, recv, n.attr);
                if (m == null) return null;
                t.kind = Target.Kind.JAVA;
                t.javaOwner = m.declaringClass;
                t.renameable = false;
                t.why = "it is a Java member";
                for (AttrNode x : all) {
                    if (!x.attr.equals(n.attr)) continue;
                    TypeRef r = receiver(a, x);
                    if (r.kind != TypeKind.JAVA_INSTANCE && r.kind != TypeKind.JAVA_CLASS) continue;
                    JavaMember xm = javaMember(a, r, x.attr);
                    if (xm != null && related(a, xm.declaringClass, m.declaringClass)) {
                        t.hits.add(new Highlight(x.name, x.store, false));
                    }
                }
                sortByPosition(t.hits);
                return t;
            }
            case PY_INSTANCE:
            case PY_CLASS: {
                if (recv.name.startsWith("builtins.") || Definitions.findClass(a.parsed().ast, recv.name) == null) return null;
                t.kind = Target.Kind.PY_ATTR;
                collectPyAttr(a, all, recv.name, n.attr, t.hits);
                return t;
            }
            default:
                return null;
        }
    }

    private static JavaMember javaMember(Analysis a, TypeRef recv, String name) {
        JavaClassInfo ci = a.engine().classes().classInfo(recv.name);
        if (ci == null) return null;
        boolean statics = recv.kind == TypeKind.JAVA_CLASS;
        List<JavaMember> ms = ci.named(name, statics);
        if (ms.isEmpty()) ms = ci.named(name, !statics);
        return ms.isEmpty() ? null : ms.get(0);
    }

    /** Same declaring class, or one extends the other (an override). */
    private static boolean related(Analysis a, String x, String y) {
        if (x.equals(y)) return true;
        JavaClassInfo cx = a.engine().classes().classInfo(x), cy = a.engine().classes().classInfo(y);
        return cx != null && cy != null && (cx.isAssignableTo(cy) || cy.isAssignableTo(cx));
    }

    /** Bindings in the class body plus every {@code x.name} whose x is an instance (or the class) of it. */
    private static void collectPyAttr(Analysis a, List<AttrNode> all, String cls, String name, List<Highlight> out) {
        Map<Range, Highlight> hits = new LinkedHashMap<Range, Highlight>();
        ClassDef c = Definitions.findClass(a.parsed().ast, cls);
        Positions pos = a.parsed().positions;
        if (c != null) {
            for (stmt s : c.getInternalBody()) {
                if (s instanceof FunctionDef && name.equals(((FunctionDef) s).getInternalName())) {
                    FunctionDef f = (FunctionDef) s;
                    put(a, hits, f.getInternalNameNode() != null ? pos.range(f.getInternalNameNode()) : pos.rangeOfName(f, name),
                            name, true, true);
                } else if (s instanceof Assign) {
                    for (expr t : ((Assign) s).getInternalTargets()) {
                        if (t instanceof Name && name.equals(((Name) t).getInternalId())) put(a, hits, pos.range(t), name, true, true);
                    }
                }
            }
        }
        for (AttrNode x : all) {
            if (!x.attr.equals(name)) continue;
            TypeRef r = receiver(a, x);
            if ((r.kind == TypeKind.PY_INSTANCE || r.kind == TypeKind.PY_CLASS) && cls.equals(r.name)) {
                put(a, hits, x.name, name, x.store, false);
            }
        }
        out.addAll(hits.values());
        sortByPosition(out);
    }

    private static void sortByPosition(List<Highlight> hits) {
        Collections.sort(hits, new java.util.Comparator<Highlight>() {
            @Override
            public int compare(Highlight x, Highlight y) {
                return x.range.startLine != y.range.startLine ? x.range.startLine - y.range.startLine
                        : x.range.startCol - y.range.startCol;
            }
        });
    }
}
