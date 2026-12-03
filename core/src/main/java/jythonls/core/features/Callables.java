package jythonls.core.features;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import jythonls.core.Analysis;
import jythonls.core.host.HostHook;
import jythonls.core.java.ClassIndex;
import jythonls.core.java.JavaClassInfo;
import jythonls.core.java.JavaMember;
import jythonls.core.pylib.PyBuiltinTypes;
import jythonls.core.pylib.PyMember;
import jythonls.core.pylib.PyModuleInfo;
import jythonls.core.pylib.PySignatures;
import jythonls.core.types.TypeKind;
import jythonls.core.types.TypeRef;
import org.python.antlr.PythonTree;
import org.python.antlr.Visitor;
import org.python.antlr.ast.ClassDef;
import org.python.antlr.ast.FunctionDef;
import org.python.antlr.base.mod;

/** The callable things a call expression can refer to, shared by signature help, hover and inlay hints. */
final class Callables {
    private Callables() {}

    /** One overload. */
    static final class Overload {
        String name;
        String label;
        List<String> params = new ArrayList<String>();
        String doc;
        /** Parameter types for Java overloads, else null. */
        List<TypeRef> types;
        /** Names for Java overloads (hints), null when unknown. */
        List<String> names;
        boolean varargs;
        /** Hover first line, e.g. {@code (method) Account.set(...) → void}. */
        String header;
        boolean java;
    }

    private static final Comparator<Overload> BY_ARITY = new Comparator<Overload>() {
        public int compare(Overload a, Overload b) {
            int c = Integer.compare(a.params.size(), b.params.size());
            return c != 0 ? c : a.label.compareTo(b.label);
        }
    };

    /**
     * Overloads of {@code name} on a receiver, or, when {@code recv} is null, of the value {@code plain}
     * that a bare name has. Empty when nothing is known.
     */
    static List<Overload> resolve(Analysis a, TypeRef recv, String name, TypeRef plain) {
        List<Overload> out = new ArrayList<Overload>();
        ClassIndex index = a.engine().classes();
        if (recv == null) {
            switch (plain.kind) {
                case JAVA_CLASS: {
                    JavaClassInfo ci = index.classInfo(plain.name);
                    if (ci != null) for (JavaMember m : ci.constructors()) out.add(java(a, m, plain));
                    break;
                }
                case PY_FUNCTION: {
                    int hash = plain.name.indexOf('#');
                    if (hash > 0) {
                        JavaClassInfo ci = index.classInfo(plain.name.substring(0, hash));
                        if (ci != null) {
                            for (JavaMember m : ci.named(plain.name.substring(hash + 1), true)) {
                                if (m.kind == JavaMember.Kind.METHOD) out.add(java(a, m, TypeRef.javaClass(ci.fqn)));
                            }
                        }
                    } else if (plain.name.indexOf('.') < 0 && !plain.name.startsWith("<")) {
                        FunctionDef f = findDef(a.parsed().ast, null, plain.name);
                        if (f != null) out.add(python(f, plain.name, "(function) ", 0));
                    }
                    break;
                }
                case PY_CLASS: {
                    if (plain.name.startsWith("builtins.")) break;
                    FunctionDef init = findDef(a.parsed().ast, plain.name, "__init__");
                    if (init != null) {
                        out.add(python(init, simple(plain.name), "(class) ", 1));
                    } else {
                        Overload o = new Overload();
                        o.name = simple(plain.name);
                        o.label = o.name + "()";
                        o.header = "(class) " + o.label;
                        out.add(o);
                    }
                    break;
                }
                default:
            }
        } else {
            switch (recv.kind) {
                case JAVA_INSTANCE:
                case JAVA_CLASS: {
                    if (recv.isConvertedString()) {
                        pyType(out, "str", name);
                        break;
                    }
                    JavaClassInfo ci = index.classInfo(recv.name);
                    if (ci == null) break;
                    boolean isClass = recv.kind == TypeKind.JAVA_CLASS;
                    List<JavaMember> ms = ci.named(name, isClass);
                    if (ms.isEmpty() && !isClass) ms = ci.named(name, true);
                    for (JavaMember m : ms) if (m.kind == JavaMember.Kind.METHOD) out.add(java(a, m, recv));
                    break;
                }
                case PY_MODULE: {
                    PyModuleInfo mi = a.engine().modules().module(recv.name);
                    if (mi == null) break;
                    for (PyMember m : mi.members()) {
                        if (m.name.equals(name) && m.type.kind == TypeKind.PY_FUNCTION) {
                            Overload o = fromSignature(m.signature != null ? m.signature : name + "(...)", m.doc);
                            o.header = "(function) " + recv.name + "." + o.label;
                            out.add(o);
                        }
                    }
                    break;
                }
                case PY_INSTANCE:
                case PY_CLASS: {
                    if (recv.name.startsWith("builtins.")) {
                        pyType(out, recv.name.substring(9), name);
                        break;
                    }
                    FunctionDef f = findDef(a.parsed().ast, recv.name, name);
                    if (f != null) {
                        out.add(python(f, name, "(method) " + simple(recv.name) + ".",
                                recv.kind == TypeKind.PY_INSTANCE ? 1 : 0));
                    }
                    break;
                }
                default:
            }
        }
        Collections.sort(out, BY_ARITY);
        return out;
    }

