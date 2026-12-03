package jythonls.core;

import java.util.Locale;

public final class Diagnostic {
    public final Range range;
    public final Severity severity;
    public final String code;
    public final String message;

    public Diagnostic(Range range, Severity severity, String code, String message) {
        this.range = range;
        this.severity = severity;
        this.code = code;
        this.message = message;
    }

    @Override
    public String toString() {
        return (range.startLine + 1) + ":" + (range.startCol + 1) + " "
                + severity.name().toLowerCase(Locale.ROOT) + " " + code + " " + message;
    }
}
