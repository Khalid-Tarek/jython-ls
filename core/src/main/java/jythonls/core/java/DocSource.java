package jythonls.core.java;

import java.util.List;

/** Javadoc for Java classes and their members, as Markdown. Implementations open their files lazily. */
public interface DocSource {
    /**
     * Doc of a method or constructor ({@code paramTypeSimpleNames} are the parameter types as written in Java, no
     * packages: {@code String}, {@code char[]}, {@code long}) or, with {@code null}, of a field. Null when the
     * member is undocumented or not found; never another overload's text.
     */
    String javadoc(String fqn, String member, List<String> paramTypeSimpleNames);

    /** Description of a class (binary name, {@code a.B$C} for nested), or null. */
    String classDoc(String fqn);
}