    private static Overload java(Analysis a, JavaMember raw, TypeRef recv) {
        ClassIndex index = a.engine().classes();
        JavaMember m = index.withNames(raw);
        Overload o = new Overload();
        o.java = true;
        o.name = m.name;
        o.label = m.label();
        for (int i = 0; i < m.paramTypes.size(); i++) o.params.add(m.paramLabel(i));
        o.types = m.paramTypes;
        o.names = m.paramNames;
        o.varargs = m.varargs;
        o.doc = index.docs(m);
        if (o.doc == null) {
            HostHook hook = a.engine().config().hook;
            try {
                o.doc = hook.docs(m);
            } catch (RuntimeException e) {
                // host code must not break the editor
            }
        }
        o.header = m.kind == JavaMember.Kind.CONSTRUCTOR ? "(constructor) " + m.signature()
                : "(method) " + simple(recv.name) + "." + m.signature();
        return o;
    }

    private static void pyType(List<Overload> out, String type, String name) {
        for (PyMember m : PyBuiltinTypes.members(type)) {
            if (m.name.equals(name) && m.type.kind == TypeKind.PY_FUNCTION) {
                Overload o = fromSignature(m.signature != null ? m.signature : name + "(...)", m.doc);
                o.header = "(method) " + type + "." + o.label;
                out.add(o);
            }
        }
    }

    /** {@code dumps(obj, skipkeys=False)} becomes a label plus its parameters. */
    private static Overload fromSignature(String sig, String doc) {
        Overload o = new Overload();
        o.label = sig;
        o.name = sig.indexOf('(') < 0 ? sig : sig.substring(0, sig.indexOf('('));
        o.doc = doc == null || doc.isEmpty() ? null : doc;
        int open = sig.indexOf('('), close = sig.lastIndexOf(')');
        if (open >= 0 && close > open) o.params.addAll(splitTopLevel(sig.substring(open + 1, close)));
        return o;
    }

    private static Overload python(FunctionDef f, String name, String headerPrefix, int skip) {
        Overload o = new Overload();
        o.name = name;
        List<String> ps = PySignatures.paramList(f.getInternalArgs());
        o.params.addAll(ps.subList(Math.min(skip, ps.size()), ps.size()));
        o.label = name + "(" + String.join(", ", o.params) + ")";
        String d = PySignatures.docstring(f.getInternalBody());
        o.doc = d.isEmpty() ? null : d;
        o.header = headerPrefix + o.label;
        return o;
    }

