package jythonls.core.pylib;

import java.util.ArrayList;
import java.util.List;
import org.python.antlr.ast.Expr;
import org.python.antlr.ast.Name;
import org.python.antlr.ast.Num;
import org.python.antlr.ast.Str;
import org.python.antlr.ast.arguments;
import org.python.antlr.base.expr;
import org.python.antlr.base.stmt;

/** Display text for Python {@code def} headers and docstrings, shared by module scanning and the editor features. */
public final class PySignatures {
    private PySignatures() {}

    public static String docstring(List<stmt> body) {
        if (!body.isEmpty() && body.get(0) instanceof Expr) {
            expr v = ((Expr) body.get(0)).getInternalValue();
            if (v instanceof Str) return String.valueOf(((Str) v).getInternalS()).trim();
        }
        return "";
    }

    public static String params(arguments a) { return String.join(", ", paramList(a)); }

    /** The parameters one by one: {@code a}, {@code b=1}, {@code *args}, {@code **kw}. */
    public static List<String> paramList(arguments a) {
        List<String> out = new ArrayList<String>();
        if (a == null) return out;
        List<expr> args = a.getInternalArgs();
        List<expr> defaults = a.getInternalDefaults();
        int firstDefault = args.size() - defaults.size();
        for (int i = 0; i < args.size(); i++) {
            expr p = args.get(i);
            String n = p instanceof Name ? ((Name) p).getInternalId() : "(...)";
            out.add(i >= firstDefault ? n + "=" + literal(defaults.get(i - firstDefault)) : n);
        }
        if (a.getInternalVarargName() != null) out.add("*" + a.getInternalVarargName().getInternalId());
        if (a.getInternalKwargName() != null) out.add("**" + a.getInternalKwargName().getInternalId());
        return out;
    }

    public static String literal(expr e) {
        if (e instanceof Num) return String.valueOf(((Num) e).getInternalN());
        if (e instanceof Str) return "'" + ((Str) e).getInternalS() + "'";
        if (e instanceof Name) return ((Name) e).getInternalId();
        return "...";
    }
}
