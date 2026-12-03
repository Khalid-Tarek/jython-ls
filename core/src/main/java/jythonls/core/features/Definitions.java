package jythonls.core.features;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import jythonls.core.Analysis;
import jythonls.core.Engine;
import jythonls.core.Range;
import jythonls.core.java.JavaClassInfo;
import jythonls.core.java.JavaMember;
import jythonls.core.model.Binder;
import jythonls.core.model.Scope;
import jythonls.core.model.Symbol;
import jythonls.core.model.SymbolKind;
import jythonls.core.parse.ParsedModule;
import jythonls.core.parse.Parser;
import jythonls.core.parse.Positions;
import jythonls.core.types.TypeKind;
import jythonls.core.types.TypeRef;
import org.python.antlr.PythonTree;
import org.python.antlr.Visitor;
import org.python.antlr.ast.Assign;
import org.python.antlr.ast.Attribute;
import org.python.antlr.ast.ClassDef;
import org.python.antlr.ast.FunctionDef;
import org.python.antlr.ast.Import;
import org.python.antlr.ast.ImportFrom;
import org.python.antlr.ast.Name;
import org.python.antlr.ast.alias;
import org.python.antlr.ast.expr_contextType;
import org.python.antlr.base.expr;
import org.python.antlr.base.stmt;

/** Go to definition. */
public final class Definitions {
    private Definitions() {}

    /** Empty when there is nothing to go to; never throws. */
    public static List<Location> find(Analysis a, int line, int col) {
        try {
            List<Location> out = new ArrayList<Location>();
            compute(a, line, col, out);
            return out;
        } catch (RuntimeException | StackOverflowError | LinkageError e) {
            return Collections.emptyList();
        }
    }

    private static void compute(Analysis a, int line, int col, List<Location> out) {
        String[] lines = a.parsed().text.replace("\r\n", "\n").replace('\r', '\n').split("\n", -1);
        if (line < 0 || line >= lines.length) return;
        String text = lines[line];
        col = Math.max(0, Math.min(col, text.length()));
        int start = col, end = col;
        while (start > 0 && Hovers.isIdent(text.charAt(start - 1))) start--;
        while (end < text.length() && Hovers.isIdent(text.charAt(end))) end++;
        if (start == end) return;
        String word = text.substring(start, end);
        if (Character.isDigit(word.charAt(0)) || Hovers.KEYWORDS.contains(word) || Hovers.inStringOrComment(text, start)) {
            return;
        }
        String imported = importTarget(a, line, start);
        if (imported != null) {
            locateDotted(a, imported, out);
            return;
        }
        if (start > 0 && text.charAt(start - 1) == '.') {
            TypeRef recv = a.typeAt(line, start - 1);
            if (recv.kind == TypeKind.UNKNOWN) recv = receiverClass(a, text, start - 1, line);
            attribute(a, recv, word, Hovers.argCount(text, end), out);
            return;
        }
        Symbol sym = symbolAt(a.moduleScope(), word, line, start, end);
        if (sym == null) sym = innermost(a.moduleScope(), line, col).resolve(word);
        if (sym == null || sym.kind == SymbolKind.BUILTIN || sym.kind == SymbolKind.HOST || sym.definitions.isEmpty()) return;
        out.add(new Location(a.parsed().uri, sym.definitions.get(0)));
    }

    // ---- bare names ---------------------------------------------------------------------

    /** The symbol that has a binding exactly on this word. */
    private static Symbol symbolAt(Scope s, String word, int line, int start, int end) {
        Symbol own = s.symbols().get(word);
        if (own != null) {
            for (Range r : own.definitions) {
                if (r.startLine == line && r.endLine == line && r.startCol == start && r.endCol == end) return own;
            }
        }
        for (Scope c : s.children()) {
            Symbol found = symbolAt(c, word, line, start, end);
            if (found != null) return found;
        }
        return null;
    }

    private static Scope innermost(Scope s, int line, int col) {
        for (Scope c : s.children()) {
            if (contains(c.range, line, col)) return innermost(c, line, col);
        }
        return s;
    }

    private static boolean contains(Range r, int line, int col) {
        if (line < r.startLine || line > r.endLine) return false;
        if (line == r.startLine && col < r.startCol) return false;
        return !(line == r.endLine && col > r.endCol);
    }

    // ---- imports ------------------------------------------------------------------------

