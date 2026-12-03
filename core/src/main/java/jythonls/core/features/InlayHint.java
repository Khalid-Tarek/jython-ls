package jythonls.core.features;

/** A parameter name shown before a literal argument. */
public final class InlayHint {
    public final int line, col;
    /** {@code name:} */
    public final String label;

    public InlayHint(int line, int col, String label) {
        this.line = line;
        this.col = col;
        this.label = label;
    }
}
