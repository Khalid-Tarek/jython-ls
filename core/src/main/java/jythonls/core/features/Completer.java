package jythonls.core.features;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import jythonls.core.Analysis;
import jythonls.core.Diagnostic;
import jythonls.core.Range;
import jythonls.core.host.CallSite;
import jythonls.core.host.HostHook;
import jythonls.core.host.Snippet;
import jythonls.core.java.ClassIndex;
import jythonls.core.java.JavaClassInfo;
import jythonls.core.java.JavaMember;
import jythonls.core.model.Builtins;
import jythonls.core.model.Scope;
import jythonls.core.model.ScopeKind;
import jythonls.core.model.Symbol;
import jythonls.core.model.SymbolKind;
import jythonls.core.pylib.PyBuiltinTypes;
import jythonls.core.pylib.PyMember;
import jythonls.core.pylib.PyModuleInfo;
import jythonls.core.pylib.PyModules;
import jythonls.core.types.TypeKind;
import jythonls.core.types.TypeRef;

/**
 * Context-aware completion. The context comes from the text before the cursor (it is usually not
 * valid Python while typing); types come from an analysis of a repaired copy of the document in
 * which the cursor's line is cut at the cursor, a placeholder identifier stands where the name is
 * being typed, and open brackets are closed. The copy is a separate {@link Analysis}, so the
 * placeholder never shows up in the results or diagnostics of the real one.
 */
public final class Completer {
    private static final String PLACEHOLDER = "__jls__";
    private static final Pattern IMPORT = Pattern.compile("^\\s*import\\s+(.*)$");
    private static final Pattern FROM_MODULE = Pattern.compile("^\\s*from\\s+([\\w.]*)$");
    private static final Pattern FROM_IMPORT = Pattern.compile("^\\s*from\\s+([\\w.]+)\\s+import(?:\\s+|\\s*\\()(.*)$");
    private static final Pattern FROM_OPEN = Pattern.compile("^\\s*from\\s+([\\w.]+)\\s+import\\s*$");
    private static final Pattern IMPORT_WORD = Pattern.compile("^\\s*(from|import)\\b.*");

    private static final List<String> STATEMENT_KEYWORDS = Arrays.asList("and", "as", "assert", "break", "class",
            "continue", "def", "del", "elif", "else", "except", "exec", "finally", "for", "from", "global", "if",
            "import", "in", "is", "lambda", "not", "or", "pass", "print", "raise", "return", "try", "while", "with",
            "yield", "None", "True", "False");
    private static final List<String> EXPRESSION_KEYWORDS = Arrays.asList("not", "and", "or", "in", "is", "lambda",
            "None", "True", "False", "if", "else");

    // sortText groups
    private static final char LOCAL = '0', ENCLOSING = '1', MODULE = '2', HOST = '3', BUILTIN = '4', KEYWORD = '5',
            SNIPPET = '6';

    private final Analysis analysis;
    private final int line, col;
    private final String[] lines;
    private final String cur;
    private final String prefixText;
    private final ClassIndex classes;
    private final PyModules modules;
    private final HostHook hook;

    private Completer(Analysis a, int line, int col) {
        this.analysis = a;
        this.lines = a.parsed().text.replace("\r\n", "\n").replace('\r', '\n').split("\n", -1);
        this.line = Math.max(0, Math.min(line, lines.length - 1));
        this.cur = lines[this.line];
        this.col = Math.max(0, Math.min(col, cur.length()));
        this.prefixText = cur.substring(0, this.col);
        this.classes = a.engine().classes();
        this.modules = a.engine().modules();
        this.hook = a.engine().config().hook;
    }

    /** Proposals at a 0-based position. Never throws; unknown context gives an empty list. */
    public static List<CompletionItem> complete(Analysis a, int line, int col) {
        try {
            List<CompletionItem> out = new Completer(a, line, col).run();
            Collections.sort(out, new Comparator<CompletionItem>() {
                public int compare(CompletionItem x, CompletionItem y) {
                    int c = key(x).compareTo(key(y));
                    return c != 0 ? c : x.label.compareTo(y.label);
                }

                private String key(CompletionItem i) {
                    return i.sortText == null ? i.label.toLowerCase(Locale.ROOT) : i.sortText;
                }
            });
            return out;
        } catch (RuntimeException e) {
            return new ArrayList<CompletionItem>();
        } catch (StackOverflowError e) {
            return new ArrayList<CompletionItem>();
        }
    }

