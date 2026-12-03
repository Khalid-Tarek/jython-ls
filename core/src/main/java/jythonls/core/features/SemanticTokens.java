package jythonls.core.features;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import jythonls.core.Analysis;
import jythonls.core.Engine;
import jythonls.core.Range;
import jythonls.core.java.JavaClassInfo;
import jythonls.core.java.JavaMember;
import jythonls.core.model.Scope;
import jythonls.core.model.ScopeKind;
import jythonls.core.model.Symbol;
import jythonls.core.model.SymbolKind;
import jythonls.core.parse.Positions;
import jythonls.core.pylib.PyBuiltinTypes;
import jythonls.core.pylib.PyMember;
import jythonls.core.pylib.PyModuleInfo;
import jythonls.core.types.TypeKind;
import jythonls.core.types.TypeRef;
import org.python.antlr.PythonTree;
import org.python.antlr.Visitor;
import org.python.antlr.ast.ClassDef;
import org.python.antlr.ast.FunctionDef;
import org.python.antlr.ast.Import;
import org.python.antlr.ast.ImportFrom;
import org.python.antlr.ast.Name;
import org.python.antlr.ast.alias;
import org.python.antlr.base.stmt;

/** LSP semantic tokens: relative encoding, five ints per token. */
public final class SemanticTokens {
    public static final List<String> TOKEN_TYPES = Collections.unmodifiableList(Arrays.asList(
            "namespace", "class", "interface", "function", "method", "property", "variable", "parameter", "enumMember"));
    public static final List<String> TOKEN_MODIFIERS = Collections.unmodifiableList(Arrays.asList(
            "declaration", "readonly", "static", "defaultLibrary", "deprecated"));

    private static final int NAMESPACE = 0, CLASS = 1, INTERFACE = 2, FUNCTION = 3, METHOD = 4, PROPERTY = 5,
            VARIABLE = 6, PARAMETER = 7, ENUM_MEMBER = 8;
    private static final int DECLARATION = 1, READONLY = 2, STATIC = 4, DEFAULT_LIBRARY = 8, DEPRECATED = 16;
    private static final Set<String> BUILTIN_TYPES = new HashSet<String>(Arrays.asList("basestring", "bool", "buffer",
            "bytearray", "bytes", "classmethod", "complex", "dict", "enumerate", "file", "float", "frozenset", "int",
            "list", "long", "memoryview", "object", "property", "reversed", "set", "slice", "staticmethod", "str",
            "super", "tuple", "type", "unicode", "xrange"));

    private SemanticTokens() {}

    private static final class Token {
        final int line, col, len, type, mods;

        Token(int line, int col, int len, int type, int mods) {
            this.line = line;
            this.col = col;
            this.len = len;
            this.type = type;
            this.mods = mods;
        }
    }

    /** Never throws: on a failure the tokens found so far are returned. */
    public static int[] compute(Analysis a) {
        Map<Long, Token> found = new HashMap<Long, Token>();
        try {
            new Run(a, found).run();
        } catch (RuntimeException | StackOverflowError | LinkageError e) {
            // keep what was classified
        }
        List<Token> sorted = new ArrayList<Token>(found.values());
        Collections.sort(sorted, new Comparator<Token>() {
            @Override
            public int compare(Token x, Token y) { return x.line != y.line ? x.line - y.line : x.col - y.col; }
        });
        int[] out = new int[sorted.size() * 5];
        int prevLine = 0, prevCol = 0, i = 0;
        for (Token t : sorted) {
            out[i++] = t.line - prevLine;
            out[i++] = t.line == prevLine ? t.col - prevCol : t.col;
            out[i++] = t.len;
            out[i++] = t.type;
            out[i++] = t.mods;
            prevLine = t.line;
            prevCol = t.col;
        }
        return out;
    }

    /** {@code line:col len type [modifiers]}, 1-based, one token per line: what the CLI prints. */
    public static List<String> decode(int[] data) {
        List<String> out = new ArrayList<String>();
        int line = 0, col = 0;
        for (int i = 0; i + 4 < data.length; i += 5) {
            line += data[i];
            col = data[i] == 0 ? col + data[i + 1] : data[i + 1];
            StringBuilder mods = new StringBuilder();
            for (int m = 0; m < TOKEN_MODIFIERS.size(); m++) {
                if ((data[i + 4] & (1 << m)) != 0) mods.append(mods.length() > 0 ? "," : "").append(TOKEN_MODIFIERS.get(m));
            }
            out.add((line + 1) + ":" + (col + 1) + " " + data[i + 2] + " " + TOKEN_TYPES.get(data[i + 3])
                    + (mods.length() > 0 ? " " + mods : ""));
        }
        return out;
    }

    private static final class Run {
        final Analysis a;
        final Engine engine;
        final Map<Long, Token> found;
        final Positions pos;
        /** Dotted name an import binding stands for, by the range of the bound name. */
        final Map<Range, String> importDotted = new HashMap<Range, String>();

