package jythonls.core.features;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;
import jythonls.core.Analysis;
import jythonls.core.java.ClassIndex;
import jythonls.core.types.TypeKind;
import jythonls.core.types.TypeRef;

/** Signature help for the call whose parentheses enclose the cursor. */
public final class Signatures {
    private Signatures() {}

    private static final Set<String> KEYWORDS = new HashSet<String>(Arrays.asList("and", "assert", "del", "elif", "else",
            "exec", "for", "from", "global", "if", "import", "in", "is", "lambda", "not", "or", "print", "raise",
            "return", "while", "with", "yield", "except", "as"));
    private static final Pattern INT = Pattern.compile("[-+]?\\d+");
    private static final Pattern LONG = Pattern.compile("[-+]?\\d+[lL]");
    private static final Pattern FLOAT = Pattern.compile("[-+]?(\\d+\\.\\d*|\\.\\d+|\\d+)([eE][-+]?\\d+)?");

    /** An open bracket and where each of its arguments starts. */
    private static final class Frame {
        final char ch;
        final int line, col;
        final List<int[]> argStarts = new ArrayList<int[]>();

        Frame(char ch, int line, int col) {
            this.ch = ch;
            this.line = line;
            this.col = col;
            argStarts.add(new int[] {line, col + 1});
        }
    }