    /**
     * Type of the expression ending at column {@code cut} of {@code line}, where that line is cut at
     * {@code cursorCol} (a half-typed call): analysed on the repaired copy used for completion.
     */
    static TypeRef typeBefore(Analysis a, int line, int cursorCol, int cut) {
        Completer c = new Completer(a, line, cursorCol);
        int at = Math.min(cut, c.prefixText.length());
        return c.analysisFor(c.prefixText.substring(0, at), c.scan()).typeAt(c.line, at);
    }

    // ---- lexical scan ----------------------------------------------------

    private static final class Bracket {
        final char ch;
        final int line, col;

        Bracket(char ch, int line, int col) {
            this.ch = ch;
            this.line = line;
            this.col = col;
        }
    }

    private static final class Scan {
        boolean inComment, inString, triple;
        int strCol = -1, strLine = -1;
        List<Bracket> stack = new ArrayList<Bracket>();
        List<Bracket> lineStart = new ArrayList<Bracket>();
    }

    /** Brackets, strings and comments from the start of the text to the cursor. */
    private Scan scan() {
        Scan s = new Scan();
        char quote = 0;
        for (int l = 0; l <= line; l++) {
            if (l == line) s.lineStart = new ArrayList<Bracket>(s.stack);
            String text = lines[l];
            int end = l == line ? col : text.length();
            for (int c = 0; c < end; c++) {
                char ch = text.charAt(c);
                if (s.inString) {
                    if (ch == '\\') {
                        c++;
                    } else if (s.triple) {
                        if (ch == quote && text.startsWith(String.valueOf(quote).concat(String.valueOf(quote))
                                .concat(String.valueOf(quote)), c) && c + 3 <= end) {
                            s.inString = false;
                            c += 2;
                        }
                    } else if (ch == quote) {
                        s.inString = false;
                    }
                    continue;
                }
                if (ch == '#') {
                    if (l == line) s.inComment = true;
                    break;
                }
                if (ch == '"' || ch == '\'') {
                    quote = ch;
                    s.inString = true;
                    s.triple = text.startsWith("" + ch + ch + ch, c);
                    s.strLine = l;
                    s.strCol = c;
                    if (s.triple) c += 2;
                } else if (ch == '(' || ch == '[' || ch == '{') {
                    s.stack.add(new Bracket(ch, l, c));
                } else if ((ch == ')' || ch == ']' || ch == '}') && !s.stack.isEmpty()) {
                    s.stack.remove(s.stack.size() - 1);
                }
            }
            if (l < line && s.inString && !s.triple) s.inString = false; // single-line strings end at the line break
        }
        return s;
    }

    /** Closers for the brackets still open after {@code fragment}, starting from {@code base}. */
    private static String closers(String fragment, List<Bracket> base) {
        List<Character> stack = new ArrayList<Character>();
        for (Bracket b : base) stack.add(b.ch);
        char quote = 0;
        boolean inStr = false;
        for (int c = 0; c < fragment.length(); c++) {
            char ch = fragment.charAt(c);
            if (inStr) {
                if (ch == '\\') c++;
                else if (ch == quote) inStr = false;
                continue;
            }
            if (ch == '#') break;
            if (ch == '"' || ch == '\'') {
                quote = ch;
                inStr = true;
            } else if (ch == '(' || ch == '[' || ch == '{') {
                stack.add(ch);
            } else if ((ch == ')' || ch == ']' || ch == '}') && !stack.isEmpty()) {
                stack.remove(stack.size() - 1);
            }
        }
        StringBuilder sb = new StringBuilder();
        for (int i = stack.size() - 1; i >= 0; i--) sb.append(stack.get(i) == '(' ? ')' : stack.get(i) == '[' ? ']' : '}');
        return sb.toString();
    }

    private static int indent(String s) {
        int i = 0;
        while (i < s.length() && (s.charAt(i) == ' ' || s.charAt(i) == '\t')) i++;
        return i;
    }

    // ---- repaired copy of the document ------------------------------------

