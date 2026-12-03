package jythonls.core.java;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Parameter names and Javadoc read from a {@code <name>-sources.jar} next to a classpath jar.
 *
 * <p>ponytail: a light text scanner (comments and strings blanked, then declarations found by name
 * and parameter list), no Java parser. Ceiling: declarations whose parameter lists use unusual
 * generics or annotations with arguments may be skipped, overloads that differ only in generic
 * arguments are told apart by erasure only, and a member is looked up in the whole file (the outer
 * class and its nested classes share one namespace). Upgrade path: JavaParser.
 */
public final class SourcesJar implements DocSource {
    /** Parsed source files kept; the least recently used goes first. */
    private static final int CACHE_SIZE = 64;

    private final DocArchive archive;
    private final java.util.Map<String, Source> parsed = new java.util.LinkedHashMap<String, Source>(16, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(java.util.Map.Entry<String, Source> eldest) {
            return size() > CACHE_SIZE;
        }
    };
    private static final Source NONE = new Source("", new ArrayList<Doc>());

    private SourcesJar(DocArchive archive) { this.archive = archive; }

    /** Sources in a zip, jar or directory; nothing is opened until a source is needed. */
    static SourcesJar of(DocArchive archive) { return new SourcesJar(archive); }

    /** The sources jar next to {@code jar} ({@code a.jar} → {@code a-sources.jar}), or null when there is none. */
    public static SourcesJar forJar(File jar) {
        String n = jar.getName();
        if (!n.endsWith(".jar")) return null;
        File s = new File(jar.getAbsoluteFile().getParentFile(), n.substring(0, n.length() - 4) + "-sources.jar");
        return s.isFile() ? new SourcesJar(new DocArchive(s)) : null;
    }

    /** First sentence of the Javadoc of a class, or null. */
    @Override
    public String classDoc(String fqn) {
        Source s = source(fqn);
        if (s == NONE) return null;
        String simple = fqn.substring(Math.max(fqn.lastIndexOf('.'), fqn.lastIndexOf('$')) + 1);
        Matcher m = Pattern.compile("\\b(?:class|interface|enum)\\s+" + Pattern.quote(simple) + "\\b").matcher(s.code);
        if (!m.find()) return null;
        int lastDelim = Math.max(s.code.lastIndexOf(';', m.start()),
                Math.max(s.code.lastIndexOf('{', m.start()), s.code.lastIndexOf('}', m.start())));
        String doc = docBefore(s, lastDelim, m.start());
        return doc == null ? null : markdown(doc);
    }

    private String fieldDoc(String fqn, String name) {
        Source s = source(fqn);
        if (s == NONE) return null;
        int at = fieldAt(s.code, name);
        if (at < 0) return null;
        int lastDelim = Math.max(s.code.lastIndexOf(';', at),
                Math.max(s.code.lastIndexOf('{', at), s.code.lastIndexOf('}', at)));
        String doc = docBefore(s, lastDelim, at);
        return doc == null ? null : markdown(doc);
    }

    /** Markdown for a member: first sentence plus {@code @param} and {@code @return} lines; null when undocumented. */
    public String javadoc(String fqn, String member, int paramCount) {
        for (Decl d : decls(fqn, member)) {
            if (d.params.size() == paramCount && d.doc != null) return markdown(d.doc);
        }
        return null;
    }

    /** Like {@link #javadoc(String, String, int)} but for the overload with these parameter types; never another overload's text. Null types: a field. */
    @Override
    public String javadoc(String fqn, String member, List<String> paramTypeSimpleNames) {
        if (paramTypeSimpleNames == null) return fieldDoc(fqn, member);
        List<Decl> byCount = new ArrayList<Decl>();
        for (Decl d : decls(fqn, member)) {
            if (d.params.size() != paramTypeSimpleNames.size()) continue;
            boolean same = true;
            for (int i = 0; i < d.params.size() && same; i++) same = d.params.get(i).type.equals(paramTypeSimpleNames.get(i));
            if (same) return d.doc == null ? null : markdown(d.doc);
            byCount.add(d);
        }
        return byCount.size() == 1 && byCount.get(0).doc != null ? markdown(byCount.get(0).doc) : null;
    }

