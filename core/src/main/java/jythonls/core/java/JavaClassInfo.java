package jythonls.core.java;

import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.GenericArrayType;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.Parameter;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.lang.reflect.TypeVariable;
import java.lang.reflect.WildcardType;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import jythonls.core.types.TypeRef;

/**
 * The members of one Java class as Jython exposes them, read by reflection per class in the
 * hierarchy so that one class with missing dependencies does not hide the rest.
 */
public final class JavaClassInfo {
    public final String fqn;
    public final boolean isInterface;
    private final Class<?> cls;
    private volatile Model model;

    private static final class Model {
        final List<JavaMember> instance = new ArrayList<JavaMember>();
        final List<JavaMember> statics = new ArrayList<JavaMember>();
        final List<JavaMember> ctors = new ArrayList<JavaMember>();
        boolean degraded;
    }

    JavaClassInfo(Class<?> cls) {
        this.cls = cls;
        this.fqn = cls.getName();
        this.isInterface = cls.isInterface();
    }

    /** Instance view: instance and inherited instance members plus bean properties; static view: statics, inner classes, constructors. */
    public List<JavaMember> members(boolean statics) {
        Model m = model();
        return statics ? m.statics : m.instance;
    }

    public List<JavaMember> constructors() { return model().ctors; }

    /** "list" for collections, "dict" for maps (Jython gives them the Python methods of those types), else null. */
    public String pythonKind() {
        if (Map.class.isAssignableFrom(cls)) return "dict";
        return java.util.Collection.class.isAssignableFrom(cls) ? "list" : null;
    }

    /** The reflected class (loaded, never initialised). */
    public Class<?> type() { return cls; }

    public boolean isPublic() { return Modifier.isPublic(cls.getModifiers()); }

    public boolean isAssignableTo(JavaClassInfo other) { return other.cls.isAssignableFrom(cls); }

    /** True when every member was readable; false after a missing dependency hid some of them. */
    public boolean isComplete() { return !model().degraded; }

    /**
     * True when Jython adds Python behaviour on top of the Java members (strings, numbers, collections,
     * iterators, exceptions, arrays), so the Java member list is not everything an attribute can be.
     */
    public boolean hasPythonBehaviour() {
        for (Class<?> c : new Class<?>[] {String.class, Number.class, Boolean.class, Character.class,
                Iterable.class, java.util.Iterator.class, Enumeration.class, Map.class, Throwable.class,
                java.util.Dictionary.class, Class.class}) {
            if (c.isAssignableFrom(cls)) return true;
        }
        return cls.isArray();
    }

    public List<JavaMember> named(String name, boolean statics) {
        List<JavaMember> out = new ArrayList<JavaMember>();
        for (JavaMember m : members(statics)) if (m.name.equals(name)) out.add(m);
        return out;
    }

    /** Element type of an array, Iterable, Iterator, Enumeration or Map (keys); null when not iterable. */
    public TypeRef iterableElement() {
        if (cls.isArray()) return typeOf(cls.getComponentType());
        if (!(Iterable.class.isAssignableFrom(cls) || Iterator.class.isAssignableFrom(cls)
                || Enumeration.class.isAssignableFrom(cls) || Map.class.isAssignableFrom(cls))) {
            return null;
        }
        try {
            TypeRef t = findElement(cls, new HashSet<Class<?>>());
            return t == null ? TypeRef.unknown() : t;
        } catch (Throwable e) {
            return TypeRef.unknown();
        }
    }

    private static TypeRef findElement(Type t, Set<Class<?>> seen) {
        Class<?> raw = t instanceof ParameterizedType ? (Class<?>) ((ParameterizedType) t).getRawType()
                : t instanceof Class ? (Class<?>) t : null;
        if (raw == null || !seen.add(raw)) return null;
        if (t instanceof ParameterizedType && (raw == Iterable.class || raw == Iterator.class
                || raw == Enumeration.class || raw == Map.class)) {
            return typeOf(((ParameterizedType) t).getActualTypeArguments()[0]);
        }
        for (Type i : raw.getGenericInterfaces()) {
            TypeRef r = findElement(i, seen);
            if (r != null) return r;
        }
        return raw.getGenericSuperclass() == null ? null : findElement(raw.getGenericSuperclass(), seen);
    }