    /**
     * Analysis of the document with the cursor line replaced by {@code fragment} and its brackets
     * closed. An earlier line that left a bracket open is closed too when the cursor line starts a
     * new statement (it is not indented deeper than that bracket's line).
     */
    private Analysis repaired(String fragment, Scan scan) {
        Analysis first = null;
        for (int attempt = 0; attempt < 2; attempt++) {
            List<String> ls = new ArrayList<String>(Arrays.asList(lines));
            List<Bracket> base = scan.lineStart;
            if (!base.isEmpty() && indent(cur) <= indent(lines[base.get(0).line])) {
                Bracket inner = base.get(base.size() - 1);
                String all = closers("", base);
                ls.set(inner.line, insertBeforeComment(ls.get(inner.line), all));
                base = new ArrayList<Bracket>();
            }
            String work = fragment + closers(fragment, base);
            if (attempt == 1) work += ":\n" + cur.substring(0, indent(cur)) + "    pass"; // a compound header
            ls.set(line, work);
            StringBuilder text = new StringBuilder();
            for (int i = 0; i < ls.size(); i++) {
                if (i > 0) text.append('\n');
                text.append(ls.get(i));
            }
            Analysis a = analysis.engine().analyse(analysis.parsed().uri + "#completion", text.toString(),
                    analysis.context());
            if (first == null) first = a;
            boolean broken = false;
            for (Diagnostic d : a.parsed().syntaxErrors) broken |= d.range.startLine == line;
            if (!broken) return a;
        }
        return first;
    }

    private static String insertBeforeComment(String s, String closers) {
        char quote = 0;
        boolean inStr = false;
        for (int c = 0; c < s.length(); c++) {
            char ch = s.charAt(c);
            if (inStr) {
                if (ch == '\\') c++;
                else if (ch == quote) inStr = false;
            } else if (ch == '"' || ch == '\'') {
                quote = ch;
                inStr = true;
            } else if (ch == '#') {
                return s.substring(0, c) + closers + " " + s.substring(c);
            }
        }
        return s + closers;
    }

    /** The document itself when it parses and the cursor is inside an existing statement, else a repaired copy. */
    private Analysis analysisFor(String fragment, Scan scan) {
        if (analysis.parsed().syntaxErrors.isEmpty() && !cur.trim().isEmpty()) return analysis;
        return repaired(fragment, scan);
    }

    // ---- driver -----------------------------------------------------------

    private List<CompletionItem> run() {
        Scan scan = scan();
        if (scan.inComment) return new ArrayList<CompletionItem>();
        if (scan.inString) return scan.triple || scan.strLine != line ? new ArrayList<CompletionItem>() : stringArgument(scan);

        String p = prefixText;
        if (!scan.lineStart.isEmpty()) { // continuation line of "from a.b import (X,\n    Y"
            Bracket b = scan.lineStart.get(scan.lineStart.size() - 1);
            Matcher open = FROM_OPEN.matcher(lines[b.line].substring(0, b.col));
            if (b.ch == '(' && open.matches()) return fromImportNames(open.group(1), tail(p));
        }
        Matcher m = FROM_IMPORT.matcher(p);
        if (m.matches()) return fromImportNames(m.group(1), tail(m.group(2)));
        m = FROM_MODULE.matcher(p);
        if (m.matches()) return moduleNames(m.group(1), false);
        m = IMPORT.matcher(p);
        if (m.matches()) return moduleNames(tail(m.group(1)), true);
        if (IMPORT_WORD.matcher(p).matches()) return new ArrayList<CompletionItem>();

        int identStart = p.length();
        while (identStart > 0 && isIdent(p.charAt(identStart - 1))) identStart--;
        String ident = p.substring(identStart);
        String before = p.substring(0, identStart);
        if (before.endsWith(".")) {
            if (!ident.isEmpty() && Character.isDigit(ident.charAt(0))) return new ArrayList<CompletionItem>();
            return members(scan, before.length() - 1, ident);
        }
        if (!ident.isEmpty() && Character.isDigit(ident.charAt(0))) return new ArrayList<CompletionItem>();
        return names(scan, before, ident);
    }

    private static boolean isIdent(char c) {
        return Character.isLetterOrDigit(c) || c == '_';
    }

