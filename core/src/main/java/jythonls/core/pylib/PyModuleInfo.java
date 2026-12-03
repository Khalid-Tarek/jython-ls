package jythonls.core.pylib;

import java.util.List;

public final class PyModuleInfo {
    public final String name;
    public final String doc;
    private final List<PyMember> members;

    PyModuleInfo(String name, String doc, List<PyMember> members) {
        this.name = name;
        this.doc = doc == null ? "" : doc;
        this.members = members;
    }

    public List<PyMember> members() { return members; }
}