    static List<String> splitTopLevel(String list) {
        List<String> out = new ArrayList<String>();
        int depth = 0, start = 0;
        char quote = 0;
        for (int i = 0; i < list.length(); i++) {
            char c = list.charAt(i);
            if (quote != 0) {
                if (c == '\\') i++;
                else if (c == quote) quote = 0;
            } else if (c == '"' || c == '\'') {
                quote = c;
            } else if (c == '(' || c == '[' || c == '{') {
                depth++;
            } else if (c == ')' || c == ']' || c == '}') {
                depth--;
            } else if (c == ',' && depth == 0) {
                out.add(list.substring(start, i).trim());
                start = i + 1;
            }
        }
        String last = list.substring(start).trim();
        if (!last.isEmpty()) out.add(last);
        return out;
    }

    static String simple(String name) {
        return name.substring(Math.max(name.lastIndexOf('.'), name.lastIndexOf('$')) + 1);
    }

    // ---- matching ----------------------------------------------------------------

    /** Whether a value of type {@code arg} could be passed for a parameter of type {@code param}; true when in doubt. */
    static boolean compatible(ClassIndex index, TypeRef arg, TypeRef param) {
        if (arg.kind == TypeKind.UNKNOWN || param.kind == TypeKind.UNKNOWN || arg.kind == TypeKind.UNION) return true;
        boolean argStr = arg.kind == TypeKind.PY_INSTANCE
                && (arg.name.equals("builtins.str") || arg.name.equals("builtins.unicode"))
                || arg.kind == TypeKind.JAVA_INSTANCE && arg.name.equals("java.lang.String");
        if (param.kind == TypeKind.JAVA_INSTANCE) {
            if (param.name.equals("java.lang.String")) return argStr || arg.kind == TypeKind.NONE;
            if (arg.kind == TypeKind.JAVA_INSTANCE) return index.isAssignable(param.name, arg.name);
            return true;
        }
        if (param.kind == TypeKind.PY_INSTANCE && param.name.startsWith("builtins.")) {
            String p = param.name.substring(9);
            if (arg.kind == TypeKind.NONE || argStr) return false;
            if (arg.kind != TypeKind.PY_INSTANCE || !arg.name.startsWith("builtins.")) return arg.kind != TypeKind.JAVA_INSTANCE;
            String a = arg.name.substring(9);
            switch (p) {
                case "int":
                case "long":
                    return a.equals("int") || a.equals("long") || a.equals("bool");
                case "float":
                    return a.equals("int") || a.equals("long") || a.equals("float") || a.equals("bool");
                case "bool":
                    return a.equals("bool") || a.equals("int");
                default:
                    return true;
            }
        }
        return true;
    }

    // ---- Python definitions in the document -----------------------------------------

    /**
     * First {@code def name} directly in class {@code cls}, or, when {@code cls} is null, first one that is not
     * a method. ponytail: same-named defs in different scopes are not told apart (first one wins).
     */
    static FunctionDef findDef(mod ast, final String cls, final String name) {
        final FunctionDef[] found = new FunctionDef[1];
        try {
            new Visitor() {
                private String cur;

                @Override
                public Object visitClassDef(ClassDef c) throws Exception {
                    String prev = cur;
                    cur = c.getInternalName();
                    traverse(c);
                    cur = prev;
                    return null;
                }

                @Override
                public Object visitFunctionDef(FunctionDef f) throws Exception {
                    boolean here = cls == null ? cur == null || cur.isEmpty() : simple(cls).equals(cur);
                    if (found[0] == null && here && name.equals(f.getInternalName())) found[0] = f;
                    String prev = cur;
                    cur = "";
                    traverse(f);
                    cur = prev;
                    return null;
                }
            }.visit((PythonTree) ast);
        } catch (Exception e) {
            return null;
        }
        return found[0];
    }
}
