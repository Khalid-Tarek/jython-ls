package jythonls.core.java;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;

/** Package and class names from every source, built once; members resolved lazily per class. */
public final class ClassIndex {
    private static final Object MISSING = new Object();

    private final List<ClassSource> sources;
    private final List<SourcesJar> sourceJars;
    private final List<DocSource> docSources;
    private final java.util.TreeSet<String> packages = new TreeSet<String>(); // every package and every parent prefix
    private final Set<String> jdkRoots = new TreeSet<String>();
    private final ConcurrentHashMap<String, Object> infos = new ConcurrentHashMap<String, Object>();

    private final ConcurrentHashMap<String, Integer> flags = new ConcurrentHashMap<String, Integer>();

    public ClassIndex(List<ClassSource> sources) {
        this(sources, Collections.<SourcesJar>emptyList());
    }

    /** @param sourceJars where parameter names and Javadoc come from, in order of precedence */
    public ClassIndex(List<ClassSource> sources, List<SourcesJar> sourceJars) {
        this(sources, sourceJars, Collections.<DocSource>emptyList());
    }

    /** @param docSources more Javadoc, consulted after the sources jars, in order */
    public ClassIndex(List<ClassSource> sources, List<SourcesJar> sourceJars, List<DocSource> docSources) {
        this.docSources = new ArrayList<DocSource>(docSources);
        this.sourceJars = new ArrayList<SourcesJar>(sourceJars);
        this.sources = new ArrayList<ClassSource>(sources);
        for (ClassSource s : sources) {
            for (String p : s.packages()) {
                if (s instanceof JdkClassSource) jdkRoots.add(p.indexOf('.') < 0 ? p : p.substring(0, p.indexOf('.')));
                for (String q = p; !q.isEmpty() && packages.add(q); ) {
                    int dot = q.lastIndexOf('.');
                    q = dot < 0 ? "" : q.substring(0, dot);
                }
            }
        }
    }

    /** The member with parameter names from the sources jars when it has none of its own. */
    public JavaMember withNames(JavaMember m) {
        if (m.paramNames != null || m.paramTypes.isEmpty()
                || (m.kind != JavaMember.Kind.METHOD && m.kind != JavaMember.Kind.CONSTRUCTOR)) {
            return m;
        }
        for (SourcesJar s : sourceJars) {
            List<String> names = s.paramNames(m.declaringClass, m.name, m.paramTypeNames());
            if (names != null) return m.withNames(names);
        }
        return m;
    }

    /** The real source text of a class from the sources jars, or null. */
    public String sourceText(String fqn) {
        for (SourcesJar s : sourceJars) {
            String t = s.text(fqn);
            if (t != null) return t;
        }
        return null;
    }

    /** Javadoc of a method, constructor or field from the sources jars, then the doc paths; null when there is none. */
    public String docs(JavaMember m) {
        boolean callable = m.kind == JavaMember.Kind.METHOD || m.kind == JavaMember.Kind.CONSTRUCTOR;
        if (!callable && m.kind != JavaMember.Kind.FIELD) return null;
        List<String> types = callable ? m.paramTypeNames() : null;
        for (SourcesJar s : sourceJars) {
            String d = s.javadoc(m.declaringClass, m.name, types);
            if (d != null) return d;
        }
        for (DocSource s : docSources) {
            String d = s.javadoc(m.declaringClass, m.name, types);
            if (d != null) return d;
        }
        return null;
    }

    /** Javadoc description of a class (binary name), or null. */
    public String classDoc(String fqn) {
        for (SourcesJar s : sourceJars) {
            String d = s.classDoc(fqn);
            if (d != null) return d;
        }
        for (DocSource s : docSources) {
            String d = s.classDoc(fqn);
            if (d != null) return d;
        }
        return null;
    }

    /** Access flags of a top-level class from its class file (no class loading), cached; falls back to loading. */
    public int accessFlags(String fqn) {
        Integer f = flags.get(fqn);
        if (f == null) {
            int v = -1;
            for (ClassSource s : sources) {
                v = s.accessFlags(fqn);
                if (v >= 0) break;
            }
            if (v < 0) {
                JavaClassInfo ci = classInfo(fqn);
                v = ci == null ? 0 : (ci.isPublic() ? 1 : 0) | (ci.isInterface ? 0x200 : 0);
            }
            f = v;
            flags.put(fqn, f);
        }
        return f;
    }

    public boolean isPackage(String name) { return packages.contains(name); }

    /** True when the JDK itself has packages under {@code root} (so other jars may add more). */
    public boolean jdkHasRoot(String root) { return jdkRoots.contains(root); }

    /** Whether a value of class {@code arg} fits a parameter of class {@code param}; true when either is unknown. */
    public boolean isAssignable(String param, String arg) {
        JavaClassInfo p = classInfo(param), a = classInfo(arg);
        return p == null || a == null || a.isAssignableTo(p);
    }

    /** Direct child package names of {@code prefix} ({@code ""} = top level). */
    public List<String> subPackages(String prefix) {
        String start = prefix.isEmpty() ? "" : prefix + ".";
        Set<String> out = new TreeSet<String>();
        for (String p : packages.tailSet(start)) {
            if (!p.startsWith(start)) break;
            String rest = p.substring(start.length());
            if (rest.isEmpty()) continue;
            int dot = rest.indexOf('.');
            out.add(dot < 0 ? rest : rest.substring(0, dot));
        }
        return new ArrayList<String>(out);
    }

    public List<String> classesIn(String pkg) {
        Set<String> out = new TreeSet<String>();
        for (ClassSource s : sources) out.addAll(s.classes(pkg));
        return Collections.unmodifiableList(new ArrayList<String>(out));
    }

    /** Class info for a binary name ({@code a.B$C}); also accepts {@code a.B.C}. Null if unknown. */
    public JavaClassInfo classInfo(String fqn) {
        Object o = infos.get(fqn);
        if (o == null) {
            Class<?> c = load(fqn);
            for (String n = fqn; c == null && n.indexOf('.') >= 0; ) {
                int dot = n.lastIndexOf('.');
                n = n.substring(0, dot) + "$" + n.substring(dot + 1);
                c = load(n);
            }
            o = c == null ? MISSING : new JavaClassInfo(c);
            Object prev = infos.putIfAbsent(fqn, o);
            if (prev != null) o = prev;
        }
        return o == MISSING ? null : (JavaClassInfo) o;
    }

    private Class<?> load(String fqn) {
        for (ClassSource s : sources) {
            Class<?> c = s.load(fqn);
            if (c != null) return c;
        }
        return null;
    }
}
