package jythonls.core.java;

import java.util.List;
import java.util.Set;

/** A place Java classes come from: a classpath, the JDK, or a host. */
public interface ClassSource {
    Set<String> packages();

    /** Simple names of top-level classes in {@code pkg}. */
    List<String> classes(String pkg);

    /** Loads without initialising; null when the class can't be loaded. Never throws. */
    Class<?> load(String fqn);

    /** Access flags of a top-level class read from its class file without loading it; -1 when unknown. */
    default int accessFlags(String fqn) { return -1; }
}
