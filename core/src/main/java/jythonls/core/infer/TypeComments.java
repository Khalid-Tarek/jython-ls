package jythonls.core.infer;

import java.util.ArrayList;
import java.util.List;

/** Reading PEP 484 type comments ({@code # type: (A, B) -> C}, {@code # type: A}) out of source lines. */
final class TypeComments {
    private TypeComments() {}

    /** A type as written: a dotted name with optional bracketed arguments, or {@code ...}. */
    static final class Node {
        /** Dotted name; empty for a bracketed list such as the argument list of {@code Callable[[int], str]}. */
        String name = "";
        boolean ellipsis;
        int line, startCol, endCol;
        final List<Node> args = new ArrayList<Node>();
    }

    /** What follows {@code type:} in a comment: the text and where it starts. */
    static final class Comment {
        final String text;
        final int line, col;

        Comment(String text, int line, int col) {
            this.text = text;
            this.line = line;
            this.col = col;
        }
    }

    /** The {@code # type:} comment of a source line (never one inside a string), or null. */
    static Comment of(String lineText, int line) {
        if (lineText.indexOf("type:") < 0) return null;
        char quote = 0;
        for (int i = 0; i < lineText.length(); i++) {
            char c = lineText.charAt(i);
            if (quote != 0) {
                if (c == '\\') i++;
                else if (c == quote) quote = 0;
            } else if (c == '"' || c == '\'') {
                quote = c;
            } else if (c == '#') {
                int j = i + 1;
                while (j < lineText.length() && lineText.charAt(j) == ' ') j++;
                if (!lineText.startsWith("type:", j)) return null;
                j += 5;
                while (j < lineText.length() && lineText.charAt(j) == ' ') j++;
                String text = lineText.substring(j).replaceAll("\\s+$", "");
                return text.isEmpty() || text.startsWith("ignore") ? null : new Comment(text, line, j);
            }
        }
        return null;
    }

    /** The comment's start column in the line, for matching it to the argument written before it. */
    static int hashColumn(String lineText) {
        char quote = 0;
        for (int i = 0; i < lineText.length(); i++) {
            char c = lineText.charAt(i);
            if (quote != 0) {
                if (c == '\\') i++;
                else if (c == quote) quote = 0;
            } else if (c == '"' || c == '\'') {
                quote = c;
            } else if (c == '#') {
                return i;
            }
        }
        return -1;
    }

    /** {@code (A, B) -> C}: the argument types and the return type; null when it is not written that way. */
    static final class Signature {
        final List<Node> params = new ArrayList<Node>();
        Node returns;
    }

    static Signature signature(Comment c) {
        String s = c.text;
        if (!s.startsWith("(")) return null;
        int close = matching(s, 0);
        if (close < 0) return null;
        Signature sig = new Signature();
        int arrow = s.indexOf("->", close);
        if (arrow < 0) return null;
        String inner = s.substring(1, close);
        int start = 0, depth = 0;
        for (int i = 0; i <= inner.length(); i++) {
            char ch = i < inner.length() ? inner.charAt(i) : ',';
            if (ch == '[' || ch == '(') depth++;
            else if (ch == ']' || ch == ')') depth--;
            else if (ch == ',' && depth == 0) {
                String part = inner.substring(start, i);
                if (!part.trim().isEmpty()) {
                    int skip = 0;
                    while (skip < part.length() && (part.charAt(skip) == ' ' || part.charAt(skip) == '*')) skip++;
                    Node n = parse(part.substring(skip), c.line, c.col + 1 + start + skip);
                    sig.params.add(n == null ? ellipsis(c.line, c.col) : n);
                }
                start = i + 1;
            }
        }
        int rs = arrow + 2;
        while (rs < s.length() && s.charAt(rs) == ' ') rs++;
        sig.returns = parse(s.substring(rs), c.line, c.col + rs);
        return sig;
    }

    private static Node ellipsis(int line, int col) {
        Node n = new Node();
        n.ellipsis = true;
        n.line = line;
        n.startCol = n.endCol = col;
        return n;
    }

    private static int matching(String s, int open) {
        int depth = 0;
        for (int i = open; i < s.length(); i++) {
            if (s.charAt(i) == '(') depth++;
            else if (s.charAt(i) == ')' && --depth == 0) return i;
        }
        return -1;
    }

    /** One type, e.g. {@code java.util.List[str]}; null when the text is not a type (a string, a call, ...). */
    static Node parse(String text, int line, int col) {
        int[] p = {0};
        Node n = type(text, p, line, col);
        skipSpace(text, p);
        return n != null && p[0] >= text.length() ? n : null;
    }

    private static Node type(String s, int[] p, int line, int col) {
        skipSpace(s, p);
        Node n = new Node();
        n.line = line;
        n.startCol = col + p[0];
        if (s.startsWith("...", p[0])) {
            p[0] += 3;
            n.ellipsis = true;
            n.endCol = col + p[0];
            return n;
        }
        if (p[0] < s.length() && s.charAt(p[0]) == '[') { // a bare list of types
            if (!arguments(s, p, line, col, n)) return null;
            n.endCol = col + p[0];
            return n;
        }
        int start = p[0];
        while (p[0] < s.length() && (Character.isLetterOrDigit(s.charAt(p[0])) || s.charAt(p[0]) == '_' || s.charAt(p[0]) == '.')) p[0]++;
        n.name = s.substring(start, p[0]);
        if (n.name.isEmpty() || n.name.startsWith(".") || n.name.endsWith(".") || Character.isDigit(n.name.charAt(0))) return null;
        n.endCol = col + p[0];
        if (p[0] < s.length() && s.charAt(p[0]) == '[') {
            if (!arguments(s, p, line, col, n)) return null;
        }
        return n;
    }

    /** {@code [A, B]} starting at the bracket. */
    private static boolean arguments(String s, int[] p, int line, int col, Node into) {
        p[0]++; // [
        while (true) {
            Node a = type(s, p, line, col);
            if (a == null) return false;
            into.args.add(a);
            skipSpace(s, p);
            if (p[0] >= s.length()) return false;
            char c = s.charAt(p[0]++);
            if (c == ']') return true;
            if (c != ',') return false;
        }
    }

    private static void skipSpace(String s, int[] p) {
        while (p[0] < s.length() && s.charAt(p[0]) == ' ') p[0]++;
    }
}