    /**
     * Names of the parameters of the overload whose parameter types have these simple names (type
     * arguments and packages ignored); when none matches by type, the only overload of that arity.
     * Null when unknown.
     */
    public List<String> paramNames(String fqn, String member, List<String> paramTypeSimpleNames) {
        List<Decl> byCount = new ArrayList<Decl>();
        for (Decl d : decls(fqn, member)) {
            if (d.params.size() != paramTypeSimpleNames.size()) continue;
            boolean same = true;
            for (int i = 0; i < d.params.size() && same; i++) same = d.params.get(i).type.equals(paramTypeSimpleNames.get(i));
            if (same) return names(d);
            byCount.add(d);
        }
        return byCount.size() == 1 ? names(byCount.get(0)) : null;
    }

    private static List<String> names(Decl d) {
        List<String> out = new ArrayList<String>();
        for (Param p : d.params) out.add(p.name);
        return out;
    }

    // ---- reading ------------------------------------------------------------

    private static final class Param {
        final String type, name;

        Param(String type, String name) {
            this.type = type;
            this.name = name;
        }
    }

    private static final class Decl {
        final String name;
        final List<Param> params; // null when a parameter is not written as {@code Type name}
        final String doc;
        final int nameStart, arity;

        Decl(String name, List<Param> params, String doc, int nameStart, int arity) {
            this.name = name;
            this.params = params;
            this.doc = doc;
            this.nameStart = nameStart;
            this.arity = arity;
        }
    }

    private static final class Doc {
        final int end;
        final String text;

        Doc(int end, String text) {
            this.end = end;
            this.text = text;
        }
    }

    private static final class Source {
        final String code; // comments and string contents blanked, same length as the file
        final List<Doc> docs;
        private java.util.Map<String, List<Decl>> byName; // built on the first member lookup

        Source(String code, List<Doc> docs) {
            this.code = code;
            this.docs = docs;
        }

        synchronized List<Decl> declared(String fqn, String member) {
            if (byName == null) {
                byName = new java.util.HashMap<String, List<Decl>>();
                for (Decl d : scanAll(this, fqn)) {
                    if (d.params == null) continue;
                    List<Decl> l = byName.get(d.name);
                    if (l == null) {
                        l = new ArrayList<Decl>();
                        byName.put(d.name, l);
                    }
                    l.add(d);
                }
            }
            List<Decl> l = byName.get(member);
            return l == null ? new ArrayList<Decl>() : l;
        }
    }

    private Source source(String fqn) {
        String outer = fqn.indexOf('$') < 0 ? fqn : fqn.substring(0, fqn.indexOf('$'));
        synchronized (parsed) {
            Source s = parsed.get(outer);
            if (s != null) return s;
        }
        Source s = read(outer);
        synchronized (parsed) {
            parsed.put(outer, s);
        }
        return s;
    }

    private Source read(String outer) {
        String t = text(outer);
        return t == null ? NONE : blank(t);
    }

    /** Replaces comments, string and char literals by spaces (newlines kept) and collects the Javadoc comments. */
    private static Source blank(String t) {
        char[] code = t.toCharArray();
        List<Doc> docs = new ArrayList<Doc>();
        int i = 0, n = t.length();
        while (i < n) {
            char c = t.charAt(i);
            if (c == '/' && i + 1 < n && t.charAt(i + 1) == '/') {
                int e = t.indexOf('\n', i);
                e = e < 0 ? n : e;
                clear(code, i, e);
                i = e;
            } else if (c == '/' && i + 1 < n && t.charAt(i + 1) == '*') {
                int e = t.indexOf("*/", i + 2);
                e = e < 0 ? n : e + 2;
                if (t.startsWith("/**", i) && e - i > 4) docs.add(new Doc(e, t.substring(i + 3, e - 2)));
                clear(code, i, e);
                i = e;
            } else if (c == '"' || c == '\'') {
                int e = i + 1;
                while (e < n && t.charAt(e) != c && t.charAt(e) != '\n') e += t.charAt(e) == '\\' ? 2 : 1;
                e = Math.min(e + 1, n);
                clear(code, i + 1, Math.max(i + 1, e - 1));
                i = e;
            } else {
                i++;
            }
        }
        return new Source(new String(code), docs);
    }

    private static void clear(char[] code, int from, int to) {
        for (int i = from; i < to && i < code.length; i++) if (code[i] != '\n') code[i] = ' ';
    }

    private List<Decl> decls(String fqn, String member) {
        Source s = source(fqn);
        return s == NONE ? new ArrayList<Decl>() : s.declared(fqn, member);
    }

