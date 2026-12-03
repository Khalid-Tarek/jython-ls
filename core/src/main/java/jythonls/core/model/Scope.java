package jythonls.core.model;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import jythonls.core.Range;

public final class Scope {
    public final ScopeKind kind;
    public final Scope parent;
    public final Range range;
    private final Map<String, Symbol> symbols = new LinkedHashMap<String, Symbol>();
    private final List<Scope> children = new ArrayList<Scope>();
    private final List<Unresolved> unresolved = new ArrayList<Unresolved>();
    private boolean starImportOrExec;
    /** Names declared {@code global} in this (non-module) scope; they bind in the module scope. */
    final java.util.Set<String> globalNames = new java.util.HashSet<String>();

    Scope(ScopeKind kind, Scope parent, Range range) {
        this.kind = kind;
        this.parent = parent;
        this.range = range;
        if (parent != null) parent.children.add(this);
    }

    /** Names bound directly in this scope, in first-binding order. */
    public Map<String, Symbol> symbols() {
        return symbols;
    }

    public List<Scope> children() {
        return children;
    }

    /** Reads in this scope that no scope can supply. */
    public List<Unresolved> unresolved() {
        return unresolved;
    }

    /**
     * True if this scope itself has {@code from x import *} or {@code exec}, or the Binder cannot
     * know all of its names (a {@code def} whose header was repaired). Callers check enclosing scopes.
     */
    public boolean hasStarImportOrExec() {
        return starImportOrExec;
    }

    void markStarImportOrExec() {
        starImportOrExec = true;
    }

    /**
     * Python 2 lookup: this scope, then enclosing scopes, skipping class scopes (a class body is
     * not visible from the functions in it), up through the module, host and builtin scopes.
     */
    public Symbol resolve(String name) {
        Symbol s = symbols.get(name);
        if (s != null) return s;
        for (Scope p = parent; p != null; p = p.parent) {
            if (p.kind == ScopeKind.CLASS) continue;
            s = p.symbols.get(name);
            if (s != null) return s;
        }
        return null;
    }

    Symbol declare(String name, SymbolKind kind) {
        Symbol s = symbols.get(name);
        if (s == null) {
            s = new Symbol(name, kind, this);
            symbols.put(name, s);
        }
        return s;
    }

    public static final class Unresolved {
        public final String name;
        public final Range range;

        Unresolved(String name, Range range) {
            this.name = name;
            this.range = range;
        }

        @Override
        public String toString() {
            return name + "@" + range;
        }
    }
}
