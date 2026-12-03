package jythonls.core.features;

import java.lang.reflect.Modifier;
import java.lang.reflect.Type;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import jythonls.core.Engine;
import jythonls.core.Range;
import jythonls.core.java.ClassIndex;
import jythonls.core.java.JavaClassInfo;
import jythonls.core.java.JavaMember;
import jythonls.core.java.SourcesJar;
import jythonls.core.pylib.PyModules;

/** Read-only documents the engine can open: Java classes ({@code jythonls:/java/...}) and stdlib modules ({@code jythonls:/lib/...}). */
public final class VirtualDocs {
    private static final String JAVA = "jythonls:/java/", LIB = "jythonls:/lib/";

    private VirtualDocs() {}

    /** Nested classes live in their outer class's document. */
    public static String javaUri(String fqn) {
        int d = fqn.indexOf('$');
        return JAVA + (d < 0 ? fqn : fqn.substring(0, d)).replace('.', '/') + ".java";
    }

    /** The module path with no knowledge of packages: {@code json.decoder} → {@code .../json/decoder.py}. */
    public static String libUri(String module) { return LIB + module.replace('.', '/') + ".py"; }

    /** The real file path of the module ({@code json/__init__.py} for a package), or null when it is not a Lib module. */
    public static String libUri(PyModules modules, String module) {
        String p = modules.libPath(module);
        return p == null ? null : LIB + p;
    }

    /** Class name behind a {@code jythonls:/java/} uri, or null. */
    public static String fqnOf(String uri) {
        if (!uri.startsWith(JAVA) || !uri.endsWith(".java")) return null;
        return uri.substring(JAVA.length(), uri.length() - 5).replace('/', '.');
    }

    /** Module behind a {@code jythonls:/lib/} uri, or null. */
    public static String moduleOf(String uri) {
        if (!uri.startsWith(LIB) || !uri.endsWith(".py")) return null;
        String m = uri.substring(LIB.length(), uri.length() - 3);
        if (m.endsWith("/__init__")) m = m.substring(0, m.length() - 9);
        return m.replace('/', '.');
    }

    /** The document text, or null when the uri names nothing the engine knows. Not cached: use {@link Engine#virtualDocument}. */
    public static String render(Engine e, String uri) {
        try {
            String fqn = fqnOf(uri);
            if (fqn != null) {
                String src = e.classes().sourceText(fqn);
                return src != null ? src : outline(e.classes(), fqn);
            }
            String module = moduleOf(uri);
            return module == null ? null : e.modules().source(module);
        } catch (RuntimeException | LinkageError x) {
            return null;
        }
    }

    /**
     * Where {@code member} (a method, constructor, field or inner class; null = the class itself) is declared in
     * the class's document, pointing at its name. Null when the document or the member is not found.
     */
    public static Range memberRange(Engine e, String fqn, String member, int paramCount) {
        String text = e.virtualDocument(javaUri(fqn));
        if (text == null) return null;
        String simple = fqn.substring(Math.max(fqn.lastIndexOf('.'), fqn.lastIndexOf('$')) + 1);
        String name = member == null ? simple : member;
        int at;
        if (member == null) {
            at = SourcesJar.classOffset(text, simple);
        } else {
            at = SourcesJar.memberOffset(text, fqn, member, paramCount);
            if (at < 0) at = SourcesJar.fieldOffset(text, member);
            if (at < 0) at = SourcesJar.classOffset(text, member);
        }
        return at < 0 ? null : rangeAt(text, at, name.length());
    }

    static Range rangeAt(String text, int offset, int len) {
        int line = 0, last = -1;
        for (int i = text.indexOf('\n'); i >= 0 && i < offset; i = text.indexOf('\n', i + 1)) {
            line++;
            last = i;
        }
        int col = offset - (last + 1);
        return new Range(line, col, line, col + len);
    }

    // ---- generated outline ---------------------------------------------------------

    private static String outline(ClassIndex index, String fqn) {
        JavaClassInfo ci = index.classInfo(fqn);
        if (ci == null) return null;
        Class<?> c = ci.type();
        StringBuilder sb = new StringBuilder();
        if (c.getPackage() != null) sb.append("package ").append(c.getPackage().getName()).append(";\n\n");
        header(sb, c);
        sb.append(" {\n");
        Set<String> seen = new HashSet<String>();
        List<JavaMember> all = new ArrayList<JavaMember>(ci.constructors());
        all.addAll(ci.members(true));
        all.addAll(ci.members(false));
        for (JavaMember m : all) {
            boolean own = m.kind == JavaMember.Kind.INNER_CLASS ? m.type.name.startsWith(fqn + "$")
                    : m.declaringClass.equals(fqn);
            if (!own || m.kind == JavaMember.Kind.BEAN_PROPERTY) continue;
            m = index.withNames(m);
            String line = member(m);
            if (!seen.add(line)) continue;
            String doc = index.docs(m);
            if (doc != null) {
                sb.append("    /** ").append(doc.split("\n\n")[0].replace('\n', ' ').replace("*/", "* /")).append(" */\n");
            }
            sb.append("    ").append(line).append('\n');
        }
        return sb.append("}\n").toString();
    }

    private static void header(StringBuilder sb, Class<?> c) {
        int mod = c.getModifiers() & ~Modifier.INTERFACE & ~Modifier.STATIC;
        if (c.isInterface()) mod &= ~Modifier.ABSTRACT;
        String mods = Modifier.toString(mod);
        if (!mods.isEmpty()) sb.append(mods).append(' ');
        sb.append(c.isAnnotation() ? "@interface" : c.isInterface() ? "interface" : c.isEnum() ? "enum" : "class")
                .append(' ').append(c.getSimpleName());
        if (c.getTypeParameters().length > 0) {
            List<String> ps = new ArrayList<String>();
            for (java.lang.reflect.TypeVariable<?> v : c.getTypeParameters()) ps.add(v.getName());
            sb.append('<').append(String.join(", ", ps)).append('>');
        }
        Type sup = c.getGenericSuperclass();
        if (sup != null && sup != Object.class && !c.isEnum()) sb.append(" extends ").append(typeName(sup));
        List<String> ifs = new ArrayList<String>();
        for (Type t : c.getGenericInterfaces()) ifs.add(typeName(t));
        if (!ifs.isEmpty() && !c.isAnnotation()) {
            sb.append(c.isInterface() ? " extends " : " implements ").append(String.join(", ", ifs));
        }
    }

    private static String typeName(Type t) {
        return t.getTypeName().replaceAll("\\b[a-z_][\\w]*\\.", "").replace('$', '.');
    }

    private static String member(JavaMember m) {
        String st = m.isStatic ? "static " : "";
        switch (m.kind) {
            case CONSTRUCTOR: return "public " + m.label() + ";";
            case FIELD: return "public " + st + m.typeLabel() + " " + m.name + ";";
            case INNER_CLASS: return "public static class " + m.name + " { }";
            default: return "public " + st + m.typeLabel() + " " + m.label() + ";";
        }
    }
}
