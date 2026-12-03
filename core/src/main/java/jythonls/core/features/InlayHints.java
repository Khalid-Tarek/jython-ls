package jythonls.core.features;

import java.util.ArrayList;
import java.util.List;
import jythonls.core.Analysis;
import jythonls.core.Range;
import jythonls.core.java.ClassIndex;
import jythonls.core.parse.Positions;
import jythonls.core.types.TypeKind;
import jythonls.core.types.TypeRef;
import org.python.antlr.PythonTree;
import org.python.antlr.Visitor;
import org.python.antlr.ast.Attribute;
import org.python.antlr.ast.Call;
import org.python.antlr.ast.Name;
import org.python.antlr.ast.Num;
import org.python.antlr.ast.Str;
import org.python.antlr.base.expr;

/** Parameter-name hints before literal arguments of calls to Java methods and constructors. */
public final class InlayHints {
    private InlayHints() {}

    /** Never throws; only hints that start inside {@code range}. */
    public static List<InlayHint> hints(final Analysis a, final Range range) {
        final List<InlayHint> out = new ArrayList<InlayHint>();
        try {
            final Positions pos = a.parsed().positions;
            new Visitor() {
                @Override
                public Object visitCall(Call c) throws Exception {
                    try {
                        call(a, pos, c, range, out);
                    } catch (RuntimeException e) {
                        // one odd call must not hide the hints of the rest
                    }
                    traverse(c);
                    return null;
                }
            }.visit((PythonTree) a.parsed().ast);
        } catch (Exception e) {
            // no hints
        }
        return out;
    }

    private static void call(Analysis a, Positions pos, Call c, Range range, List<InlayHint> out) {
        if (c.getInternalStarargs() != null || c.getInternalKwargs() != null) return;
        List<expr> args = c.getInternalArgs();
        if (args.isEmpty() || !anyLiteral(args)) return;
        int keywords = c.getInternalKeywords() == null ? 0 : c.getInternalKeywords().size();
        int arity = args.size() + keywords;

        expr func = c.getInternalFunc();
        List<Callables.Overload> overloads;
        String name;
        if (func instanceof Attribute) {
            Attribute at = (Attribute) func;
            Range recvEnd = pos.range(at.getInternalValue());
            TypeRef recv = a.typeAt(recvEnd.endLine, recvEnd.endCol);
            name = at.getInternalAttr();
            if (recv.kind == TypeKind.UNKNOWN) return;
            overloads = Callables.resolve(a, recv, name, null);
        } else if (func instanceof Name) {
            Range fr = pos.range(func);
            TypeRef t = a.typeAt(fr.endLine, fr.endCol);
            name = ((Name) func).getInternalId();
            if (t.kind != TypeKind.JAVA_CLASS) return;
            overloads = Callables.resolve(a, null, name, t);
        } else {
            return;
        }
        if (arity == 1 && name.startsWith("set") && name.length() > 3 && func instanceof Attribute) return;

        ClassIndex index = a.engine().classes();
        List<TypeRef> argTypes = new ArrayList<TypeRef>();
        for (expr e : args) {
            Range r = pos.range(e);
            argTypes.add(a.typeAt(r.endLine, r.endCol));
        }
        Callables.Overload chosen = null;
        for (Callables.Overload o : overloads) {
            if (!o.java || o.names == null || o.varargs || o.params.size() != arity) continue;
            boolean fits = true;
            for (int i = 0; i < args.size() && fits; i++) fits = Callables.compatible(index, argTypes.get(i), o.types.get(i));
            if (fits) {
                chosen = o;
                break;
            }
        }
        if (chosen == null) return;
        for (int i = 0; i < args.size(); i++) {
            expr e = args.get(i);
            if (!literal(e)) continue;
            Range r = pos.range(e);
            if (inside(range, r.startLine, r.startCol)) out.add(new InlayHint(r.startLine, r.startCol, chosen.names.get(i) + ":"));
        }
    }

    private static boolean anyLiteral(List<expr> args) {
        for (expr e : args) if (literal(e)) return true;
        return false;
    }

    private static boolean literal(expr e) {
        if (e instanceof Str || e instanceof Num) return true;
        if (!(e instanceof Name)) return false;
        String id = ((Name) e).getInternalId();
        return id.equals("None") || id.equals("True") || id.equals("False");
    }

    private static boolean inside(Range r, int line, int col) {
        boolean afterStart = line > r.startLine || line == r.startLine && col >= r.startCol;
        boolean beforeEnd = line < r.endLine || line == r.endLine && col <= r.endCol;
        return afterStart && beforeEnd;
    }
}
