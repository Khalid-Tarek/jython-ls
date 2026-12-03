package jythonls.core;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import jythonls.core.host.HostHook;
import jythonls.core.java.ClassSource;

public final class EngineConfig {
    /** Jars and class folders; analysed classes are never initialised. */
    public List<File> classpath = new ArrayList<File>();
    /** A Jython install folder or jython-standalone jar; null = builtin modules only. */
    public File jythonHome;
    public HostHook hook = HostHook.NONE;
    /** A host passes its own class sources here and an empty classpath. */
    public List<ClassSource> extraSources = new ArrayList<ClassSource>();
    public boolean includeJdk = true;
    /**
     * Where Javadoc comes from besides the {@code -sources.jar} next to each classpath jar: {@code -sources.jar}s,
     * a JDK {@code src.zip}, source directories, {@code -javadoc.jar}s, Javadoc HTML zips or directories. Opened
     * lazily, in order; without one that covers {@code java.*} the JDK's own {@code src.zip} is tried.
     */
    public List<File> docPaths = new ArrayList<File>();
    /** The JDK whose {@code src.zip} backs {@code java.*} docs; null = this JVM's {@code java.home}. */
    public File javaHome;
}