    /** Text after the last comma or opening parenthesis of an import list, without leading spaces. */
    private static String tail(String list) {
        int cut = Math.max(list.lastIndexOf(','), list.lastIndexOf('('));
        String s = list.substring(cut + 1);
        int i = 0;
        while (i < s.length() && s.charAt(i) == ' ') i++;
        return s.substring(i);
    }

    private Range prefixRange(int length) {
        return new Range(line, col - length, line, col);
    }

    private static boolean matches(String label, String prefix) {
        return label.toLowerCase(Locale.ROOT).startsWith(prefix.toLowerCase(Locale.ROOT));
    }

    private CompletionItem item(String label, CompletionKind kind, String detail, char group, Range replace) {
        CompletionItem i = new CompletionItem(label, kind);
        i.detail = detail;
        i.sortText = group + label.toLowerCase(Locale.ROOT);
        i.replace = replace;
        return i;
    }

    // ---- imports ----------------------------------------------------------

    /** {@code import a.b|} and {@code from a.b|}: packages and modules (and, for import, classes). */
    private List<CompletionItem> moduleNames(String seg, boolean withClasses) {
        List<CompletionItem> out = new ArrayList<CompletionItem>();
        if (seg.indexOf(' ') >= 0) return out;
        int dot = seg.lastIndexOf('.');
        String pkg = dot < 0 ? "" : seg.substring(0, dot);
        String prefix = seg.substring(dot + 1);
        Range rep = prefixRange(prefix.length());
        Set<String> seen = new HashSet<String>();
        for (String s : classes.subPackages(pkg)) add(out, seen, s, CompletionKind.PACKAGE, prefix, rep);
        if (withClasses && !pkg.isEmpty()) addClasses(out, seen, pkg, prefix, rep);
        List<String> py = pkg.isEmpty() ? modules.topLevel() : modules.subModules(pkg);
        for (String s : py) add(out, seen, s, CompletionKind.MODULE, prefix, rep);
        return out;
    }

    private void add(List<CompletionItem> out, Set<String> seen, String label, CompletionKind kind, String prefix,
                     Range rep) {
        if (label.startsWith("_") && !prefix.startsWith("_")) return; // private modules and packages
        if (matches(label, prefix) && seen.add(label)) out.add(item(label, kind, null, MODULE, rep));
    }

    /** Public classes of a package whose name starts with the prefix (the listing alone cannot tell public from not). */
    private void addClasses(List<CompletionItem> out, Set<String> seen, String pkg, String prefix, Range rep) {
        for (String name : classes.classesIn(pkg)) {
            if (!matches(name, prefix) || seen.contains(name)) continue;
            int flags = classes.accessFlags(pkg + "." + name);
            if ((flags & 0x1) == 0) continue;
            seen.add(name);
            out.add(item(name, (flags & 0x200) != 0 ? CompletionKind.INTERFACE : CompletionKind.CLASS, null, MODULE, rep));
        }
    }

    /** {@code from P import a, b|}: what P offers. */
    private List<CompletionItem> fromImportNames(String pkg, String seg) {
        List<CompletionItem> out = new ArrayList<CompletionItem>();
        if (seg.indexOf(' ') >= 0) return out;
        Range rep = prefixRange(seg.length());
        Set<String> seen = new HashSet<String>();
        if (classes.isPackage(pkg)) {
            for (String s : classes.subPackages(pkg)) add(out, seen, s, CompletionKind.PACKAGE, seg, rep);
            addClasses(out, seen, pkg, seg, rep);
        } else if (isJavaClass(pkg)) {
            for (CompletionItem i : javaMembers(pkg, true)) {
                if (matches(i.label, seg)) {
                    i.replace = rep;
                    out.add(i);
                }
            }
        } else {
            PyModuleInfo mi = modules.module(pkg);
            if (mi != null) {
                for (CompletionItem i : moduleMembers(mi)) {
                    if (matches(i.label, seg) && seen.add(i.label)) {
                        i.replace = rep;
                        out.add(i);
                    }
                }
            }
            for (String s : modules.subModules(pkg)) add(out, seen, s, CompletionKind.MODULE, seg, rep);
        }
        return out;
    }

    private boolean isJavaClass(String dotted) {
        int d = dotted.lastIndexOf('.');
        return d > 0 && classes.classesIn(dotted.substring(0, d)).contains(dotted.substring(d + 1));
    }

