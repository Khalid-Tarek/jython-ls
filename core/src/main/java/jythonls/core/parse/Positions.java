package jythonls.core.parse;

import java.util.ArrayList;
import java.util.List;
import jythonls.core.Range;
import org.python.antlr.PythonTree;
import org.python.antlr.ast.Attribute;
import org.python.antlr.ast.Call;

/**
 * Converts Jython parser positions (1-based line, char offset in line) into 0-based
 * {@link Range}s in UTF-16 code units. A leading BOM is dropped and every line break
 * ({@code \r\n}, {@code \r}, {@code \n}) counts as one, so line numbers match the
 * original text and columns are the same as in the original line.
 */
public final class Positions {
    private final String text;
    private final List<Integer> lineStarts = new ArrayList<Integer>();

    public Positions(String original) {
        this.text = normalize(original);
        lineStarts.add(0);
        for (int i = 0; i < text.length(); i++) {
            if (text.charAt(i) == '\n') lineStarts.add(i + 1);
        }
    }

    /** What the parser sees: no BOM, only {@code \n} line breaks. */
    static String normalize(String original) {
        String s = original.length() > 0 && original.charAt(0) == '﻿'
                ? original.substring(1) : original;
        return s.replace("\r\n", "\n").replace('\r', '\n');
    }

    /**
     * Start of the node to the end of its last character, if the parser recorded one (best effort
     * for compound nodes). Uses char offsets, the one position API common to Jython 2.7.1 and 2.7.4.
     */
    public Range range(PythonTree node) {
        int start = start(node);
        int stop = stop(node);
        return span(start, stop > start && stop <= text.length() ? stop : start);
    }

    /**
     * End offset of the node. The parser ends an attribute ({@code a.b}) where its value ends, so for
     * those the end is found by reading on past the dot and the attribute name.
     */
    private int stop(PythonTree node) {
        int stop = node.getCharStopIndex();
        if (node instanceof Call) return callStop((Call) node, stop);
        if (!(node instanceof Attribute)) return stop;
        Attribute at = (Attribute) node;
        int i = stop(at.getInternalValue());
        while (i < text.length() && (Character.isWhitespace(text.charAt(i)) || text.charAt(i) == ')')) i++;
        if (i >= text.length() || text.charAt(i) != '.') return stop;
        i++;
        while (i < text.length() && Character.isWhitespace(text.charAt(i))) i++;
        String name = at.getInternalAttr();
        return text.startsWith(name, i) ? i + name.length() : stop;
    }

    /**
     * The parser ends a call where its last child ends (the callee when there are no arguments), so the end is the
     * parenthesis that closes the argument list, found by matching brackets in the text.
     * ponytail: a triple-quoted string with brackets inside an argument can end the match early.
     */
    private int callStop(Call call, int stop) {
        int i = Math.max(stop(call.getInternalFunc()), 0);
        while (i < text.length() && Character.isWhitespace(text.charAt(i))) i++;
        if (i >= text.length() || text.charAt(i) != '(') return stop;
        int depth = 0;
        for (; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '"' || c == '\'') {
                for (i++; i < text.length() && text.charAt(i) != c && text.charAt(i) != '\n'; i++) {
                    if (text.charAt(i) == '\\') i++;
                }
            } else if (c == '#') {
                while (i < text.length() && text.charAt(i) != '\n') i++;
            } else if (c == '(' || c == '[' || c == '{') {
                depth++;
            } else if ((c == ')' || c == ']' || c == '}') && --depth == 0) {
                return i + 1;
            }
        }
        return stop;
    }

    /** First whole-word occurrence of {@code name} at or after the node's start. */
    public Range rangeOfName(PythonTree node, String name) {
        int from = start(node);
        for (int i = text.indexOf(name, from); i >= 0; i = text.indexOf(name, i + 1)) {
            int e = i + name.length();
            boolean startOk = i == 0 || !Character.isJavaIdentifierPart(text.charAt(i - 1));
            boolean endOk = e >= text.length() || !Character.isJavaIdentifierPart(text.charAt(e));
            if (startOk && endOk) return span(i, e);
        }
        return range(node);
    }

    /** Start offset of the node in the parsed text, clamped into it. */
    int start(PythonTree node) {
        return Math.min(Math.max(node.getCharStartIndex(), 0), text.length());
    }

    /** The whole text. */
    public Range all() {
        return span(0, text.length());
    }

    /** Position of a parser (line 1-based, col) pair; clamped into the text. */
    public Range point(int line1, int col) {
        int l = Math.min(Math.max(line1 - 1, 0), lineStarts.size() - 1);
        int c = Math.min(Math.max(col, 0), lineLength(l));
        return new Range(l, c, l, c);
    }

    private Range span(int start, int end) {
        int sl = lineOf(start), el = lineOf(end);
        return new Range(sl, start - lineStarts.get(sl), el, end - lineStarts.get(el));
    }

    private int offset(int line, int col) {
        int l = Math.min(line, lineStarts.size() - 1);
        return lineStarts.get(l) + Math.min(col, lineLength(l));
    }

    private int lineLength(int line) {
        int end = line + 1 < lineStarts.size() ? lineStarts.get(line + 1) - 1 : text.length();
        return end - lineStarts.get(line);
    }

    private int lineOf(int offset) {
        int lo = 0, hi = lineStarts.size() - 1;
        while (lo < hi) {
            int mid = (lo + hi + 1) >>> 1;
            if (lineStarts.get(mid) <= offset) lo = mid; else hi = mid - 1;
        }
        return lo;
    }
}