        Run(Analysis a, Map<Long, Token> found) {
            this.a = a;
            this.engine = a.engine();
            this.found = found;
            this.pos = a.parsed().positions;
        }

        void run() {
            imports();
            try {
                symbols();
            } catch (RuntimeException e) {
                // fall through to the attributes
            }
            for (References.AttrNode n : References.attributes(a)) attribute(n);
        }

        void add(Range r, int len, int type, int mods) {
            if (r.startLine != r.endLine || r.endCol - r.startCol != len || len <= 0) return;
            if (a.parsed().repairedLines.contains(r.startLine)) return;
            Long key = ((long) r.startLine << 20) | r.startCol;
            if (!found.containsKey(key)) found.put(key, new Token(r.startLine, r.startCol, len, type, mods));
        }

        // ---- imports ----

        void imports() {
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
                                dotted(pos.range(p), p.getInternalId(), dotted.toString());
                            }
                            Name as = al.getInternalAsnameNode();
                            if (as != null) dotted(pos.range(as), as.getInternalId(), al.getInternalName());
                            else if (!parts.isEmpty()) importDotted.put(pos.range(parts.get(0)), parts.get(0).getInternalId());
                        }
                        return null;
                    }

                    @Override
                    public Object visitImportFrom(ImportFrom n) {
                        String module = n.getInternalModule();
                        if (module == null || n.getInternalLevel() > 0 || "__future__".equals(module)) return null;
                        Range at = pos.rangeOfName(n, module);
                        if (at.startLine == at.endLine && at.endCol - at.startCol == module.length()) {
                            int col = at.startCol;
                            StringBuilder dotted = new StringBuilder();
                            for (String seg : module.split("\\.")) {
                                dotted.append(dotted.length() > 0 ? "." : "").append(seg);
                                dotted(new Range(at.startLine, col, at.startLine, col + seg.length()), seg, dotted.toString());
                                col += seg.length() + 1;
                            }
                        }
                        for (alias al : n.getInternalNames()) {
                            if ("*".equals(al.getInternalName())) continue;
                            String full = module + "." + al.getInternalName();
                            List<Name> parts = al.getInternalNameNodes();
                            if (parts != null) for (Name p : parts) dotted(pos.range(p), p.getInternalId(), full);
                            Name as = al.getInternalAsnameNode();
                            if (as != null) dotted(pos.range(as), as.getInternalId(), full);
                        }
                        return null;
                    }
                }.visit((PythonTree) a.parsed().ast);
            } catch (Exception e) {
                // keep what was found
            }
        }

        void dotted(Range r, String word, String dotted) {
            importDotted.put(r, dotted);
            int[] c = classifyDotted(dotted);
            if (c != null) add(r, word.length(), c[0], c[1]);
        }

        /** type and modifiers of a Java class or package, or a Python module or a member of one; null when unknown. */
        int[] classifyDotted(String dotted) {
            JavaClassInfo ci = engine.classes().classInfo(dotted);
            if (ci != null) return new int[] {ci.isInterface ? INTERFACE : CLASS, 0};
            if (engine.classes().isPackage(dotted) || engine.modules().exists(dotted)) return new int[] {NAMESPACE, 0};
            int dot = dotted.lastIndexOf('.');
            if (dot < 0) return null;
            PyModuleInfo mi = engine.modules().module(dotted.substring(0, dot));
            if (mi == null) return null;
            for (PyMember m : mi.members()) {
                if (m.name.equals(dotted.substring(dot + 1))) {
                    return new int[] {m.type.kind == TypeKind.PY_FUNCTION ? FUNCTION : m.type.kind == TypeKind.PY_CLASS ? CLASS : VARIABLE, 0};
                }
            }
            return null;
        }

        // ---- names ----

        void symbols() {
            Scope root = a.moduleScope();
            while (root.parent != null) root = root.parent;
            walk(root);
        }

        void walk(Scope s) {
            for (Symbol sym : s.symbols().values()) {
                if (Hovers.KEYWORDS.contains(sym.name)) continue;
                for (Range r : sym.definitions) name(sym, r);
                for (Range r : sym.uses) name(sym, r);
            }
            for (Scope c : s.children()) walk(c);
        }

        void name(Symbol sym, Range r) {
            if (r.startLine != r.endLine || r.endCol - r.startCol != sym.name.length()) return;
            boolean first = !sym.definitions.isEmpty() && sym.definitions.get(0).equals(r);
            int mods = first ? DECLARATION : 0;
            int type;
            switch (sym.kind) {
                case BUILTIN:
                    type = builtin(sym.name, r);
                    mods = DEFAULT_LIBRARY;
                    break;
                case HOST:
                    type = VARIABLE;
                    mods = DEFAULT_LIBRARY;
                    break;
                case IMPORT: {
                    String d = sym.definitions.isEmpty() ? null : importDotted.get(sym.definitions.get(0));
                    int[] c = d == null ? null : classifyDotted(d);
                    if (c == null) return;
                    type = c[0];
                    mods = 0;
                    break;
                }
                case FUNCTION:
                    type = sym.scope.kind == ScopeKind.CLASS ? METHOD : FUNCTION;
                    break;
                case CLASS:
                    type = CLASS;
                    break;
                case PARAMETER:
                    type = PARAMETER;
                    break;
                default:
                    type = sym.scope.kind == ScopeKind.CLASS ? PROPERTY : VARIABLE;
                    if (sym.scope == a.moduleScope() && allCaps(sym.name)) mods |= READONLY;
            }
            add(r, sym.name.length(), type, mods);
        }

        int builtin(String name, Range r) {
            if (name.startsWith("__") && name.endsWith("__") && !name.equals("__import__")) return VARIABLE;
            if (BUILTIN_TYPES.contains(name) || Character.isUpperCase(name.charAt(0))) return CLASS;
            return FUNCTION;
        }

        boolean allCaps(String name) {
            boolean letter = false;
            for (char c : name.toCharArray()) {
                if (Character.isLowerCase(c)) return false;
                letter |= Character.isUpperCase(c);
            }
            return letter;
        }

        // ---- attributes ----

        void attribute(References.AttrNode n) {
            TypeRef recv = References.receiver(a, n);
            String attr = n.attr;
            switch (recv.kind) {
                case JAVA_PACKAGE:
                case PY_MODULE: {
                    int[] c = classifyDotted(recv.name + "." + attr);
                    if (c != null) add(n.name, attr.length(), c[0], c[1]);
                    return;
                }
                case JAVA_INSTANCE:
                case JAVA_CLASS:
                    java(n, recv);
                    return;
                case PY_INSTANCE:
                case PY_CLASS: {
                    if (recv.name.startsWith("builtins.")) {
                        for (PyMember m : PyBuiltinTypes.members(recv.name.substring(9))) {
                            if (m.name.equals(attr)) {
                                add(n.name, attr.length(), METHOD, DEFAULT_LIBRARY);
                                return;
                            }
                        }
                        return;
                    }
                    ClassDef c = Definitions.findClass(a.parsed().ast, recv.name);
                    if (c == null) return;
                    boolean method = false;
                    for (stmt s : c.getInternalBody()) {
                        method |= s instanceof FunctionDef && attr.equals(((FunctionDef) s).getInternalName());
                    }
                    add(n.name, attr.length(), method ? METHOD : PROPERTY, 0);
                    return;
                }
                default:
            }
        }

        void java(References.AttrNode n, TypeRef recv) {
            JavaClassInfo ci = engine.classes().classInfo(recv.name);
            if (ci == null) return;
            boolean statics = recv.kind == TypeKind.JAVA_CLASS;
            List<JavaMember> ms = ci.named(n.attr, statics);
            if (ms.isEmpty()) ms = ci.named(n.attr, !statics);
            if (ms.isEmpty()) return;
            JavaMember m = ms.get(0);
            int mods = m.isStatic ? STATIC : 0;
            int type;
            switch (m.kind) {
                case METHOD:
                    type = METHOD;
                    if (deprecated(ci, m)) mods |= DEPRECATED;
                    break;
                case INNER_CLASS: {
                    JavaClassInfo inner = engine.classes().classInfo(m.type.name);
                    type = inner != null && inner.isInterface ? INTERFACE : CLASS;
                    mods = 0;
                    break;
                }
                case FIELD: {
                    type = PROPERTY;
                    try {
                        java.lang.reflect.Field f = ci.type().getField(m.name);
                        if (f.isEnumConstant()) {
                            type = ENUM_MEMBER;
                            mods = READONLY | STATIC;
                        } else if (java.lang.reflect.Modifier.isFinal(f.getModifiers()) && m.isStatic) {
                            mods |= READONLY;
                        }
                        if (f.isAnnotationPresent(Deprecated.class)) mods |= DEPRECATED;
                    } catch (ReflectiveOperationException | LinkageError e) {
                        // a field the runtime cannot show: the plain property stays
                    }
                    break;
                }
                case BEAN_PROPERTY:
                    type = PROPERTY;
                    break;
                default:
                    return;
            }
            add(n.name, n.attr.length(), type, mods);
        }

        /** Deprecated methods of a class as {@code name/arity}; getMethods() copies the array, so once per class. */
        final Map<JavaClassInfo, Set<String>> deprecatedByClass = new HashMap<JavaClassInfo, Set<String>>();

        boolean deprecated(JavaClassInfo ci, JavaMember m) {
            Set<String> set = deprecatedByClass.get(ci);
            if (set == null) {
                set = new HashSet<String>();
                try {
                    for (Method x : ci.type().getMethods()) {
                        if (x.isAnnotationPresent(Deprecated.class)) set.add(x.getName() + "/" + x.getParameterTypes().length);
                    }
                } catch (LinkageError | RuntimeException e) {
                    // unreadable annotations: not deprecated
                }
                deprecatedByClass.put(ci, set);
            }
            return set.contains(m.name + "/" + m.paramTypes.size());
        }
    }
}
