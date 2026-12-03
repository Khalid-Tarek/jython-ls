package jythonls.core.java;

import java.io.File;
import java.io.IOException;
import java.net.URI;
import java.nio.file.FileSystem;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.Enumeration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.ArrayList;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.stream.Stream;

/** The running JDK: {@code jrt:/} on 9+, {@code rt.jar} on 8. Internal packages are hidden. */
public class JdkClassSource implements ClassSource {
    private final Map<String, List<String>> index = new TreeMap<String, List<String>>();
    private final ClassLoader loader;

    public JdkClassSource() {
        // The parent of the app loader is the platform (9+) or extension (8) loader; both reach bootstrap.
        ClassLoader l = ClassLoader.getSystemClassLoader();
        loader = l.getParent() != null ? l.getParent() : l;
        try {
            scanJrt();
        } catch (Throwable t) {
            index.clear();
            scanRtJar();
        }
    }

    private void scanJrt() throws IOException {
        FileSystem fs = FileSystems.getFileSystem(URI.create("jrt:/"));
        Path modules = fs.getPath("/modules");
        try (Stream<Path> mods = Files.list(modules)) {
            for (Path mod : (Iterable<Path>) mods::iterator) {
                try (Stream<Path> walk = Files.walk(mod)) {
                    for (Path p : (Iterable<Path>) walk::iterator) {
                        String s = p.toString();
                        if (s.endsWith(".class")) {
                            String rel = s.substring(("/modules/" + mod.getFileName()).length() + 1);
                            if (!hidden(rel)) JarClassSource.add(rel, index);
                        }
                    }
                }
            }
        }
    }

    private void scanRtJar() {
        File rt = new File(System.getProperty("java.home"), "lib/rt.jar");
        if (!rt.isFile()) return;
        try (JarFile jar = new JarFile(rt)) {
            for (Enumeration<JarEntry> en = jar.entries(); en.hasMoreElements(); ) {
                String n = en.nextElement().getName();
                if (!hidden(n)) JarClassSource.add(n, index);
            }
        } catch (IOException e) {
            // no JDK listing; the index stays empty
        }
    }

    private static boolean hidden(String entry) {
        return entry.startsWith("jdk/internal/") || entry.startsWith("sun/") || entry.startsWith("META-INF/");
    }

    @Override
    public Set<String> packages() { return Collections.unmodifiableSet(index.keySet()); }

    @Override
    public List<String> classes(String pkg) {
        List<String> l = index.get(pkg);
        return l == null ? Collections.<String>emptyList() : new ArrayList<String>(l);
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