    /** Dotted name the import-statement identifier at this position refers to, or null when it is not in an import. */
    private static String importTarget(Analysis a, final int line, final int col) {
        final String[] found = new String[1];
        final Positions pos = a.parsed().positions;
        try {
            new Visitor() {
                @Override
                public Object visitImport(Import n) {
                    for (alias al : n.getInternalNames()) {
                        List<Name> parts = al.getInternalNameNodes();
                        if (parts == null) continue;
                        StringBuilder dotted = new StringBuilder();
                        for (Name p : parts) {
                            dotted.append(dotted.length() > 0 ? "." : "").append(p.getInternalId());
                            if (hit(pos.range(p))) found[0] = dotted.toString();
                        }
                        Name as = al.getInternalAsnameNode();
                        if (as != null && hit(pos.range(as))) found[0] = al.getInternalName();
                    }
                    return null;
                }

                @Override
                public Object visitImportFrom(ImportFrom n) {
                    String module = n.getInternalModule();
                    if (module == null || n.getInternalLevel() > 0) return null;
                    for (alias al : n.getInternalNames()) {
                        List<Name> parts = al.getInternalNameNodes();
                        Name as = al.getInternalAsnameNode();
                        boolean on = as != null && hit(pos.range(as));
                        if (parts != null) for (Name p : parts) on |= hit(pos.range(p));
                        if (on && !"*".equals(al.getInternalName())) found[0] = module + "." + al.getInternalName();
                    }
                    // the module part: nodes of its segments are not kept, so use the text before the cursor
                    return null;
                }

                private boolean hit(Range r) {
                    return r.startLine == line && r.endLine == line && r.startCol <= col && col <= r.endCol;
                }
            }.visit((PythonTree) a.parsed().ast);
        } catch (Exception e) {
            return null;
        }
        return found[0];
    }

    /** A dotted name that is a Java class, a Lib module or a member of one. */
    private static void locateDotted(Analysis a, String dotted, List<Location> out) {
        Engine e = a.engine();
        JavaClassInfo ci = e.classes().classInfo(dotted);
        if (ci != null) {
            javaClass(e, ci.fqn, out);
            return;
        }
        String modUri = VirtualDocs.libUri(e.modules(), dotted);
        if (modUri != null) {
            out.add(new Location(modUri, new Range(0, 0, 0, 0)));
            return;
        }
        int dot = dotted.lastIndexOf('.');
        if (dot > 0) libMember(e, dotted.substring(0, dot), dotted.substring(dot + 1), out);
    }

    private static void libMember(Engine e, String module, String name, List<Location> out) {
        String uri = VirtualDocs.libUri(e.modules(), module);
        String text = uri == null ? null : e.virtualDocument(uri);
        if (text == null) return;
        ParsedModule pm = Parser.parse(uri, text);
        Symbol s = Binder.bind(pm, Collections.<String>emptySet()).symbols().get(name);
        if (s != null && !s.definitions.isEmpty()) out.add(new Location(uri, s.definitions.get(0)));
    }

    private static void javaClass(Engine e, String fqn, List<Location> out) {
        Range r = VirtualDocs.memberRange(e, fqn, null, -1);
        out.add(new Location(VirtualDocs.javaUri(fqn), r != null ? r : new Range(0, 0, 0, 0)));
    }

    // ---- attributes ---------------------------------------------------------------------

    /**
     * Receivers the evaluator leaves untyped: {@code self} inside a method, {@code Cls(...)} of a class defined in this
     * file, a name bound to such an instance. Returns an instance of that class, else UNKNOWN.
     */
    private static TypeRef receiverClass(Analysis a, String text, int dot, int line) {
        int end = dot;
        if (end > 0 && text.charAt(end - 1) == ')') {
            int depth = 0, i = end - 1;
            for (; i >= 0; i--) {
                char c = text.charAt(i);
                if (c == ')') depth++;
                else if (c == '(' && --depth == 0) break;
            }
            end = i;
        }
        int st = end;
        while (st > 0 && Hovers.isIdent(text.charAt(st - 1))) st--;
        if (st == end || end > dot) return TypeRef.unknown();
        String id = text.substring(st, end);
        if (end != dot) { // Name(...): an instance when Name is a class of this file
            return findClass(a.parsed().ast, id) != null ? TypeRef.pyInstance(id) : TypeRef.unknown();
        }
        String cls = enclosingClassOfSelf(a, id, line);
        return cls != null ? TypeRef.pyInstance(cls) : TypeRef.unknown();
    }

    /** The class whose method on this line has {@code id} as its first parameter, or null. */
    static String enclosingClassOfSelf(Analysis a, final String id, final int line) {
        final Positions pos = a.parsed().positions;
        final String[] found = new String[1];
        try {
            new Visitor() {
                @Override
                public Object visitClassDef(ClassDef c) throws Exception {
                    for (stmt s : c.getInternalBody()) {
                        if (!(s instanceof FunctionDef)) continue;
                        FunctionDef f = (FunctionDef) s;
                        Range r = pos.range(f);
                        List<expr> args = f.getInternalArgs() == null ? null : f.getInternalArgs().getInternalArgs();
                        if (r.startLine <= line && line <= r.endLine && args != null && !args.isEmpty()
                                && args.get(0) instanceof Name && id.equals(((Name) args.get(0)).getInternalId())) {
                            found[0] = c.getInternalName();
                        }
                    }
                    traverse(c);
                    return null;
                }
            }.visit((PythonTree) a.parsed().ast);
        } catch (Exception e) {
            return null;
        }
        return found[0];
    }

