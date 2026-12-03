package jythonls.core.parse;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Rewords ANTLR's parser messages the way a person would say them. */
final class SyntaxMessages {
    private static final Pattern NO_VIABLE = Pattern.compile("^no viable alternative at input '(.*)'$");
    private static final Pattern MISMATCHED = Pattern.compile("^mismatched input '(.*)' expecting (.*)$");

    private SyntaxMessages() {}

    static String friendly(String m) {
        Matcher no = NO_VIABLE.matcher(m);
        if (no.matches()) return unexpected(no.group(1));
        Matcher mis = MISMATCHED.matcher(m);
        if (mis.matches()) {
            String what = unexpected(mis.group(1));
            return what.equals("unexpected end of file") ? what : what + ", expected " + mis.group(2);
        }
        return m;
    }

    private static String unexpected(String token) {
        if (token.equals("\\n")) return "unexpected end of line";
        if (token.equals("<EOF>")) return "unexpected end of file";
        return "unexpected '" + token + "'";
    }
}
