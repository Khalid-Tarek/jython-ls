package jythonls.core.parse;

import java.util.List;
import java.util.Set;
import jythonls.core.Diagnostic;
import org.python.antlr.base.mod;

public final class ParsedModule {
    public final String uri;
    public final String text;
    public final mod ast;
    public final List<Diagnostic> syntaxErrors;
    public final Positions positions;
    /**
     * 0-based lines whose statement the parser repair replaced with a placeholder that only keeps
     * the names it bound (see {@link Parser}). Analyses must not take uses from these lines, and a
     * {@code def} on one has an unknown parameter list.
     */
    public final Set<Integer> repairedLines;

    ParsedModule(String uri, String text, mod ast, List<Diagnostic> syntaxErrors, Positions positions,
            Set<Integer> repairedLines) {
        this.uri = uri;
        this.text = text;
        this.ast = ast;
        this.syntaxErrors = syntaxErrors;
        this.positions = positions;
        this.repairedLines = repairedLines;
    }
}