    private Model model() {
        Model m = model;
        if (m == null) {
            synchronized (this) {
                if (model == null) model = build();
                m = model;
            }
        }
        return m;
    }

    // ---- building -------------------------------------------------------

    private Model build() {
        Model out = new Model();
        boolean[] degraded = new boolean[1];
        Set<String> seenInstance = new HashSet<String>();
        Set<String> seenStatic = new HashSet<String>();
        List<JavaMember> inherited = new ArrayList<JavaMember>();
        for (Class<?> k : hierarchy()) {
            boolean own = k == cls;
            for (JavaMember m : declared(k, own, degraded)) {
                if (m.kind == JavaMember.Kind.CONSTRUCTOR) {
                    if (own) out.ctors.add(m);
                } else if (m.isStatic || m.kind == JavaMember.Kind.INNER_CLASS) {
                    boolean viaInterface = k.isInterface() && !own;
                    if (viaInterface && m.kind == JavaMember.Kind.METHOD) continue;
                    if (seenStatic.add(m.kind + m.name + m.paramTypes)) out.statics.add(m);
                } else if (seenInstance.add(m.kind + m.name + m.paramTypes)) {
                    inherited.add(m);
                }
            }
        }
        out.degraded = degraded[0];
        out.instance.addAll(inherited);
        addBeanProperties(out.instance);
        out.statics.addAll(out.ctors);
        return out;
    }

    /** Class chain, then interfaces, then Object last. */
    private List<Class<?>> hierarchy() {
        Set<Class<?>> out = new LinkedHashSet<Class<?>>();
        List<Class<?>> chain = new ArrayList<Class<?>>();
        try {
            for (Class<?> k = cls; k != null && k != Object.class; k = k.getSuperclass()) chain.add(k);
        } catch (Throwable e) {
            // a superclass is missing: keep the part of the chain that loaded
        }
        out.addAll(chain);
        for (Class<?> k : chain) addInterfaces(k, out);
        out.add(Object.class);
        return new ArrayList<Class<?>>(out);
    }

    private static void addInterfaces(Class<?> k, Set<Class<?>> out) {
        try {
            for (Class<?> i : k.getInterfaces()) {
                if (out.add(i)) addInterfaces(i, out);
            }
        } catch (Throwable e) {
            // missing interface: skip
        }
    }

    private static void addBeanProperties(List<JavaMember> instance) {
        Set<String> names = new HashSet<String>();
        for (JavaMember m : instance) names.add(m.name);
        List<JavaMember> props = new ArrayList<JavaMember>();
        for (JavaMember m : instance) {
            if (m.kind != JavaMember.Kind.METHOD || !m.paramTypes.isEmpty()) continue;
            String prop = null;
            if (m.name.startsWith("get") && m.name.length() > 3) prop = m.name.substring(3);
            else if (m.name.startsWith("is") && m.name.length() > 2
                    && m.type.equals(TypeRef.pyInstance("builtins.bool"))) prop = m.name.substring(2);
            if (prop == null || m.type.equals(TypeRef.none())) continue;
            if (prop.length() < 2 || !Character.isUpperCase(prop.charAt(1))) {
                prop = Character.toLowerCase(prop.charAt(0)) + prop.substring(1);
            }
            if (prop.equals("class") || !names.add(prop)) continue;
            props.add(new JavaMember(prop, JavaMember.Kind.BEAN_PROPERTY, false, false, m.type,
                    Collections.<TypeRef>emptyList(), null, m.declaringClass));
        }
        // Jython also exposes setX(v) as a writable property x
        for (JavaMember m : instance) {
            if (m.kind != JavaMember.Kind.METHOD || m.paramTypes.size() != 1 || !m.name.startsWith("set")
                    || m.name.length() < 4) {
                continue;
            }
            String prop = m.name.substring(3);
            if (prop.length() < 2 || !Character.isUpperCase(prop.charAt(1))) {
                prop = Character.toLowerCase(prop.charAt(0)) + prop.substring(1);
            }
            if (names.add(prop)) {
                props.add(new JavaMember(prop, JavaMember.Kind.BEAN_PROPERTY, false, false, m.paramTypes.get(0),
                        Collections.<TypeRef>emptyList(), null, m.declaringClass));
            }
        }
        instance.addAll(props);
    }

