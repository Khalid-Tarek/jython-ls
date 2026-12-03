package jythonls.core.lint;

import java.util.HashSet;
import java.util.Set;

public final class LintOptions {
    /** Names the host injects into every script (never reported as undefined). */
    public Set<String> globals = new HashSet<String>();
    /** Report unused imports and unused local variables as hints. */
    public boolean unusedHints = true;
}
