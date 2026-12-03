package jythonls.core.java;

import java.io.File;
import java.util.List;

/** Doc paths: what a {@code docPaths} entry or the JDK's own source zip turns into. */
public final class DocSources {
    private DocSources() {}

    /**
     * A {@code -sources.jar}, a JDK {@code src.zip}, a source directory, a {@code -javadoc.jar}, a Javadoc HTML zip
     * or a Javadoc HTML directory. Nothing is opened until a doc is asked for; a missing path just has no docs.
     */
    public static DocSource open(File path) {
        DocArchive archive = new DocArchive(path);
        return new Both(SourcesJar.of(archive), new HtmlDocs(archive));
    }

    /**
     * The JDK's own sources for {@code java.*} and {@code javax.*} classes: {@code <java.home>/lib/src.zip}, else
     * {@code <java.home>/src.zip}, else {@code <java.home>/../src.zip} (a Java 8 JRE inside a JDK). The first one
     * that exists is used, looked for on the first need.
     */
    public static DocSource jdk(File javaHome) {
        return new Jdk(javaHome);
    }

    /** Test hook: pages the HTML side of a doc path keeps parsed. */
    static int cachedPages(DocSource d) {
        return ((Both) d).html.cached();
    }

    private static final class Both implements DocSource {
        final SourcesJar src;
        final HtmlDocs html;

        Both(SourcesJar src, HtmlDocs html) {
            this.src = src;
            this.html = html;
        }

        @Override
        public String javadoc(String fqn, String member, List<String> types) {
            String d = src.javadoc(fqn, member, types);
            return d != null ? d : html.javadoc(fqn, member, types);
        }

        @Override
        public String classDoc(String fqn) {
            String d = src.classDoc(fqn);
            return d != null ? d : html.classDoc(fqn);
        }
    }

    private static final class Jdk implements DocSource {
        private final File home;
        private boolean looked;
        private DocSource found;

        Jdk(File home) { this.home = home; }

        private synchronized DocSource zip(String fqn) {
            if (!(fqn.startsWith("java.") || fqn.startsWith("javax."))) return null;
            if (!looked) {
                looked = true;
                if (home != null) {
                    File abs = home.getAbsoluteFile();
                    File parent = abs.getParentFile();
                    File[] candidates = {new File(abs, "lib/src.zip"), new File(abs, "src.zip"),
                            parent == null ? null : new File(parent, "src.zip")};
                    for (File c : candidates) {
                        if (c != null && c.isFile()) {
                            found = open(c);
                            break;
                        }
                    }
                }
            }
            return found;
        }

        @Override
        public String javadoc(String fqn, String member, List<String> types) {
            DocSource d = zip(fqn);
            return d == null ? null : d.javadoc(fqn, member, types);
        }

        @Override
        public String classDoc(String fqn) {
            DocSource d = zip(fqn);
            return d == null ? null : d.classDoc(fqn);
        }
    }
}