    // ---- reflection of one class ----------------------------------------

    private static List<JavaMember> declared(Class<?> k, boolean own, boolean[] degraded) {
        List<JavaMember> out = new ArrayList<JavaMember>();
        String owner = k.getName();
        try {
            for (Method m : k.getDeclaredMethods()) {
                if (!Modifier.isPublic(m.getModifiers()) || m.isSynthetic() || m.isBridge()) continue;
                try {
                    out.add(method(m, owner));
                } catch (Throwable e) {
                    degraded[0] = true; // this member references something unloadable: skip it
                }
            }
        } catch (Throwable e) {
            degraded[0] = true;
            fromClassFile(k, true, out);
        }
        try {
            for (Field f : k.getDeclaredFields()) {
                if (!Modifier.isPublic(f.getModifiers()) || f.isSynthetic()) continue;
                try {
                    out.add(new JavaMember(f.getName(), JavaMember.Kind.FIELD, Modifier.isStatic(f.getModifiers()),
                            false, typeOf(f.getGenericType()), Collections.<TypeRef>emptyList(), null, owner, null,
                            display(f.getGenericType())));
                } catch (Throwable e) {
                    // skip
                }
            }
        } catch (Throwable e) {
            degraded[0] = true;
            fromClassFile(k, false, out);
        }
        try {
            for (Class<?> c : k.getDeclaredClasses()) {
                if (!Modifier.isPublic(c.getModifiers())) continue;
                out.add(new JavaMember(c.getSimpleName(), JavaMember.Kind.INNER_CLASS, true, false,
                        TypeRef.javaClass(c.getName()), Collections.<TypeRef>emptyList(), null, owner));
            }
        } catch (Throwable e) {
            // skip inner classes
        }
        if (own) {
            try {
                for (Constructor<?> c : k.getDeclaredConstructors()) {
                    if (!Modifier.isPublic(c.getModifiers()) || c.isSynthetic()) continue;
                    try {
                        out.add(constructor(c, owner));
                    } catch (Throwable e) {
                        // skip
                    }
                }
            } catch (Throwable e) {
                degraded[0] = true;
                fromClassFileCtors(k, out);
            }
        }
        return out;
    }

    private static JavaMember method(Method m, String owner) {
        Type[] gp = genericParams(m.getParameterTypes(), m.getGenericParameterTypes());
        return new JavaMember(m.getName(), JavaMember.Kind.METHOD, Modifier.isStatic(m.getModifiers()),
                m.isVarArgs(), returnType(m), types(gp), names(m.getParameters()), owner, display(gp),
                display(returnGeneric(m)));
    }

    private static Type returnGeneric(Method m) {
        try {
            return m.getGenericReturnType();
        } catch (Throwable e) {
            return m.getReturnType();
        }
    }

    private static TypeRef returnType(Method m) {
        try {
            return typeOf(m.getGenericReturnType());
        } catch (Throwable e) {
            return typeOf(m.getReturnType());
        }
    }

    private static JavaMember constructor(Constructor<?> c, String owner) {
        Type[] gp = genericParams(c.getParameterTypes(), c.getGenericParameterTypes());
        return new JavaMember(c.getDeclaringClass().getSimpleName(), JavaMember.Kind.CONSTRUCTOR, false,
                c.isVarArgs(), TypeRef.javaInstance(owner), types(gp), names(c.getParameters()), owner, display(gp),
                null);
    }

    /** Generic parameter types when they line up with the raw ones (inner-class ctors and enums don't). */
    private static Type[] genericParams(Class<?>[] raw, Type[] generic) {
        return generic.length == raw.length ? generic : raw;
    }

    private static List<TypeRef> types(Type[] ts) {
        List<TypeRef> out = new ArrayList<TypeRef>();
        for (Type t : ts) out.add(typeOf(t));
        return out;
    }

    private static List<String> names(Parameter[] ps) {
        List<String> out = new ArrayList<String>();
        for (Parameter p : ps) {
            if (!p.isNamePresent()) return null;
            out.add(p.getName());
        }
        return out;
    }

    // ---- types ----------------------------------------------------------

