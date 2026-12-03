package jythonls.core.java;

import java.io.File;
import java.io.IOException;
import java.net.URL;
import java.net.URLClassLoader;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;

/** Jars and class folders: lists by entry names, loads through a private class loader. */
public class JarClassSource implements ClassSource {
    private final Map<String, List<String>> index = new TreeMap<String, List<String>>();
    private final ClassLoader loader;

    public JarClassSource(List<File> jarsAndDirs, ClassLoader parent) {
        List<URL> urls = new ArrayList<URL>();
        for (File f : jarsAndDirs) {
            try {
                urls.add(f.toURI().toURL());
                if (f.isDirectory()) scanDir(f, "");
                else if (f.isFile()) scanJar(f);
            } catch (IOException e) {
                // unreadable entry: skip, one bad jar must not break the rest
            }
        }
        loader = new URLClassLoader(urls.toArray(new URL[0]), parent);
    }

    private void scanJar(File f) throws IOException {
        JarFile jar = new JarFile(f);
        try {
            for (Enumeration<JarEntry> en = jar.entries(); en.hasMoreElements(); ) {
                String n = en.nextElement().getName();
                if (!n.startsWith("META-INF/")) add(n, index);
            }
        } finally {
            jar.close();
        }
    }

    private void scanDir(File dir, String prefix) {
        File[] kids = dir.listFiles();
        if (kids == null) return;
        for (File k : kids) {
            if (k.isDirectory()) scanDir(k, prefix + k.getName() + "/");
            else add(prefix + k.getName(), index);
        }
    }

    /** Records a {@code a/b/C.class} entry; nested, module and package-info classes are skipped. */
    static void add(String entry, Map<String, List<String>> index) {
        if (!entry.endsWith(".class")) return;
        int slash = entry.lastIndexOf('/');
        String simple = entry.substring(slash + 1, entry.length() - 6);
        if (simple.indexOf('$') >= 0 || simple.equals("module-info") || simple.equals("package-info")) return;
        String pkg = slash < 0 ? "" : entry.substring(0, slash).replace('/', '.');
        List<String> l = index.get(pkg);
        if (l == null) index.put(pkg, l = new ArrayList<String>());
        if (!l.contains(simple)) l.add(simple);
    }

    @Override
    public Set<String> packages() { return Collections.unmodifiableSet(index.keySet()); }

    @Override
    public List<String> classes(String pkg) {
        List<String> l = index.get(pkg);
        return l == null ? Collections.<String>emptyList() : l;
    }

    @Override
    public Class<?> load(String fqn) {
        try {
            return Class.forName(fqn, false, loader);
        } catch (Throwable t) {
            return null;
        }
    }

    @Override
    public int accessFlags(String fqn) {
        return ClassFiles.accessFlags(loader.getResourceAsStream(fqn.replace('.', '/') + ".class"));
    }
}