    // ---- member access ------------------------------------------------------

    private List<CompletionItem> members(Scan scan, int dotIdx, String prefix) {
        Analysis ana = analysisFor(prefixText.substring(0, dotIdx), scan);
        TypeRef t = ana.typeAt(line, dotIdx);
        List<CompletionItem> out = new ArrayList<CompletionItem>();
        Range rep = prefixRange(prefix.length());
        for (CompletionItem i : membersOf(ana, t)) {
            if (matches(i.label, prefix)) {
                i.replace = rep;
                out.add(i);
            }
        }
        return out;
    }

    private List<CompletionItem> membersOf(Analysis ana, TypeRef t) {
        switch (t.kind) {
            case JAVA_INSTANCE:
                if (t.isConvertedString()) return pyTypeMembers("str");
                return javaMembers(t.name, false);
            case JAVA_CLASS:
                return javaMembers(t.name, true);
            case JAVA_PACKAGE: {
                List<CompletionItem> out = new ArrayList<CompletionItem>();
                for (String s : classes.subPackages(t.name)) out.add(item(s, CompletionKind.PACKAGE, null, MODULE, null));
                for (String s : classes.classesIn(t.name)) out.add(item(s, CompletionKind.CLASS, null, MODULE, null));
                return out;
            }
            case PY_MODULE: {
                PyModuleInfo mi = modules.module(t.name);
                List<CompletionItem> out = mi == null ? new ArrayList<CompletionItem>() : moduleMembers(mi);
                for (String s : modules.subModules(t.name)) out.add(item(s, CompletionKind.MODULE, null, MODULE, null));
                return out;
            }
            case PY_INSTANCE:
            case PY_CLASS:
                if (t.name.startsWith("builtins.")) return pyTypeMembers(t.name.substring(9));
                return userClassMembers(ana, t.name);
            case UNION:
                return unionMembers(ana, t);
            default:
                return new ArrayList<CompletionItem>(); // unknown means silent
        }
    }

    private List<CompletionItem> unionMembers(Analysis ana, TypeRef union) {
        Map<String, CompletionItem> byLabel = new LinkedHashMap<String, CompletionItem>();
        for (TypeRef option : union.options) {
            for (CompletionItem i : membersOf(ana, option)) {
                CompletionItem prev = byLabel.get(i.label);
                String type = option.toString();
                if (prev == null) {
                    i.detail = type;
                    byLabel.put(i.label, i);
                } else if (!prev.detail.contains(type)) {
                    prev.detail = prev.detail + " | " + type;
                }
            }
        }
        return new ArrayList<CompletionItem>(byLabel.values());
    }

    private List<CompletionItem> javaMembers(String fqn, boolean statics) {
        List<CompletionItem> out = new ArrayList<CompletionItem>();
        JavaClassInfo ci = classes.classInfo(fqn);
        if (ci == null) return out;
        Map<String, List<JavaMember>> byName = new LinkedHashMap<String, List<JavaMember>>();
        Set<String> props = new HashSet<String>();
        for (JavaMember m : ci.members(statics)) {
            if (m.kind == JavaMember.Kind.CONSTRUCTOR) continue;
            List<JavaMember> l = byName.get(m.name);
            if (l == null) byName.put(m.name, l = new ArrayList<JavaMember>());
            l.add(m);
            if (m.kind == JavaMember.Kind.BEAN_PROPERTY) props.add(m.name);
        }
        for (Map.Entry<String, List<JavaMember>> e : byName.entrySet()) {
            List<JavaMember> ms = e.getValue();
            JavaMember m = ms.get(0);
            CompletionKind kind;
            String detail;
            switch (m.kind) {
                case METHOD:
                    kind = CompletionKind.METHOD;
                    detail = ms.size() > 1 ? ms.size() + " overloads" : m.signature();
                    break;
                case BEAN_PROPERTY:
                    kind = CompletionKind.PROPERTY;
                    detail = m.type.toString();
                    break;
                case INNER_CLASS:
                    kind = CompletionKind.CLASS;
                    detail = m.type.name;
                    break;
                default:
                    kind = m.isStatic && m.name.equals(m.name.toUpperCase(Locale.ROOT)) ? CompletionKind.CONSTANT
                            : CompletionKind.FIELD;
                    detail = m.type.toString();
            }
            CompletionItem i = new CompletionItem(e.getKey(), kind);
            i.detail = detail;
            i.documentation = classes.docs(m); // sources jar first, then the host
            if (i.documentation == null) {
                try {
                    i.documentation = hook.docs(m);
                } catch (RuntimeException ex) {
                    // host code must not break completion
                }
            }
            i.sortText = javaSort(ci, m, props);
            out.add(i);
        }
        return out;
    }