    /** Raw text of the source file that declares {@code fqn} (nested classes live in their outer's file), or null. */
    public String text(String fqn) {
        String outer = fqn.indexOf('$') < 0 ? fqn : fqn.substring(0, fqn.indexOf('$'));
        return archive.read(outer.replace('.', '/') + ".java");
    }

    /**
     * Offset of the name of a method or constructor in Java source text (real or generated), preferring
     * the overload with {@code paramCount} parameters (-1 = any); -1 when there is none.
     */
    public static int memberOffset(String text, String fqn, String member, int paramCount) {
        List<Decl> all = scan(blank(text), fqn, member);
        for (Decl d : all) if (paramCount < 0 || d.arity == paramCount) return d.nameStart;
        return all.isEmpty() ? -1 : all.get(0).nameStart;
    }

    /** Offset of a field or enum constant name, or -1. */
    public static int fieldOffset(String text, String name) {
        return fieldAt(blank(text).code, name);
    }

    private static int fieldAt(String code, String name) {
        String q = Pattern.quote(name);
        Matcher m = Pattern.compile("(?<![\\w.])" + q + "\\b\\s*[=;,]").matcher(code);
        if (m.find()) return m.start();
        m = Pattern.compile("[{,;]\\s*(?:@\\w+\\s*)*(" + q + ")\\s*[,;({]").matcher(code);
        return m.find() ? m.start(1) : -1;
    }

    /** Offset of the simple name in {@code class|interface|enum|@interface Name}, or -1. */
    public static int classOffset(String text, String simpleName) {
        Matcher m = Pattern.compile("\\b(?:class|interface|enum)\\s+(" + Pattern.quote(simpleName) + ")\\b")
                .matcher(blank(text).code);
        return m.find() ? m.start(1) : -1;
    }

    private static final Pattern ANY_CALL = Pattern.compile("([A-Za-z_$][\\w$]*)\\s*\\(");
    private static final Pattern ANNOTATION = Pattern.compile("@\\w+(\\s*\\([^)]*\\))?");

    private static List<Decl> scan(Source s, String fqn, String member) {
        List<Decl> out = new ArrayList<Decl>();
        for (Decl d : scanAll(s, fqn)) if (d.name.equals(member)) out.add(d);
        return out;
    }

    /** Every method or constructor declaration in the file by name, in one pass (a hover or completion asks for many). */
    private static List<Decl> scanAll(Source s, String fqn) {
        List<Decl> out = new ArrayList<Decl>();
        String code = s.code;
        Matcher m = ANY_CALL.matcher(code);
        while (m.find()) {
            String name = m.group(1);
            int nameStart = m.start();
            int lastDelim = Math.max(code.lastIndexOf(';', nameStart),
                    Math.max(code.lastIndexOf('{', nameStart), code.lastIndexOf('}', nameStart)));
            boolean ctor = isConstructorName(fqn, name);
            String head = code.substring(lastDelim + 1, nameStart);
            if (head.trim().isEmpty() && !ctor) continue; // the common case in a body: a call statement
            head = ANNOTATION.matcher(head).replaceAll(" ").trim();
            if (!validHead(head, ctor)) continue;
            int close = matching(code, m.end() - 1);
            if (close < 0) continue;
            int a = close + 1;
            while (a < code.length() && Character.isWhitespace(code.charAt(a))) a++;
            if (!(code.startsWith("{", a) || code.startsWith(";", a) || code.startsWith("throws", a))) continue;
            String list = code.substring(m.end(), close);
            out.add(new Decl(name, params(list), docBefore(s, lastDelim, nameStart), nameStart, arity(list)));
        }
        return out;
    }

    private static int arity(String list) {
        if (list.trim().isEmpty()) return 0;
        int depth = 0, n = 1;
        for (int i = 0; i < list.length(); i++) {
            char c = list.charAt(i);
            if (c == '<' || c == '(') depth++;
            else if (c == '>' || c == ')') depth--;
            else if (c == ',' && depth == 0) n++;
        }
        return n;
    }

    private static boolean isConstructorName(String fqn, String member) {
        String simple = fqn.substring(Math.max(fqn.lastIndexOf('.'), fqn.lastIndexOf('$')) + 1);
        return simple.equals(member);
    }

    /** Modifiers, type parameters and a return type only; anything else is a call or an expression. */
    private static boolean validHead(String head, boolean constructor) {
        if (head.isEmpty()) return constructor; // a constructor has no return type
        char last = head.charAt(head.length() - 1); // head is trimmed
        if (last == '.' || last == ',' || head.contains("=") || head.contains("(") || head.contains(")")) return false;
        for (String w : head.split("\\s+")) if (w.equals("return") || w.equals("new") || w.equals("throw")) return false;
        return true;
    }