    /** Never throws; null when the cursor is not inside the parentheses of a call that can be resolved. */
    public static SignatureHelp help(Analysis a, int line, int col) {
        try {
            return compute(a, line, col);
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static SignatureHelp compute(Analysis a, int line, int col) {
        String[] lines = a.parsed().text.replace("\r\n", "\n").replace('\r', '\n').split("\n", -1);
        line = Math.max(0, Math.min(line, lines.length - 1));
        col = Math.max(0, Math.min(col, lines[line].length()));
        List<Frame> stack = new ArrayList<Frame>();
        if (!scan(lines, line, col, stack)) return null;

        Frame call = null;
        for (int i = stack.size() - 1; i >= 0 && call == null; i--) {
            Frame f = stack.get(i);
            if (f.ch == '(' && isCall(lines[f.line], f.col)) call = f;
        }
        if (call == null) return null;

        String head = lines[call.line].substring(0, call.col);
        int end = head.length();
        while (end > 0 && head.charAt(end - 1) == ' ') end--;
        int start = end;
        while (start > 0 && isIdent(head.charAt(start - 1))) start--;
        String name = head.substring(start, end);
        if (name.isEmpty()) return null;

        List<Callables.Overload> overloads;
        if (start > 0 && head.charAt(start - 1) == '.') {
            TypeRef recv = Completer.typeBefore(a, call.line, call.col, start - 1);
            if (recv.kind == TypeKind.UNKNOWN) return null;
            overloads = Callables.resolve(a, recv, name, null);
        } else {
            overloads = Callables.resolve(a, null, name, Completer.typeBefore(a, call.line, call.col, end));
        }
        if (overloads.isEmpty()) return null;

        int argIndex = call.argStarts.size() - 1;
        List<TypeRef> argTypes = new ArrayList<TypeRef>();
        for (int i = 0; i <= argIndex; i++) {
            int[] from = call.argStarts.get(i);
            int[] to = i < argIndex ? new int[] {call.argStarts.get(i + 1)[0], call.argStarts.get(i + 1)[1] - 1}
                    : new int[] {line, col};
            argTypes.add(literalType(a, text(lines, from, to), line, col));
        }

        SignatureHelp h = new SignatureHelp();
        for (Callables.Overload o : overloads) {
            SignatureHelp.Sig s = new SignatureHelp.Sig();
            s.label = o.label;
            s.doc = o.doc;
            s.params.addAll(o.params);
            h.signatures.add(s);
        }
        h.activeParameter = argIndex;
        h.activeSignature = active(a.engine().classes(), overloads, argTypes, argIndex);
        return h;
    }

    private static int active(ClassIndex index, List<Callables.Overload> overloads, List<TypeRef> argTypes, int argIndex) {
        int firstRoom = -1;
        for (int i = 0; i < overloads.size(); i++) {
            Callables.Overload o = overloads.get(i);
            if (o.params.size() <= argIndex && !o.varargs) continue;
            if (firstRoom < 0) firstRoom = i;
            boolean fits = true;
            for (int j = 0; j < argTypes.size() && o.types != null && fits; j++) {
                int p = Math.min(j, o.types.size() - 1);
                if (p >= 0 && (j < o.types.size() || o.varargs)) fits = Callables.compatible(index, argTypes.get(j), o.types.get(p));
            }
            if (fits) return i;
        }
        return Math.max(firstRoom, 0);
    }

    /** Fills the bracket stack at the cursor; false when the cursor is in a comment. */
    private static boolean scan(String[] lines, int line, int col, List<Frame> stack) {
        char quote = 0;
        boolean triple = false;
        for (int l = 0; l <= line; l++) {
            String t = lines[l];
            int end = l == line ? col : t.length();
            for (int c = 0; c < end; c++) {
                char ch = t.charAt(c);
                if (quote != 0) {
                    if (ch == '\\') c++;
                    else if (ch == quote && (!triple || t.startsWith(String.valueOf(new char[] {quote, quote, quote}), c))) {
                        quote = 0;
                        if (triple) c += 2;
                    }
                } else if (ch == '#') {
                    if (l == line) return false;
                    break;
                } else if (ch == '"' || ch == '\'') {
                    quote = ch;
                    triple = t.startsWith(String.valueOf(new char[] {ch, ch, ch}), c);
                    if (triple) c += 2;
                } else if (ch == '(' || ch == '[' || ch == '{') {
                    stack.add(new Frame(ch, l, c));
                } else if (ch == ')' || ch == ']' || ch == '}') {
                    if (!stack.isEmpty()) stack.remove(stack.size() - 1);
                } else if (ch == ',' && !stack.isEmpty()) {
                    stack.get(stack.size() - 1).argStarts.add(new int[] {l, c + 1});
                }
            }
            if (quote != 0 && !triple) quote = 0; // single-quoted strings end at the line break
        }
        return true;
    }

    /** A '(' directly after a name, a closing bracket or a string is a call; after an operator or keyword it groups. */
    private static boolean isCall(String line, int parenCol) {
        int i = parenCol;
        while (i > 0 && line.charAt(i - 1) == ' ') i--;
        if (i == 0) return false;
        char p = line.charAt(i - 1);
        if (p == ')' || p == ']') return true;
        if (!isIdent(p)) return false;
        int s = i;
        while (s > 0 && isIdent(line.charAt(s - 1))) s--;
        return !KEYWORDS.contains(line.substring(s, i)) && !Character.isDigit(line.charAt(s));
    }

    private static String text(String[] lines, int[] from, int[] to) {
        StringBuilder sb = new StringBuilder();
        for (int l = from[0]; l <= to[0]; l++) {
            int s = l == from[0] ? from[1] : 0;
            int e = l == to[0] ? to[1] : lines[l].length();
            if (e > s) sb.append(lines[l], s, e);
            sb.append(' ');
        }
        return sb.toString().trim();
    }

    static TypeRef literalType(Analysis a, String t, int line, int col) {
        if (t.isEmpty()) return TypeRef.unknown();
        char c = t.charAt(0);
        if (c == '"' || c == '\'' || (t.length() > 1 && (c == 'u' || c == 'r') && (t.charAt(1) == '"' || t.charAt(1) == '\''))) {
            return TypeRef.pyInstance("builtins.str");
        }
        if (INT.matcher(t).matches()) return TypeRef.pyInstance("builtins.int");
        if (LONG.matcher(t).matches()) return TypeRef.pyInstance("builtins.long");
        if (FLOAT.matcher(t).matches()) return TypeRef.pyInstance("builtins.float");
        if (t.equals("None")) return TypeRef.none();
        if (t.equals("True") || t.equals("False")) return TypeRef.pyInstance("builtins.bool");
        if (t.matches("[A-Za-z_]\\w*")) return a.typeOfName(t, line, col);
        return TypeRef.unknown();
    }

    private static boolean isIdent(char c) {
        return Character.isLetterOrDigit(c) || c == '_';
    }
}
