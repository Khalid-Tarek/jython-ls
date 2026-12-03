package jythonls.core.parse;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class SyntaxMessagesTest {
    @Test
    void endOfLine() {
        assertEquals("unexpected end of line", SyntaxMessages.friendly("no viable alternative at input '\\n'"));
    }

    @Test
    void unexpectedToken() {
        assertEquals("unexpected 'foo'", SyntaxMessages.friendly("no viable alternative at input 'foo'"));
    }

    @Test
    void mismatchedInput() {
        assertEquals("unexpected ')', expected COLON",
                SyntaxMessages.friendly("mismatched input ')' expecting COLON"));
    }

    @Test
    void endOfFile() {
        assertEquals("unexpected end of file",
                SyntaxMessages.friendly("no viable alternative at input '<EOF>'"));
        assertEquals("unexpected end of file",
                SyntaxMessages.friendly("mismatched input '<EOF>' expecting COLON"));
    }

    @Test
    void otherMessagesPassThrough() {
        assertEquals("can't assign to literal", SyntaxMessages.friendly("can't assign to literal"));
        assertEquals("'(' was never closed", SyntaxMessages.friendly("'(' was never closed"));
    }
}
