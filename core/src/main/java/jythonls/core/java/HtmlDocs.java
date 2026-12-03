package jythonls.core.java;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Javadoc read from generated HTML pages ({@code pkg/Class.html}): the class description and, per member, the
 * description plus the Parameters, Returns and Throws lists. Members are found by their anchor: the Java 8
 * doclet's {@code name-java.lang.String-} and the modern {@code name(java.lang.String)} (also {@code <init>} for
 * constructors, a bare name for fields).
 *
 * <p>ponytail: a regex scan, not an HTML parser. Ceiling: markup this does not know (tables in a description) is
 * flattened to text; a page whose member sections nest other sections would cut a description short. Upgrade
 * path: jsoup (MIT), shaded.
 */
final class HtmlDocs implements DocSource {
    /** Parsed pages kept; the least recently used goes first. */
    static final int CACHE_SIZE = 32;
    private static final ClassDoc NONE = new ClassDoc(null, new ArrayList<Entry>());

    private final DocArchive archive;
    private final Map<String, ClassDoc> pages = new LinkedHashMap<String, ClassDoc>(16, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, ClassDoc> eldest) {
            return size() > CACHE_SIZE;
        }
    };

    HtmlDocs(DocArchive archive) { this.archive = archive; }

    int cached() {
        synchronized (pages) {
            return pages.size();
        }
    }

    @Override
    public String classDoc(String fqn) {
        return page(fqn).classDoc;
    }

    @Override
    public String javadoc(String fqn, String member, List<String> types) {
        ClassDoc d = page(fqn);
        String simple = fqn.substring(Math.max(fqn.lastIndexOf('.'), fqn.lastIndexOf('$')) + 1);
        boolean ctor = member.equals(simple);
        List<String> wanted = null;
        if (types != null) {
            wanted = new ArrayList<String>();
            for (String t : types) wanted.add(simpleType(t));
        }
        Entry only = null;
        int sameArity = 0;
        for (Entry e : d.entries) {
            if (!(e.name.equals(member) || (ctor && e.name.equals("<init>")))) continue;
            if (wanted == null) {
                if (e.params == null) return e.markdown;
            } else if (e.params != null && e.params.size() == wanted.size()) {
                if (e.params.equals(wanted)) return e.markdown;
                only = e;
                sameArity++;
            }
        }
        return sameArity == 1 ? only.markdown : null;
    }

    private ClassDoc page(String fqn) {
        synchronized (pages) {
            ClassDoc d = pages.get(fqn);
            if (d != null) return d;
        }
        int dot = fqn.lastIndexOf('.');
        String path = (dot < 0 ? "" : fqn.substring(0, dot + 1).replace('.', '/'))
                + fqn.substring(dot + 1).replace('$', '.') + ".html";
        String html = archive.read(path);
        ClassDoc d = html == null ? NONE : parse(html);
        synchronized (pages) {
            pages.put(fqn, d);
        }
        return d;
    }

    // ---- parsing ---------------------------------------------------------------------------

    private static final class Entry {
        final String name;
        final List<String> params; // null for a field
        final String markdown;

        Entry(String name, List<String> params, String markdown) {
            this.name = name;
            this.params = params;
            this.markdown = markdown;
        }
    }

    private static final class ClassDoc {
        final String classDoc;
        final List<Entry> entries;

        ClassDoc(String classDoc, List<Entry> entries) {
            this.classDoc = classDoc;
            this.entries = entries;
        }
    }

    private static final Pattern ANCHOR = Pattern.compile("(?:<a\\s+(?:name|id)|\\sid)=\"([^\"]+)\"");
    private static final Pattern DASHED = Pattern.compile("^([A-Za-z_$][\\w$]*)-(.*)-$");
    private static final Pattern PARENS = Pattern.compile("^([A-Za-z_$][\\w$]*|<init>)\\((.*)\\)$");
    private static final Pattern FIELD = Pattern.compile("^[A-Za-z_$][\\w$]*$");
    private static final Pattern LIST = Pattern.compile("<(dt|dd)[^>]*>(.*?)</\\1>", Pattern.DOTALL);

    private static ClassDoc parse(String html) {
        String desc = block(html, 0);
        String cls = null;
        if (desc != null) {
            String md = HtmlText.markdown(desc.substring(0, desc.length()));
            if (!md.isEmpty()) cls = md.split("\n\n", 2)[0];
        }
        List<Entry> entries = new ArrayList<Entry>();
        Matcher m = ANCHOR.matcher(html);
        while (m.find()) {
            String id = HtmlText.decode(m.group(1));
            String name;
            List<String> params;
            Matcher d = DASHED.matcher(id), p = PARENS.matcher(id);
            if (d.matches()) {
                name = d.group(1);
                params = split(d.group(2), "-");
            } else if (p.matches()) {
                name = p.group(1);
                params = split(p.group(2), ",");
            } else if (FIELD.matcher(id).matches()) {
                name = id;
                params = null;
            } else {
                continue;
            }
            String md = member(html.substring(m.end(), bound(html, m.end())));
            if (md != null) entries.add(new Entry(name, params, md));
        }
        return new ClassDoc(cls, entries);
    }

    /** Parameter types of an anchor as simple names; generics dropped, arrays as {@code []}. */
    private static List<String> split(String list, String sep) {
        List<String> out = new ArrayList<String>();
        String s = list.replaceAll("<[^<>]*(<[^<>]*>[^<>]*)*>", ""); // type arguments
        if (s.trim().isEmpty()) return out;
        for (String t : s.split(Pattern.quote(sep))) out.add(simpleType(t));
        return out;
    }

    /** {@code java.util.Map.Entry} → {@code Entry}, {@code char:A} and {@code String...} → {@code char[]}, {@code String[]}. */
    static String simpleType(String t) {
        String s = t.trim().replace(":A", "[]").replace("...", "[]").replaceAll("<.*>", "");
        int arrays = 0;
        while (s.endsWith("[]")) {
            s = s.substring(0, s.length() - 2);
            arrays++;
        }
        s = s.substring(s.lastIndexOf('.') + 1);
        StringBuilder sb = new StringBuilder(s);
        for (int i = 0; i < arrays; i++) sb.append("[]");
        return sb.toString();
    }

    /** Where this member's section ends: at the next anchor or section. */
    private static int bound(String html, int from) {
        int end = html.length();
        for (String stop : new String[] {"<a name=\"", "<a id=\"", "<section", "</section>"}) {
            int i = html.indexOf(stop, from);
            if (i >= 0 && i < end) end = i;
        }
        return end;
    }

    private static String member(String section) {
        List<String> parts = new ArrayList<String>();
        int from = 0;
        String desc = block(section, 0);
        if (desc != null) {
            String md = HtmlText.markdown(desc);
            if (!md.isEmpty()) parts.add(md);
            from = section.indexOf("<div class=\"block\">") + 1;
        }
        int dl = section.indexOf("<dl", from);
        if (dl >= 0) {
            int end = section.indexOf("</dl>", dl);
            Matcher m = LIST.matcher(section.substring(dl, end < 0 ? section.length() : end));
            String label = "";
            while (m.find()) {
                String text = HtmlText.markdown(m.group(2));
                if (m.group(1).equals("dt")) {
                    label = text.toLowerCase(java.util.Locale.ROOT).replace(":", "").trim();
                } else if (label.equals("parameters")) {
                    parts.add(item(text));
                } else if (label.equals("returns")) {
                    parts.add("Returns " + text);
                } else if (label.equals("throws")) {
                    parts.add("Throws " + item(text));
                }
            }
        }
        return parts.isEmpty() ? null : String.join("\n\n", parts);
    }

    /** {@code `name` - text} → {@code `name` text}. */
    private static String item(String md) {
        return md.replaceFirst("^(`[^`]+`) - ", "$1 ");
    }

    /** Inside of the first {@code <div class="block">} at or after {@code from}, or null. */
    private static String block(String html, int from) {
        String open = "<div class=\"block\">";
        int start = html.indexOf(open, from);
        if (start < 0) return null;
        int depth = 1, i = start + open.length();
        Matcher m = Pattern.compile("<div\\b|</div>").matcher(html);
        m.region(i, html.length());
        while (m.find()) {
            depth += m.group().startsWith("</") ? -1 : 1;
            if (depth == 0) return html.substring(start + open.length(), m.start());
        }
        return html.substring(start + open.length());
    }
}
