package jythonls.core.pylib;

import jythonls.core.types.TypeRef;

/** A member of a Python type or module. */
public final class PyMember {
    public final String name;
    public final TypeRef type;
    /** Docstring, never null (empty when there is none). */
    public final String doc;
    /** Display like {@code dumps(obj, skipkeys=..., *args)}; null when unknown. */
    public final String signature;

    public PyMember(String name, TypeRef type, String doc, String signature) {
        this.name = name;
        this.type = type;
        this.doc = doc == null ? "" : doc;
        this.signature = signature;
    }

    @Override
    public String toString() { return name; }
}