    /** Own declaring class first, Object last; a bean property sits next to its getter. */
    private static String javaSort(JavaClassInfo ci, JavaMember m, Set<String> props) {
        char group = m.declaringClass.equals(ci.fqn) ? '0' : m.declaringClass.equals("java.lang.Object") ? '2' : '1';
        String key = m.name;
        char suffix = '1';
        if (m.kind == JavaMember.Kind.BEAN_PROPERTY) {
            suffix = '0';
        } else if (m.kind == JavaMember.Kind.METHOD) {
            String rest = m.name.startsWith("get") || m.name.startsWith("set") ? m.name.substring(3)
                    : m.name.startsWith("is") ? m.name.substring(2) : "";
            if (!rest.isEmpty()) {
                String prop = rest.length() > 1 && Character.isUpperCase(rest.charAt(1)) ? rest
                        : Character.toLowerCase(rest.charAt(0)) + rest.substring(1);
                if (props.contains(prop)) key = prop;
            }
        }
        return group + key.toLowerCase(Locale.ROOT) + suffix + m.name;
    }

    private List<CompletionItem> pyTypeMembers(String type) {
        List<CompletionItem> out = new ArrayList<CompletionItem>();
        for (PyMember m : PyBuiltinTypes.members(type)) {
            CompletionItem i = new CompletionItem(m.name,
                    m.type.kind == TypeKind.PY_FUNCTION ? CompletionKind.METHOD : CompletionKind.PROPERTY);
            i.detail = type + "." + m.name;
            if (!m.doc.isEmpty()) i.documentation = m.doc;
            i.sortText = '0' + m.name.toLowerCase(Locale.ROOT);
            out.add(i);
        }
        return out;
    }

    private List<CompletionItem> moduleMembers(PyModuleInfo mi) {
        List<CompletionItem> out = new ArrayList<CompletionItem>();
        for (PyMember m : mi.members()) {
            CompletionKind kind = m.type.kind == TypeKind.PY_FUNCTION ? CompletionKind.FUNCTION
                    : m.type.kind == TypeKind.PY_CLASS ? CompletionKind.CLASS : CompletionKind.VARIABLE;
            CompletionItem i = new CompletionItem(m.name, kind);
            i.detail = m.signature;
            if (!m.doc.isEmpty()) i.documentation = m.doc;
            i.sortText = '0' + m.name.toLowerCase(Locale.ROOT);
            out.add(i);
        }
        return out;
    }

    private List<CompletionItem> userClassMembers(Analysis ana, String cls) {
        List<CompletionItem> out = new ArrayList<CompletionItem>();
        for (Map.Entry<String, TypeRef> e : ana.classMembers(cls).entrySet()) {
            TypeRef t = e.getValue();
            CompletionKind kind = t.kind == TypeKind.PY_FUNCTION ? CompletionKind.METHOD
                    : t.kind == TypeKind.PY_CLASS ? CompletionKind.CLASS : CompletionKind.FIELD;
            CompletionItem i = new CompletionItem(e.getKey(), kind);
            i.detail = t.kind == TypeKind.UNKNOWN ? null : t.toString();
            i.sortText = '0' + e.getKey().toLowerCase(Locale.ROOT);
            out.add(i);
        }
        return out;
    }

    // ---- names, keywords, snippets -----------------------------------------