    private static void attribute(Analysis a, TypeRef recv, String word, int call, List<Location> out) {
        Engine e = a.engine();
        switch (recv.kind) {
            case JAVA_PACKAGE:
            case PY_MODULE:
                locateDotted(a, recv.name + "." + word, out);
                return;
            case JAVA_INSTANCE:
            case JAVA_CLASS: {
                JavaClassInfo ci = e.classes().classInfo(recv.name);
                if (ci == null) return;
                boolean statics = recv.kind == TypeKind.JAVA_CLASS;
                List<JavaMember> ms = ci.named(word, statics);
                if (ms.isEmpty()) ms = ci.named(word, !statics);
                if (ms.isEmpty()) return;
                JavaMember m = ms.get(0);
                for (JavaMember c : ms) {
                    if (call >= 0 && c.paramTypes.size() == call) {
                        m = c;
                        break;
                    }
                }
                javaMember(e, m, call, out);
                return;
            }
            case PY_INSTANCE:
            case PY_CLASS: {
                if (recv.name.startsWith("builtins.")) return;
                Range r = pythonAttribute(a, recv.name, word, 0);
                if (r != null) out.add(new Location(a.parsed().uri, r));
                return;
            }
            default:
        }
    }

    private static void javaMember(Engine e, JavaMember m, int call, List<Location> out) {
        String owner = m.declaringClass;
        Range r;
        if (m.kind == JavaMember.Kind.INNER_CLASS) {
            javaClass(e, m.type.name, out);
            return;
        } else if (m.kind == JavaMember.Kind.BEAN_PROPERTY) {
            String cap = Character.toUpperCase(m.name.charAt(0)) + m.name.substring(1);
            r = null;
            for (String n : new String[] {"get" + cap, "is" + cap, "set" + cap}) {
                r = VirtualDocs.memberRange(e, owner, n, -1);
                if (r != null) break;
            }
        } else {
            r = VirtualDocs.memberRange(e, owner, m.kind == JavaMember.Kind.CONSTRUCTOR ? simple(owner) : m.name,
                    m.kind == JavaMember.Kind.FIELD ? -1 : m.paramTypes.size());
        }
        if (r == null) r = VirtualDocs.memberRange(e, owner, null, -1);
        if (r != null) out.add(new Location(VirtualDocs.javaUri(owner), r));
    }

    private static String simple(String fqn) {
        return fqn.substring(Math.max(fqn.lastIndexOf('.'), fqn.lastIndexOf('$')) + 1);
    }

    /**
     * Where attribute {@code name} of a Python class defined in this file is bound: a {@code def} or assignment in
     * the class body, else the first {@code self.name = ...} in its methods; base classes in the file are searched next.
     */
    static Range pythonAttribute(Analysis a, String className, final String name, int depth) {
        final Positions pos = a.parsed().positions;
        final ClassDef cls = findClass(a.parsed().ast, className);
        if (cls == null || depth > 5) return null;
        for (stmt s : cls.getInternalBody()) {
            if (s instanceof FunctionDef && name.equals(((FunctionDef) s).getInternalName())) {
                FunctionDef f = (FunctionDef) s;
                return f.getInternalNameNode() != null ? pos.range(f.getInternalNameNode()) : pos.rangeOfName(f, name);
            }
            if (s instanceof Assign) {
                for (expr t : ((Assign) s).getInternalTargets()) {
                    if (t instanceof Name && name.equals(((Name) t).getInternalId())) return pos.range(t);
                }
            }
        }
        final Range[] found = new Range[1];
        for (stmt s : cls.getInternalBody()) {
            if (!(s instanceof FunctionDef) || found[0] != null) continue;
            FunctionDef f = (FunctionDef) s;
            if (f.getInternalArgs() == null || f.getInternalArgs().getInternalArgs() == null
                    || f.getInternalArgs().getInternalArgs().isEmpty()
                    || !(f.getInternalArgs().getInternalArgs().get(0) instanceof Name)) {
                continue;
            }
            final String self = ((Name) f.getInternalArgs().getInternalArgs().get(0)).getInternalId();
            try {
                new Visitor() {
                    @Override
                    public Object visitAttribute(Attribute at) throws Exception {
                        if (found[0] == null && at.getInternalCtx() == expr_contextType.Store
                                && name.equals(at.getInternalAttr()) && at.getInternalValue() instanceof Name
                                && self.equals(((Name) at.getInternalValue()).getInternalId())) {
                            Range r = pos.range(at);
                            found[0] = new Range(r.endLine, r.endCol - name.length(), r.endLine, r.endCol);
                        }
                        traverse(at);
                        return null;
                    }
                }.visit(f);
            } catch (Exception e) {
                // keep what was found
            }
        }
        if (found[0] != null) return found[0];
        for (expr b : cls.getInternalBases()) {
            if (b instanceof Name) {
                Range r = pythonAttribute(a, ((Name) b).getInternalId(), name, depth + 1);
                if (r != null) return r;
            }
        }
        return null;
    }

    static ClassDef findClass(org.python.antlr.base.mod ast, final String name) {
        final ClassDef[] found = new ClassDef[1];
        try {
            new Visitor() {
                @Override
                public Object visitClassDef(ClassDef c) throws Exception {
                    if (found[0] == null && name.equals(c.getInternalName())) found[0] = c;
                    traverse(c);
                    return null;
                }
            }.visit((PythonTree) ast);
        } catch (Exception e) {
            return null;
        }
        return found[0];
    }
}
