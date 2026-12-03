package jythonls.core;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class DiagnosticTest {
    @Test
    void toStringIsOneBased() {
        Diagnostic d = new Diagnostic(new Range(0, 4, 0, 5), Severity.ERROR, "syntax", "bad");
        assertEquals("1:5 error syntax bad", d.toString());
    }
}
