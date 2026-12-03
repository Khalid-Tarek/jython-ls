package jythonls.core.features;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import jythonls.core.Analysis;
import jythonls.core.Range;
import jythonls.core.java.ClassIndex;
import jythonls.core.java.JavaClassInfo;
import jythonls.core.java.JavaMember;
import jythonls.core.pylib.PyBuiltinTypes;
import jythonls.core.pylib.PyMember;
import jythonls.core.pylib.PyModuleInfo;
import jythonls.core.pylib.PySignatures;
import jythonls.core.types.TypeKind;
import jythonls.core.types.TypeRef;
import org.python.antlr.ast.ClassDef;
import org.python.antlr.ast.FunctionDef;

/** Hover text for names, attributes and calls. */
public final class Hovers {
    private Hovers() {}

    private static final int MAX_OVERLOAD_DOCS = 6;

    static final Set<String> KEYWORDS = new HashSet<String>(Arrays.asList("and", "as", "assert", "break", "class",
            "continue", "def", "del", "elif", "else", "except", "exec", "finally", "for", "from", "global", "if",
            "import", "in", "is", "lambda", "not", "or", "pass", "print", "raise", "return", "try", "while", "with",
            "yield", "None", "True", "False"));

    /** Never throws; null for unknown types, keywords, literals, comments and strings. */
    public static Hover hover(Analysis a, int line, int col) {
        try {
            return compute(a, line, col);
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static Hover compute(Analysis a, int line, int col) {
        String[] lines = a.parsed().text.replace("\r\n", "\n").replace('\r', '\n').split("\n", -1);
        if (line < 0 || line >= lines.length) return null;
        String text = lines[line];
        col = Math.max(0, Math.min(col, text.length()));
        int start = col, end = col;
        while (start > 0 && isIdent(text.charAt(start - 1))) start--;
        while (end < text.length() && isIdent(text.charAt(end))) end++;
        if (start == end) return null;
        String word = text.substring(start, end);
        if (Character.isDigit(word.charAt(0)) || KEYWORDS.contains(word) || inStringOrComment(text, start)) return null;

        Range range = new Range(line, start, line, end);
        int call = argCount(text, end);
        String md;
        if (start > 0 && text.charAt(start - 1) == '.') {
            TypeRef recv = a.typeAt(line, start - 1);
            md = member(a, recv, word, call);
        } else {
            TypeRef t = a.typeAt(line, end);
            if (t.kind == TypeKind.UNKNOWN) t = a.typeOfName(word, line, col);
            md = name(a, t, word, call);
        }
        return md == null ? null : new Hover(md, range);
    }

    // ---- attribute of a known receiver -------------------------------------------------

    private static String member(Analysis a, TypeRef recv, String name, int call) {
        ClassIndex index = a.engine().classes();
        switch (recv.kind) {
            case JAVA_INSTANCE:
            case JAVA_CLASS: {
                if (recv.isConvertedString()) {
                    return methods(a, recv, name, call, "python"); // a Java String is a Python str
                }
                JavaClassInfo ci = index.classInfo(recv.name);
                if (ci == null) return null;
                boolean statics = recv.kind == TypeKind.JAVA_CLASS;
                List<JavaMember> ms = ci.named(name, statics);
                if (ms.isEmpty() && !statics) ms = ci.named(name, true);
                if (ms.isEmpty()) return null;
                JavaMember m = ms.get(0);
                String owner = Callables.simple(recv.name);
                switch (m.kind) {
                    case METHOD:
                        return methods(a, recv, name, call, "java");
                    case BEAN_PROPERTY:
                        return block("java", "(property) " + owner + "." + name + ": " + m.typeLabel());
                    case FIELD:
                        return block("java", "(field) " + owner + "." + name + ": " + m.typeLabel());
                    case INNER_CLASS:
                        return block("java", "(class) " + m.type.name.replace('$', '.'));
                    default:
                        return null;
                }
            }
            case PY_MODULE: {
                PyModuleInfo mi = a.engine().modules().module(recv.name);
                if (mi == null) return null;
                for (PyMember m : mi.members()) {
                    if (!m.name.equals(name)) continue;
                    if (m.type.kind == TypeKind.PY_FUNCTION) return methods(a, recv, name, call, "python");
                    String kind = m.type.kind == TypeKind.PY_CLASS ? "(class) " : "(variable) ";
                    return withDoc(block("python", kind + recv.name + "." + name), m.doc);
                }
                return null;
            }
            case PY_INSTANCE:
            case PY_CLASS: {
                if (recv.name.startsWith("builtins.")) {
                    return methods(a, recv, name, call, "python");
                }
                return methods(a, recv, name, call, "python");
            }
            default:
                return null;
        }
    }

    /** Overloads of a method; the ones taking {@code call} arguments when the name is being called. */
    private static String methods(Analysis a, TypeRef recv, String name, int call, String lang) {
        List<Callables.Overload> all = Callables.resolve(a, recv, name, null);
        return overloads(all, call, lang);
    }

    private static String overloads(List<Callables.Overload> all, int call, String lang) {
        if (all.isEmpty()) return null;
        List<Callables.Overload> shown = new ArrayList<Callables.Overload>();
        for (Callables.Overload o : all) {
            if (call >= 0 && (o.params.size() == call || o.varargs && call >= o.params.size() - 1)) shown.add(o);
        }
        if (shown.isEmpty()) shown = all;
        StringBuilder code = new StringBuilder();
        for (Callables.Overload o : shown) code.append(code.length() > 0 ? "\n" : "").append(o.header);
        String md = block(lang, code.toString());
        if (shown.size() == 1) return withDoc(md, shown.get(0).doc);
        // several overloads left: each documented one under its own signature (a few, so the hover stays short)
        int docs = 0;
        for (Callables.Overload o : shown) {
            if (o.doc == null || o.doc.isEmpty() || docs++ == MAX_OVERLOAD_DOCS) continue;
            md += "\n\n---\n\n`" + o.label + "`\n\n" + o.doc;
        }
        return md;
    }

    // ---- bare names ------------------------------------------------------------------

    private static String name(Analysis a, TypeRef t, String word, int call) {
        switch (t.kind) {
            case UNKNOWN:
                return null;
            case JAVA_CLASS:
                return withDoc(block("java", "(class) " + t.name.replace('$', '.')), a.engine().classes().classDoc(t.name));
            case JAVA_PACKAGE:
                return block("java", "(package) " + t.name);
            case PY_MODULE: {
                PyModuleInfo mi = a.engine().modules().module(t.name);
                return withDoc(block("python", "(module) " + t.name), mi == null ? null : mi.doc);
            }
            case PY_FUNCTION: {
                if (t.name.startsWith("builtins.")) return block("python", "(function) " + t.name.substring(9));
                List<Callables.Overload> os = Callables.resolve(a, null, word, t);
                if (!os.isEmpty()) return overloads(os, call, os.get(0).java ? "java" : "python");
                return block("python", "(function) " + word);
            }
            case PY_CLASS: {
                if (t.name.startsWith("builtins.")) return block("python", "(class) " + t.name.substring(9));
                ClassDef c = null;
                String doc = null;
                FunctionDef init = Callables.findDef(a.parsed().ast, t.name, "__init__");
                List<Callables.Overload> os = Callables.resolve(a, null, word, t);
                String header = os.isEmpty() ? "(class) " + word : os.get(0).header;
                if (init != null) doc = PySignatures.docstring(init.getInternalBody());
                return withDoc(block("python", header), doc);
            }
            default:
                return block(t.kind == TypeKind.JAVA_INSTANCE || t.kind == TypeKind.JAVA_ARRAY ? "java" : "python",
                        "(variable) " + word + ": " + t);
        }
    }

    // ---- text helpers ----------------------------------------------------------------

    private static String block(String lang, String code) {
        return "```" + lang + "\n" + code + "\n```";
    }

    private static String withDoc(String md, String doc) {
        return doc == null || doc.isEmpty() ? md : md + "\n\n" + doc;
    }

    /** Number of arguments of the call whose '(' follows the word on this line; -1 when it is not a call or does not close. */
    static int argCount(String line, int from) {
        int i = from;
        while (i < line.length() && line.charAt(i) == ' ') i++;
        if (i >= line.length() || line.charAt(i) != '(') return -1;
        int j = i + 1;
        while (j < line.length() && line.charAt(j) == ' ') j++;
        if (j < line.length() && line.charAt(j) == ')') return 0;
        int depth = 0, args = 1;
        char quote = 0;
        for (int k = i + 1; k < line.length(); k++) {
            char c = line.charAt(k);
            if (quote != 0) {
                if (c == '\\') k++;
                else if (c == quote) quote = 0;
            } else if (c == '"' || c == '\'') {
                quote = c;
            } else if (c == '(' || c == '[' || c == '{') {
                depth++;
            } else if (c == ')' || c == ']' || c == '}') {
                if (depth == 0) return args;
                depth--;
            } else if (c == ',' && depth == 0) {
                args++;
            } else if (c == '#') {
                return -1;
            }
        }
        return -1;
    }

    /** ponytail: looks at this line only, so inside a multi-line triple-quoted string a word still gets a hover. */
    static boolean inStringOrComment(String line, int upTo) {
        char quote = 0;
        for (int i = 0; i < upTo; i++) {
            char c = line.charAt(i);
            if (quote != 0) {
                if (c == '\\') i++;
                else if (c == quote) quote = 0;
            } else if (c == '#') {
                return true;
            } else if (c == '"' || c == '\'') {
                quote = c;
            }
        }
        return quote != 0;
    }

    static boolean isIdent(char c) {
        return Character.isLetterOrDigit(c) || c == '_';
    }
}
