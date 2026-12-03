package jythonls.core.types;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** Immutable description of what an expression evaluates to. */
public final class TypeRef {
    private static final TypeRef UNKNOWN = new TypeRef(TypeKind.UNKNOWN, null, null, null, null);
    private static final TypeRef NONE = new TypeRef(TypeKind.NONE, "None", null, null, null);

    public final TypeKind kind;
    /** FQN for Java, dotted module or {@code builtins.str} style for Python. */
    public final String name;
    /** Array or iterable element type, may be null. */
    public final TypeRef element;
    /** Members of a UNION, empty otherwise. */
    public final List<TypeRef> options;
    /** Host tag, may be null. */
    public final String tag;

    private TypeRef(TypeKind kind, String name, TypeRef element, List<TypeRef> options, String tag) {
        this.kind = kind;
        this.name = name;
        this.element = element;
        this.options = options == null ? Collections.<TypeRef>emptyList() : options;
        this.tag = tag;
    }

    public static TypeRef unknown() { return UNKNOWN; }
    public static TypeRef none() { return NONE; }
    public static TypeRef javaPackage(String n) { return new TypeRef(TypeKind.JAVA_PACKAGE, n, null, null, null); }
    public static TypeRef javaClass(String n) { return new TypeRef(TypeKind.JAVA_CLASS, n, null, null, null); }
    public static TypeRef javaInstance(String n) { return new TypeRef(TypeKind.JAVA_INSTANCE, n, null, null, null); }
    public static TypeRef pyModule(String n) { return new TypeRef(TypeKind.PY_MODULE, n, null, null, null); }
    public static TypeRef pyClass(String n) { return new TypeRef(TypeKind.PY_CLASS, n, null, null, null); }
    public static TypeRef pyInstance(String n) { return new TypeRef(TypeKind.PY_INSTANCE, n, null, null, null); }
    public static TypeRef pyFunction(String n) { return new TypeRef(TypeKind.PY_FUNCTION, n, null, null, null); }

    public static TypeRef javaArray(TypeRef element) {
        return new TypeRef(TypeKind.JAVA_ARRAY, element.name + "[]", element, null, null);
    }

    /** Flattens nested unions and dedupes; one option returns itself; any UNKNOWN makes it UNKNOWN. */
    public static TypeRef union(TypeRef... parts) {
        Set<TypeRef> seen = new LinkedHashSet<TypeRef>();
        for (TypeRef p : parts) {
            if (p.kind == TypeKind.UNKNOWN) return UNKNOWN;
            if (p.kind == TypeKind.UNION) seen.addAll(p.options);
            else seen.add(p);
        }
        if (seen.isEmpty()) return UNKNOWN;
        if (seen.size() == 1) return seen.iterator().next();
        return new TypeRef(TypeKind.UNION, null, null,
                Collections.unmodifiableList(new ArrayList<TypeRef>(seen)), null);
    }

    /** Tag of a {@code java.lang.String} made by {@code String(...)}: a real Java object, not a converted str. */
    public static final String JAVA_STRING_OBJECT = "jythonls:java-string";

    /**
     * A {@code java.lang.String} value Jython has converted to a Python str (anything a Java method returns);
     * false for the instance {@code String(...)} builds, which keeps its Java members.
     */
    public boolean isConvertedString() {
        return kind == TypeKind.JAVA_INSTANCE && "java.lang.String".equals(name) && !JAVA_STRING_OBJECT.equals(tag);
    }

    public TypeRef withTag(String t) { return new TypeRef(kind, name, element, options, t); }

    public TypeRef withElement(TypeRef e) { return new TypeRef(kind, name, e, options, tag); }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof TypeRef)) return false;
        TypeRef t = (TypeRef) o;
        return kind == t.kind && eq(name, t.name) && eq(element, t.element)
                && options.equals(t.options) && eq(tag, t.tag);
    }

    private static boolean eq(Object a, Object b) { return a == null ? b == null : a.equals(b); }

    @Override
    public int hashCode() {
        int h = kind.hashCode();
        h = 31 * h + (name == null ? 0 : name.hashCode());
        h = 31 * h + (element == null ? 0 : element.hashCode());
        h = 31 * h + options.hashCode();
        return 31 * h + (tag == null ? 0 : tag.hashCode());
    }

    /** Short display: {@code ArrayList}, {@code str}, {@code list[str]}, {@code ArrayList | None}. */
    @Override
    public String toString() {
        switch (kind) {
            case UNKNOWN: return "?";
            case NONE: return "None";
            case UNION: {
                StringBuilder sb = new StringBuilder();
                for (TypeRef o : options) {
                    if (sb.length() > 0) sb.append(" | ");
                    sb.append(o);
                }
                return sb.toString();
            }
            case JAVA_ARRAY: return element + "[]";
            case JAVA_PACKAGE: case PY_MODULE: return name;
            default: {
                String s = name.substring(Math.max(name.lastIndexOf('.'), name.lastIndexOf('$')) + 1);
                return element == null ? s : s + "[" + element + "]";
            }
        }
    }
}