    private static int matching(String s, int open) {
        int depth = 0;
        for (int i = open; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '(') depth++;
            else if (c == ')' && --depth == 0) return i;
        }
        return -1;
    }

    /** Splits a parameter list on top-level commas; null when a parameter does not look like {@code Type name}. */
    private static List<Param> params(String list) {
        List<Param> out = new ArrayList<Param>();
        if (list.trim().isEmpty()) return out;
        int depth = 0, start = 0;
        List<String> parts = new ArrayList<String>();
        for (int i = 0; i < list.length(); i++) {
            char c = list.charAt(i);
            if (c == '<' || c == '(') depth++;
            else if (c == '>' || c == ')') depth--;
            else if (c == ',' && depth == 0) {
                parts.add(list.substring(start, i));
                start = i + 1;
            }
        }
        parts.add(list.substring(start));
        for (String p : parts) {
            String q = p.replaceAll("@\\w+(\\s*\\([^)]*\\))?", " ").replaceAll("\\bfinal\\b", " ").trim();
            Matcher m = Pattern.compile("^(.+?)\\s+(\\w+)\\s*((?:\\[\\s*\\])*)$").matcher(q);
            if (!m.matches()) return null;
            out.add(new Param(simple(m.group(1)) + m.group(3).replaceAll("\\s", ""), m.group(2)));
        }
        return out;
    }

    /** {@code java.util.List<String>} → {@code List}; {@code String...} → {@code String[]}. */
    private static String simple(String type) {
        String t = type.trim();
        StringBuilder erased = new StringBuilder();
        int depth = 0;
        for (char c : t.toCharArray()) {
            if (c == '<') depth++;
            else if (c == '>') depth--;
            else if (depth == 0) erased.append(c);
        }
        t = erased.toString().trim();
        boolean varargs = t.endsWith("...");
        if (varargs) t = t.substring(0, t.length() - 3).trim();
        String arrays = t.replaceAll("[^\\[\\]]", "").replace("]", "");
        t = t.replaceAll("\\[\\s*\\]", "").trim();
        t = t.substring(t.lastIndexOf('.') + 1);
        return t + arrays.replace("[", "[]") + (varargs ? "[]" : "");
    }

    private static String docBefore(Source s, int lastDelim, int nameStart) {
        Doc best = null;
        for (Doc d : s.docs) if (d.end > lastDelim && d.end <= nameStart) best = d;
        return best == null ? null : best.text;
    }

    // ---- Javadoc → markdown ----------------------------------------------------

    private static String markdown(String raw) {
        StringBuilder desc = new StringBuilder();
        List<String> tags = new ArrayList<String>();
        for (String line : raw.split("\\r?\\n")) {
            String l = line.trim().replaceFirst("^\\*+", "").trim();
            if (l.startsWith("@")) tags.add(l);
            else if (tags.isEmpty()) desc.append(desc.length() > 0 ? " " : "").append(l);
            else tags.set(tags.size() - 1, tags.get(tags.size() - 1) + " " + l);
        }
        StringBuilder out = new StringBuilder(firstSentence(clean(desc.toString().trim())));
        for (String t : tags) {
            Matcher m = Pattern.compile("^@param\\s+(\\S+)\\s*(.*)$").matcher(t);
            if (m.matches()) {
                out.append("\n\n`").append(m.group(1)).append("` ").append(clean(m.group(2)));
            } else if (t.startsWith("@return")) {
                out.append("\n\nReturns ").append(clean(t.substring(7).trim()));
            }
        }
        String s = out.toString().trim();
        return s.isEmpty() ? null : s;
    }

    private static String firstSentence(String s) {
        Matcher m = Pattern.compile("^(.*?\\.)(\\s|$)").matcher(s);
        return m.find() ? m.group(1) : s;
    }

    private static String clean(String s) {
        String t = s.replaceAll("\\{@(?:code|literal)\\s+([^}]*)\\}", "`$1`")
                .replaceAll("\\{@link(?:plain)?\\s+([^}\\s]+)[^}]*\\}", "`$1`")
                .replaceAll("</?[a-zA-Z][^>]*>", "")
                .replace("&lt;", "<").replace("&gt;", ">").replace("&amp;", "&").replace("&nbsp;", " ");
        return t.replaceAll("\\s+", " ").trim();
    }
}