    private List<CompletionItem> names(Scan scan, String before, String ident) {
        List<CompletionItem> out = new ArrayList<CompletionItem>();
        String b = before.trim();
        if (b.endsWith("def") || b.endsWith("class") || b.endsWith(" as") || b.equals("as") || b.endsWith("global")) {
            return out; // a new name is being introduced
        }
        boolean statementStart = b.isEmpty() || b.endsWith(":") || b.endsWith(";");
        Analysis ana = analysisFor(before + PLACEHOLDER, scan);
        Range rep = prefixRange(ident.length());
        Set<String> seen = new HashSet<String>();
        seen.add(PLACEHOLDER);

        Scope module = ana.moduleScope();
        Scope inner = innermost(module, line, col);
        char group = LOCAL;
        for (Scope s = inner; s != null && s != module; s = s.parent) {
            if (s.kind == ScopeKind.CLASS && s != inner) continue;
            symbols(ana, s, group, ident, rep, seen, out);
            group = ENCLOSING;
        }
        symbols(ana, module, MODULE, ident, rep, seen, out);
        if (module.parent != null) symbols(ana, module.parent, HOST, ident, rep, seen, out);
        boolean underscore = ident.startsWith("_");
        for (String n : new TreeSet<String>(Builtins.NAMES)) {
            if (n.equals("True") || n.equals("False") || n.equals("None")) continue;
            if ((n.startsWith("_") && !underscore) || !matches(n, ident) || !seen.add(n)) continue;
            out.add(item(n, Character.isUpperCase(n.charAt(0)) ? CompletionKind.CLASS : CompletionKind.FUNCTION, null,
                    BUILTIN, rep));
        }
        for (String k : statementStart ? STATEMENT_KEYWORDS : EXPRESSION_KEYWORDS) {
            if (matches(k, ident)) out.add(item(k, CompletionKind.KEYWORD, null, KEYWORD, rep));
        }
        if (statementStart) {
            List<Snippet> snippets = new ArrayList<Snippet>(Snippets.generic());
            try {
                snippets.addAll(hook.snippets(analysis.context(), analysis));
            } catch (RuntimeException e) {
                // host code must not break completion
            }
            for (Snippet sn : snippets) {
                if (!matches(sn.label, ident)) continue;
                CompletionItem i = item(sn.label, CompletionKind.SNIPPET, sn.description, SNIPPET, rep);
                i.insertText = sn.body;
                i.snippet = true;
                out.add(i);
            }
        }
        return out;
    }

    private void symbols(Analysis ana, Scope s, char group, String prefix, Range rep, Set<String> seen,
                         List<CompletionItem> out) {
        for (Symbol sym : s.symbols().values()) {
            if (sym.kind == SymbolKind.BUILTIN || !matches(sym.name, prefix) || !seen.add(sym.name)) continue;
            TypeRef t = ana.typeOfName(sym.name, line, col);
            CompletionKind kind;
            switch (t.kind) {
                case JAVA_CLASS: kind = CompletionKind.CLASS; break;
                case JAVA_PACKAGE: kind = CompletionKind.PACKAGE; break;
                case PY_MODULE: kind = CompletionKind.MODULE; break;
                case PY_FUNCTION: kind = CompletionKind.FUNCTION; break;
                case PY_CLASS: kind = CompletionKind.CLASS; break;
                default:
                    kind = sym.kind == SymbolKind.FUNCTION ? CompletionKind.FUNCTION
                            : sym.kind == SymbolKind.CLASS ? CompletionKind.CLASS : CompletionKind.VARIABLE;
            }
            boolean typed = t.kind != TypeKind.UNKNOWN && t.kind != TypeKind.PY_FUNCTION
                    && t.kind != TypeKind.JAVA_CLASS && t.kind != TypeKind.JAVA_PACKAGE && t.kind != TypeKind.PY_MODULE
                    && t.kind != TypeKind.PY_CLASS;
            out.add(item(sym.name, kind, typed ? t.toString() : null, group, rep));
        }
    }

    private static Scope innermost(Scope s, int line, int col) {
        for (Scope c : s.children()) {
            Range r = c.range;
            boolean after = line > r.startLine || (line == r.startLine && col >= r.startCol);
            boolean before = line < r.endLine || (line == r.endLine && col <= r.endCol);
            if (after && before) return innermost(c, line, col);
        }
        return s;
    }

    // ---- inside a string ------------------------------------------------------

