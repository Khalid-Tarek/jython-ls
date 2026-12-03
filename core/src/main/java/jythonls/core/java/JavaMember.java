package jythonls.core.java;

import java.util.ArrayList;
import java.util.List;
import jythonls.core.types.TypeRef;

/** One member of a Java class as Jython presents it. */
public final class JavaMember {
    public enum Kind { METHOD, FIELD, BEAN_PROPERTY, INNER_CLASS, CONSTRUCTOR }

    public final String name;
    public final Kind kind;
    public final boolean isStatic;
    public final boolean varargs;
    /** Field type, return type, property type, or the class itself. */
    public final TypeRef type;
    public final List<TypeRef> paramTypes;
    /** From {@code -parameters} or a sources jar, else null. */
    public final List<String> paramNames;
    public final String declaringClass;
    /** Java source-style type names ({@code String}, {@code long}, {@code E}), else null. */
    private final List<String> paramDisplay;
    private final String typeDisplay;

    JavaMember(String name, Kind kind, boolean isStatic, boolean varargs, TypeRef type,
               List<TypeRef> paramTypes, List<String> paramNames, String declaringClass) {
        this(name, kind, isStatic, varargs, type, paramTypes, paramNames, declaringClass, null, null);
    }

    JavaMember(String name, Kind kind, boolean isStatic, boolean varargs, TypeRef type,
               List<TypeRef> paramTypes, List<String> paramNames, String declaringClass,
               List<String> paramDisplay, String typeDisplay) {
        this.name = name;
        this.kind = kind;
        this.isStatic = isStatic;
        this.varargs = varargs;
        this.type = type;
        this.paramTypes = paramTypes;
        this.paramNames = paramNames;
        this.declaringClass = declaringClass;
        this.paramDisplay = paramDisplay;
        this.typeDisplay = typeDisplay;
    }

    /** A copy that carries these parameter names. */
    public JavaMember withNames(List<String> names) {
        return new JavaMember(name, kind, isStatic, varargs, type, paramTypes, names, declaringClass,
                paramDisplay, typeDisplay);
    }

    /** Simple names of the parameter types as written in Java ({@code long}, not {@code long→int}). */
    public List<String> paramTypeNames() {
        List<String> out = new ArrayList<String>();
        for (int i = 0; i < paramTypes.size(); i++) out.add(erased(paramType(i)));
        return out;
    }

    /** Parameter {@code i} as {@code Type name}, or just {@code Type} when names are unknown. */
    public String paramLabel(int i) {
        String t = paramType(i);
        return paramNames == null ? t : t + " " + paramNames.get(i);
    }

    /** {@code set(String key, String value)} for methods and constructors; {@code name} for the rest. */
    public String label() {
        if (kind != Kind.METHOD && kind != Kind.CONSTRUCTOR) return name;
        List<String> ps = new ArrayList<String>();
        for (int i = 0; i < paramTypes.size(); i++) ps.add(paramLabel(i));
        return name + "(" + String.join(", ", ps) + ")";
    }

    /** The type of a field, property or return value as written in Java; {@code void} for none. */
    public String typeLabel() {
        if (typeDisplay != null) return typeDisplay;
        return type.equals(TypeRef.none()) ? "void" : simple(type);
    }

    /** Display like {@code set(String key, String val, long flags) → void}. */
    public String signature() {
        if (kind != Kind.METHOD && kind != Kind.CONSTRUCTOR) return name + ": " + typeLabel();
        return kind == Kind.METHOD ? label() + " → " + typeLabel() : label();
    }

    private String paramType(int i) {
        return paramDisplay != null ? paramDisplay.get(i) : simple(paramTypes.get(i));
    }

    private static String simple(TypeRef t) {
        String s = t.toString();
        return s.equals("?") ? "Object" : s;
    }

    private static String erased(String t) {
        int lt = t.indexOf('<');
        return lt < 0 ? t : t.substring(0, lt) + t.substring(t.lastIndexOf('>') + 1);
    }

    @Override
    public String toString() { return signature(); }
}
