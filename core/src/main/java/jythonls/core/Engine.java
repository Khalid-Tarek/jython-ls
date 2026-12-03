package jythonls.core;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import jythonls.core.features.VirtualDocs;
import jythonls.core.host.DocumentContext;
import jythonls.core.java.ClassIndex;
import jythonls.core.java.ClassSource;
import jythonls.core.java.DocSource;
import jythonls.core.java.DocSources;
import jythonls.core.java.JarClassSource;
import jythonls.core.java.JdkClassSource;
import jythonls.core.java.SourcesJar;
import jythonls.core.pylib.PyModules;

/**
 * Entry point for a host: owns the class index and module table (built once, shared) and caches
 * analyses per (uri, text, context). Safe for concurrent use.
 */
public final class Engine {
    private static final int CACHE_SIZE = 32;

    private final EngineConfig config;
    private ClassIndex classes;
    private PyModules modules;
    private final Map<String, String> virtual = new LinkedHashMap<String, String>(16, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, String> eldest) {
            return size() > CACHE_SIZE;
        }
    };
    private final Map<Key, Analysis> cache = new LinkedHashMap<Key, Analysis>(16, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<Key, Analysis> eldest) {
            return size() > CACHE_SIZE;
        }
    };

    public Engine(EngineConfig config) {
        this.config = config;
    }

    /** Parses, binds and caches; type inference runs the first time a result is asked for. Never throws. */
    public Analysis analyse(String uri, String text, DocumentContext ctx) {
        Key k = new Key(uri, text, ctx);
        synchronized (cache) {
            Analysis a = cache.get(k);
            if (a == null) {
                a = new Analysis(this, uri, text, ctx);
                cache.put(k, a);
            }
            return a;
        }
    }

    /**
     * Text of a read-only {@code jythonls:} document: {@code jythonls:/java/java/util/ArrayList.java} (real source
     * or a generated outline) or {@code jythonls:/lib/json/__init__.py}. Null when unknown; cached.
     */
    public String virtualDocument(String uri) {
        synchronized (virtual) {
            String t = virtual.get(uri);
            if (t != null) return t;
        }
        String t = VirtualDocs.render(this, uri);
        if (t != null) {
            synchronized (virtual) {
                virtual.put(uri, t);
            }
        }
        return t;
    }

    /** Java classes from the JDK, the classpath and host sources; the listing is built on first use. */
    public synchronized ClassIndex classes() {
        if (classes == null) {
            List<ClassSource> sources = new ArrayList<ClassSource>();
            if (config.includeJdk) sources.add(new JdkClassSource());
            if (!config.classpath.isEmpty()) {
                ClassLoader parent = ClassLoader.getSystemClassLoader().getParent();
                sources.add(new JarClassSource(config.classpath, parent));
            }
            sources.addAll(config.extraSources);
            List<SourcesJar> sourceJars = new ArrayList<SourcesJar>();
            for (java.io.File f : config.classpath) {
                SourcesJar sj = SourcesJar.forJar(f);
                if (sj != null) sourceJars.add(sj);
            }
            List<DocSource> docs = new ArrayList<DocSource>();
            for (java.io.File f : config.docPaths) docs.add(DocSources.open(f));
            if (config.includeJdk) {
                docs.add(DocSources.jdk(config.javaHome != null ? config.javaHome : new java.io.File(System.getProperty("java.home"))));
            }
            classes = new ClassIndex(sources, sourceJars, docs);
        }
        return classes;
    }

    public synchronized PyModules modules() {
        if (modules == null) modules = new PyModules(config.jythonHome);
        return modules;
    }

    public EngineConfig config() { return config; }

    private static final class Key {
        final String uri, text;
        final DocumentContext ctx;

        Key(String uri, String text, DocumentContext ctx) {
            this.uri = uri;
            this.text = text;
            this.ctx = ctx;
        }

        @Override
        public boolean equals(Object o) {
            if (!(o instanceof Key)) return false;
            Key k = (Key) o;
            return uri.equals(k.uri) && text.equals(k.text) && ctx.equals(k.ctx);
        }

        @Override
        public int hashCode() {
            return (uri.hashCode() * 31 + text.hashCode()) * 31 + ctx.hashCode();
        }
    }
}