    /** The cursor is in a string literal: only a call's string argument gets proposals, from the host. */
    private List<CompletionItem> stringArgument(Scan scan) {
        List<CompletionItem> none = new ArrayList<CompletionItem>();
        String p = prefixText.substring(0, scan.strCol);
        // find the innermost unclosed '(' and the commas directly inside it
        List<Character> chars = new ArrayList<Character>();
        List<List<Integer>> commas = new ArrayList<List<Integer>>();
        char quote = 0;
        boolean inStr = false;
        for (int c = 0; c < p.length(); c++) {
            char ch = p.charAt(c);
            if (inStr) {
                if (ch == '\\') c++;
                else if (ch == quote) inStr = false;
                continue;
            }
            if (ch == '"' || ch == '\'') {
                quote = ch;
                inStr = true;
            } else if (ch == '(' || ch == '[' || ch == '{') {
                chars.add(ch);
                commas.add(new ArrayList<Integer>(Collections.singletonList(c)));
            } else if ((ch == ')' || ch == ']' || ch == '}') && !chars.isEmpty()) {
                chars.remove(chars.size() - 1);
                commas.remove(commas.size() - 1);
            } else if (ch == ',' && !chars.isEmpty()) {
                commas.get(commas.size() - 1).add(c);
            }
        }
        if (chars.isEmpty() || chars.get(chars.size() - 1) != '(') return none;
        List<Integer> marks = commas.get(commas.size() - 1); // '(' index, then comma indices
        int paren = marks.get(0);
        int argIndex = marks.size() - 1;

        String head = p.substring(0, paren);
        int end = head.length();
        while (end > 0 && head.charAt(end - 1) == ' ') end--;
        int ms = end;
        while (ms > 0 && isIdent(head.charAt(ms - 1))) ms--;
        String method = head.substring(ms, end);
        if (method.isEmpty()) return none;

        List<String> strings = new ArrayList<String>();
        List<TypeRef> argTypes = new ArrayList<TypeRef>();
        for (int i = 0; i < argIndex; i++) {
            String arg = p.substring(marks.get(i) + 1, marks.get(i + 1)).trim();
            strings.add(arg.length() >= 2 && (arg.charAt(0) == '"' || arg.charAt(0) == '\'')
                    && arg.charAt(arg.length() - 1) == arg.charAt(0) ? arg.substring(1, arg.length() - 1) : null);
            argTypes.add(TypeRef.unknown());
        }
        strings.add(null);
        argTypes.add(TypeRef.unknown());

        String receiverText = "";
        TypeRef receiverType = TypeRef.unknown();
        if (ms > 0 && head.charAt(ms - 1) == '.') {
            int dot = ms - 1;
            receiverText = head.substring(exprStart(head, dot), dot).trim();
            receiverType = repaired(head.substring(0, dot), scan).typeAt(line, dot);
        }
        String prefix = prefixText.substring(scan.strCol + 1);
        CallSite site = new CallSite(receiverText, receiverType, method, argTypes, strings, argIndex,
                new Range(line, exprStart(head, ms > 0 && head.charAt(ms - 1) == '.' ? ms - 1 : ms), line, col));
        List<CompletionItem> items;
        try {
            items = hook.stringArgument(site, prefix, analysis.context());
        } catch (RuntimeException e) {
            return none;
        }
        List<CompletionItem> out = new ArrayList<CompletionItem>();
        if (items == null) return out;
        Range rep = new Range(line, scan.strCol + 1, line, col);
        for (CompletionItem i : items) {
            if (!matches(i.label, prefix)) continue;
            i.replace = rep;
            if (i.sortText == null) i.sortText = i.label.toLowerCase(Locale.ROOT);
            out.add(i);
        }
        return out;
    }

    /** Start of the primary expression that ends at {@code end}: names, dots, calls, subscripts and string literals. */
    private static int exprStart(String s, int end) {
        int i = end;
        while (i > 0) {
            char ch = s.charAt(i - 1);
            if (isIdent(ch) || ch == '.') {
                i--;
            } else if (ch == ')' || ch == ']') {
                int depth = 0;
                int j = i - 1;
                for (; j >= 0; j--) {
                    char c = s.charAt(j);
                    if (c == ')' || c == ']') depth++;
                    else if (c == '(' || c == '[') depth--;
                    if (depth == 0) break;
                }
                if (j < 0) return i;
                i = j;
            } else if (ch == '"' || ch == '\'') {
                int j = s.lastIndexOf(ch, i - 2);
                if (j < 0) return i;
                i = j;
            } else {
                break;
            }
        }
        return i;
    }
}
