package jythonls.core.features;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.regex.Pattern;
import jythonls.core.Analysis;
import jythonls.core.Range;

/**
 * Rename of Python names bound in the file and of attributes of classes defined in it. Never touches builtins,
 * host globals, Java members, stdlib module names or anything in a virtual document.
 * ponytail: keyword arguments at call sites ({@code f(a=1)}) are not renamed with the parameter {@code a}.
 */
public final class Rename {
    private static final Pattern IDENT = Pattern.compile("[A-Za-z_][A-Za-z0-9_]*");

    private Rename() {}

    /** The identifier range when it can be renamed, else null. */
    public static Range prepare(Analysis a, int line, int col) {
        References.Target t = References.target(a, line, col);
        return t != null && t.renameable ? t.at : null;
    }

    /** Never throws. */
    public static RenameResult rename(Analysis a, int line, int col, String newName) {
        try {
            References.Target t = References.target(a, line, col);
            if (t == null) return RenameResult.error("There is no renameable name at this position");
            if (!t.renameable) return RenameResult.error("Cannot rename '" + t.word + "': " + t.why);
            if (newName == null || !IDENT.matcher(newName).matches()) {
                return RenameResult.error("'" + newName + "' is not a valid Python 2 identifier");
            }
            if (Hovers.KEYWORDS.contains(newName)) return RenameResult.error("'" + newName + "' is a Python keyword");
            // uses on lines the parser had to repair are not known, so renaming could leave some behind
            Pattern word = Pattern.compile("(?<![A-Za-z0-9_])" + Pattern.quote(t.word) + "(?![A-Za-z0-9_])");
            String[] lines = a.parsed().text.replace("\r\n", "\n").replace('\r', '\n').split("\n", -1);
            for (int l : a.parsed().repairedLines) {
                if (l >= 0 && l < lines.length && word.matcher(lines[l]).find()) {
                    return RenameResult.error("Cannot rename '" + t.word + "': it is also used on line " + (l + 1)
                            + ", which has a syntax error");
                }
            }
            List<TextEdit> edits = new ArrayList<TextEdit>();
            for (Highlight h : t.hits) edits.add(new TextEdit(h.range, newName));
            Collections.sort(edits, new Comparator<TextEdit>() {
                @Override
                public int compare(TextEdit x, TextEdit y) {
                    return x.range.startLine != y.range.startLine ? x.range.startLine - y.range.startLine
                            : x.range.startCol - y.range.startCol;
                }
            });
            return new RenameResult(null, edits);
        } catch (RuntimeException | StackOverflowError e) {
            return RenameResult.error("Rename failed");
        }
    }

    /** The text with the edits applied; ranges are over the text with line ends normalised to {@code \n}. */
    public static String apply(String text, List<TextEdit> edits) {
        String t = text.startsWith("﻿") ? text.substring(1) : text;
        t = t.replace("\r\n", "\n").replace('\r', '\n');
        List<Integer> starts = new ArrayList<Integer>();
        starts.add(0);
        for (int i = t.indexOf('\n'); i >= 0; i = t.indexOf('\n', i + 1)) starts.add(i + 1);
        StringBuilder sb = new StringBuilder(t);
        for (int i = edits.size() - 1; i >= 0; i--) {
            Range r = edits.get(i).range;
            sb.replace(starts.get(r.startLine) + r.startCol, starts.get(r.endLine) + r.endCol, edits.get(i).newText);
        }
        return sb.toString();
    }
}
