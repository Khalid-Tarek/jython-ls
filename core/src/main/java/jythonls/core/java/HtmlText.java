package jythonls.core.java;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** The little of HTML that Javadoc descriptions use, turned into Markdown: paragraphs, code, lists; links become text. */
final class HtmlText {
    private HtmlText() {}

    private static final Pattern TOKEN = Pattern.compile("<!--.*?-->|<(/?)([a-zA-Z][a-zA-Z0-9]*)[^>]*>|[^<]+|<", Pattern.DOTALL);
    private static final Pattern ENTITY = Pattern.compile("&(#[xX][0-9a-fA-F]+|#[0-9]+|[a-zA-Z]+);");

    static String markdown(String html) {
        StringBuilder out = new StringBuilder();
        Matcher m = TOKEN.matcher(html);
        int pre = 0, code = 0;
        while (m.find()) {
            String tok = m.group();
            if (tok.startsWith("<!--")) continue;
            String tag = m.group(2);
            if (tag == null) {
                String t = tok.equals("<") ? "<" : decode(tok);
                out.append(pre > 0 ? t : t.replaceAll("\\s+", " "));
                continue;
            }
            boolean close = !m.group(1).isEmpty();
            switch (tag.toLowerCase(java.util.Locale.ROOT)) {
                case "p": case "div": case "ul": case "ol": case "table": case "blockquote":
                case "h1": case "h2": case "h3": case "h4": case "h5": case "h6": case "dl":
                    paragraph(out);
                    break;
                case "br":
                    out.append('\n');
                    break;
                case "li":
                case "dt":
                case "dd":
                    if (!close) {
                        newline(out);
                        if (tag.equalsIgnoreCase("li")) out.append("- ");
                    }
                    break;
                case "pre":
                    if (!close) {
                        paragraph(out);
                        out.append("```\n");
                        pre++;
                    } else if (pre > 0) {
                        pre--;
                        newline(out);
                        out.append("```");
                        paragraph(out);
                    }
                    break;
                case "code":
                case "tt":
                    if (pre == 0) {
                        if (!close) {
                            if (code++ == 0) out.append('`');
                        } else if (code > 0 && --code == 0) {
                            out.append('`');
                        }
                    }
                    break;
                default:
                    break; // links, spans, emphasis: their text stays
            }
        }
        return tidy(out.toString());
    }

    private static void paragraph(StringBuilder out) {
        if (out.length() == 0) return;
        while (out.length() > 0 && out.charAt(out.length() - 1) == ' ') out.setLength(out.length() - 1);
        int n = 0;
        while (n < out.length() && out.charAt(out.length() - 1 - n) == '\n') n++;
        for (; n < 2; n++) out.append('\n');
    }

    private static void newline(StringBuilder out) {
        if (out.length() > 0 && out.charAt(out.length() - 1) != '\n') out.append('\n');
    }

    /** Trims lines (not inside code fences) and squeezes blank runs to one blank line. */
    private static String tidy(String s) {
        StringBuilder out = new StringBuilder();
        boolean fence = false;
        int blanks = 0;
        for (String line : s.split("\n", -1)) {
            boolean marker = line.trim().equals("```");
            String l = fence && !marker ? line.replaceAll("\\s+$", "") : line.trim();
            if (l.isEmpty() && !fence) {
                blanks++;
                continue;
            }
            if (out.length() > 0) out.append(blanks > 0 && !fence ? "\n\n" : "\n");
            blanks = 0;
            out.append(l);
            if (marker) fence = !fence;
        }
        return out.toString().trim();
    }

    static String decode(String s) {
        if (s.indexOf('&') < 0) return s;
        Matcher m = ENTITY.matcher(s);
        StringBuffer sb = new StringBuffer();
        while (m.find()) {
            String e = m.group(1), r;
            switch (e) {
                case "lt": r = "<"; break;
                case "gt": r = ">"; break;
                case "amp": r = "&"; break;
                case "quot": r = "\""; break;
                case "apos": r = "'"; break;
                case "nbsp": r = " "; break;
                case "mdash": r = "—"; break;
                case "ndash": r = "–"; break;
                case "hellip": r = "…"; break;
                default:
                    r = m.group();
                    if (e.startsWith("#")) {
                        try {
                            int cp = e.charAt(1) == 'x' || e.charAt(1) == 'X' ? Integer.parseInt(e.substring(2), 16)
                                    : Integer.parseInt(e.substring(1));
                            r = new String(Character.toChars(cp));
                        } catch (IllegalArgumentException ex) {
                            // leave it as written
                        }
                    }
            }
            m.appendReplacement(sb, Matcher.quoteReplacement(r));
        }
        m.appendTail(sb);
        return sb.toString();
    }
}