    private static List<String> display(Type[] ts) {
        List<String> out = new ArrayList<String>();
        for (Type t : ts) out.add(display(t));
        return out;
    }

    /** A type as written in Java source: {@code long}, {@code List<String>}, {@code E}, {@code Item[]}. */
    private static String display(Type t) {
        if (t instanceof Class) {
            Class<?> c = (Class<?>) t;
            return c.isArray() ? display(c.getComponentType()) + "[]" : c.getSimpleName();
        }
        if (t instanceof ParameterizedType) {
            ParameterizedType p = (ParameterizedType) t;
            List<String> args = new ArrayList<String>();
            for (Type a : p.getActualTypeArguments()) args.add(display(a));
            return display(p.getRawType()) + "<" + String.join(", ", args) + ">";
        }
        if (t instanceof GenericArrayType) return display(((GenericArrayType) t).getGenericComponentType()) + "[]";
        if (t instanceof TypeVariable) return ((TypeVariable<?>) t).getName();
        if (t instanceof WildcardType) {
            Type[] up = ((WildcardType) t).getUpperBounds();
            Type[] lo = ((WildcardType) t).getLowerBounds();
            if (lo.length > 0) return "? super " + display(lo[0]);
            return up.length == 0 || up[0] == Object.class ? "?" : "? extends " + display(up[0]);
        }
        return "Object";
    }

    static TypeRef typeOf(Type t) {
        if (t instanceof Class) {
            Class<?> c = (Class<?>) t;
            if (c.isArray()) return TypeRef.javaArray(typeOf(c.getComponentType()));
            if (c.isPrimitive()) return primitive(c);
            return TypeRef.javaInstance(c.getName());
        }
        if (t instanceof ParameterizedType) {
            ParameterizedType p = (ParameterizedType) t;
            Class<?> raw = (Class<?>) p.getRawType();
            TypeRef r = typeOf(raw);
            Type[] args = p.getActualTypeArguments();
            boolean container = Iterable.class.isAssignableFrom(raw) || Iterator.class.isAssignableFrom(raw)
                    || Enumeration.class.isAssignableFrom(raw) || Map.class.isAssignableFrom(raw);
            return container && args.length > 0 ? r.withElement(typeOf(args[0])) : r;
        }
        if (t instanceof GenericArrayType) return TypeRef.javaArray(typeOf(((GenericArrayType) t).getGenericComponentType()));
        Type[] bounds = t instanceof TypeVariable ? ((TypeVariable<?>) t).getBounds()
                : t instanceof WildcardType ? ((WildcardType) t).getUpperBounds() : new Type[0];
        if (bounds.length > 0 && bounds[0] != Object.class && !(bounds[0] instanceof TypeVariable)) return typeOf(bounds[0]);
        return TypeRef.unknown();
    }

    private static TypeRef primitive(Class<?> c) {
        if (c == void.class) return TypeRef.none();
        if (c == boolean.class) return TypeRef.pyInstance("builtins.bool");
        if (c == long.class) return TypeRef.pyInstance("builtins.long");
        if (c == float.class || c == double.class) return TypeRef.pyInstance("builtins.float");
        return TypeRef.pyInstance("builtins.int");
    }

    // ---- class-file fallback --------------------------------------------
    // When reflection on a class throws LinkageError (a signature mentions a class that is not on
    // the classpath), read the members straight from the class file; unresolvable types are UNKNOWN.

    private static final class Raw {
        int access;
        String name, desc;
        boolean method;
    }

    private static void fromClassFile(Class<?> k, boolean methods, List<JavaMember> out) {
        for (Raw r : readClassFile(k)) {
            if (r.method != methods || (r.access & 0x1) == 0 || (r.access & 0x1000) != 0 || (r.access & 0x40) != 0 && methods) continue;
            if (r.name.startsWith("<")) continue;
            boolean isStatic = (r.access & 0x8) != 0;
            ClassLoader cl = k.getClassLoader();
            if (methods) {
                List<TypeRef> ps = new ArrayList<TypeRef>();
                int end = parseParams(r.desc, cl, ps);
                out.add(new JavaMember(r.name, JavaMember.Kind.METHOD, isStatic, (r.access & 0x80) != 0,
                        descType(r.desc.substring(end), cl), ps, null, k.getName()));
            } else {
                out.add(new JavaMember(r.name, JavaMember.Kind.FIELD, isStatic, false, descType(r.desc, cl),
                        Collections.<TypeRef>emptyList(), null, k.getName()));
            }
        }
    }

