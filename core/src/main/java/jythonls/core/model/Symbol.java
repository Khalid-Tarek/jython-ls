package jythonls.core.model;

import java.util.ArrayList;
import java.util.List;
import jythonls.core.Range;

/** A name bound in a scope, with every place that binds it and every place that reads it. */
public final class Symbol {
    public final String name;
    /** Kind of the first binding; a name declared {@code global} but never bound at module level is GLOBAL. */
    public final SymbolKind kind;
    public final Scope scope;
    public final List<Range> definitions = new ArrayList<Range>();
    public final List<Range> uses = new ArrayList<Range>();
    /** True if any binding came from tuple or list unpacking ({@code a, b = t}). */
    public boolean unpacked;

    Symbol(String name, SymbolKind kind, Scope scope) {
        this.name = name;
        this.kind = kind;
        this.scope = scope;
    }

    @Override
    public String toString() {
        return kind + " " + name + " defs=" + definitions.size() + " uses=" + uses.size();
    }
}
