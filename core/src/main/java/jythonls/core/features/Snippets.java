package jythonls.core.features;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import jythonls.core.host.Snippet;

/** Generic statement snippets (LSP snippet syntax), offered only where a statement can start. */
public final class Snippets {
    private Snippets() {}

    private static final List<Snippet> GENERIC;

    static {
        List<Snippet> l = new ArrayList<Snippet>();
        l.add(new Snippet("for", "for loop", "for ${1:item} in ${2:items}:\n    ${0:pass}"));
        l.add(new Snippet("while", "while loop", "while ${1:condition}:\n    ${0:pass}"));
        l.add(new Snippet("if", "if statement", "if ${1:condition}:\n    ${0:pass}"));
        l.add(new Snippet("try/except", "try with except", "try:\n    ${1:pass}\nexcept ${2:Exception}, ${3:e}:\n    ${0:raise}"));
        l.add(new Snippet("try/finally", "try with finally", "try:\n    ${1:pass}\nfinally:\n    ${0:pass}"));
        l.add(new Snippet("def", "function definition", "def ${1:name}(${2:args}):\n    ${0:pass}"));
        l.add(new Snippet("class", "class definition", "class ${1:Name}(${2:object}):\n    ${0:pass}"));
        l.add(new Snippet("with", "with statement", "with ${1:expr} as ${2:name}:\n    ${0:pass}"));
        l.add(new Snippet("ifmain", "if __name__ == \"__main__\"", "if __name__ == \"__main__\":\n    ${0:main()}"));
        GENERIC = Collections.unmodifiableList(l);
    }

    public static List<Snippet> generic() { return GENERIC; }
}