    private static void fromClassFileCtors(Class<?> k, List<JavaMember> out) {
        for (Raw r : readClassFile(k)) {
            if (!r.method || !r.name.equals("<init>") || (r.access & 0x1) == 0 || (r.access & 0x1000) != 0) continue;
            List<TypeRef> ps = new ArrayList<TypeRef>();
            parseParams(r.desc, k.getClassLoader(), ps);
            out.add(new JavaMember(k.getSimpleName(), JavaMember.Kind.CONSTRUCTOR, false, (r.access & 0x80) != 0,
                    TypeRef.javaInstance(k.getName()), ps, null, k.getName()));
        }
    }

    /** Parses the {@code (...)} part of a method descriptor; returns the index just after the ')'. */
    private static int parseParams(String desc, ClassLoader cl, List<TypeRef> out) {
        int i = 1;
        while (desc.charAt(i) != ')') {
            int start = i;
            while (desc.charAt(i) == '[') i++;
            if (desc.charAt(i) == 'L') i = desc.indexOf(';', i);
            i++;
            out.add(descType(desc.substring(start, i), cl));
        }
        return i + 1;
    }

    private static TypeRef descType(String d, ClassLoader cl) {
        switch (d.charAt(0)) {
            case '[': {
                TypeRef e = descType(d.substring(1), cl);
                return e.kind == jythonls.core.types.TypeKind.UNKNOWN ? e : TypeRef.javaArray(e);
            }
            case 'V': return TypeRef.none();
            case 'Z': return primitive(boolean.class);
            case 'J': return primitive(long.class);
            case 'F': return primitive(float.class);
            case 'D': return primitive(double.class);
            case 'L': {
                String name = d.substring(1, d.length() - 1).replace('/', '.');
                try {
                    Class.forName(name, false, cl);
                    return TypeRef.javaInstance(name);
                } catch (Throwable e) {
                    return TypeRef.unknown();
                }
            }
            default: return primitive(int.class);
        }
    }

    private static List<Raw> readClassFile(Class<?> k) {
        List<Raw> out = new ArrayList<Raw>();
        String res = k.getName().replace('.', '/') + ".class";
        ClassLoader cl = k.getClassLoader();
        try (InputStream in = cl == null ? ClassLoader.getSystemResourceAsStream(res) : cl.getResourceAsStream(res)) {
            if (in == null) return out;
            DataInputStream d = new DataInputStream(new java.io.BufferedInputStream(in));
            d.readInt(); // magic
            d.readUnsignedShort();
            d.readUnsignedShort(); // versions
            int n = d.readUnsignedShort();
            String[] utf = new String[n];
            for (int i = 1; i < n; i++) {
                int tag = d.readUnsignedByte();
                switch (tag) {
                    case 1: utf[i] = d.readUTF(); break;
                    case 3: case 4: case 9: case 10: case 11: case 12: case 17: case 18: d.skipBytes(4); break;
                    case 5: case 6: d.skipBytes(8); i++; break;
                    case 7: case 8: case 16: case 19: case 20: d.skipBytes(2); break;
                    case 15: d.skipBytes(3); break;
                    default: return out;
                }
            }
            d.skipBytes(6); // access, this, super
            d.skipBytes(2 * d.readUnsignedShort()); // interfaces
            for (int pass = 0; pass < 2; pass++) { // fields, then methods
                int count = d.readUnsignedShort();
                for (int i = 0; i < count; i++) {
                    Raw r = new Raw();
                    r.method = pass == 1;
                    r.access = d.readUnsignedShort();
                    r.name = utf[d.readUnsignedShort()];
                    r.desc = utf[d.readUnsignedShort()];
                    int attrs = d.readUnsignedShort();
                    for (int a = 0; a < attrs; a++) {
                        d.skipBytes(2);
                        d.skipBytes(d.readInt());
                    }
                    out.add(r);
                }
            }
        } catch (IOException | RuntimeException e) {
            // truncated or odd class file: use what was read
        }
        return out;
    }
}
