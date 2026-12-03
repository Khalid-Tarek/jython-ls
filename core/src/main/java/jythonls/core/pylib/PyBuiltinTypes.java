package jythonls.core.pylib;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import jythonls.core.types.TypeRef;
import org.python.core.Py;
import org.python.core.PyList;
import org.python.core.PyObject;

/** Members of Jython's builtin types, read from the runtime; return types from a small hand table. */
public final class PyBuiltinTypes {
    private static final Map<String, List<PyMember>> CACHE = new ConcurrentHashMap<String, List<PyMember>>();
    private static final Map<String, TypeRef> RETURNS = new HashMap<String, TypeRef>();
    private static final Map<String, TypeRef> FUNCTIONS = new HashMap<String, TypeRef>();

    private PyBuiltinTypes() {}

    static TypeRef py(String n) { return TypeRef.pyInstance("builtins." + n); }

    static TypeRef list(String elem) {
        TypeRef l = py("list");
        return elem == null ? l : l.withElement(py(elem));
    }

    static {
        for (String m : new String[] {"strip", "lstrip", "rstrip", "lower", "upper", "replace", "join", "format",
                "title", "capitalize", "center", "ljust", "rjust", "zfill", "swapcase", "encode", "decode"}) {
            RETURNS.put("str." + m, py("str"));
        }
        for (String m : new String[] {"find", "rfind", "index", "rindex", "count"}) RETURNS.put("str." + m, py("int"));
        for (String m : new String[] {"startswith", "endswith", "isdigit", "isalpha", "isalnum", "isspace",
                "islower", "isupper"}) {
            RETURNS.put("str." + m, py("bool"));
        }
        RETURNS.put("str.split", list("str"));
        RETURNS.put("str.rsplit", list("str"));
        RETURNS.put("str.splitlines", list("str"));
        for (String m : new String[] {"strip", "lower", "upper", "replace", "join"}) RETURNS.put("unicode." + m, py("unicode"));
        RETURNS.put("unicode.split", list("unicode"));
        RETURNS.put("dict.keys", list(null));
        RETURNS.put("dict.values", list(null));
        RETURNS.put("dict.items", list(null));
        RETURNS.put("dict.copy", py("dict"));
        RETURNS.put("dict.has_key", py("bool"));
        RETURNS.put("list.index", py("int"));
        RETURNS.put("list.count", py("int"));
        RETURNS.put("file.read", py("str"));
        RETURNS.put("file.readline", py("str"));
        RETURNS.put("file.readlines", list("str"));
        // dict.get, list.pop and similar stay unknown on purpose

        for (String f : new String[] {"len", "int", "ord", "hash", "id", "cmp"}) FUNCTIONS.put(f, py("int"));
        for (String f : new String[] {"str", "repr", "chr", "raw_input", "hex", "oct", "bin"}) FUNCTIONS.put(f, py("str"));
        for (String f : new String[] {"isinstance", "issubclass", "callable", "hasattr", "bool"}) FUNCTIONS.put(f, py("bool"));
        for (String f : new String[] {"float"}) FUNCTIONS.put(f, py("float"));
        FUNCTIONS.put("long", py("long"));
        FUNCTIONS.put("unicode", py("unicode"));
        FUNCTIONS.put("range", list("int"));
        FUNCTIONS.put("xrange", py("xrange"));
        FUNCTIONS.put("open", py("file"));
        FUNCTIONS.put("file", py("file"));
        FUNCTIONS.put("dir", list("str"));
        FUNCTIONS.put("list", list(null));
        FUNCTIONS.put("sorted", list(null));
        FUNCTIONS.put("tuple", py("tuple"));
        FUNCTIONS.put("dict", py("dict"));
        FUNCTIONS.put("set", py("set"));
    }

    /** Non-underscore members of a builtin type, from the runtime's {@code dir()}. Empty for unknown types. */
    public static List<PyMember> members(String typeName) {
        List<PyMember> out = CACHE.get(typeName);
        if (out == null) {
            out = read(typeName);
            CACHE.put(typeName, out);
        }
        return out;
    }

    public static TypeRef returnTypeOf(String typeName, String member) {
        TypeRef t = RETURNS.get(typeName + "." + member);
        return t == null ? TypeRef.unknown() : t;
    }

    public static TypeRef builtinFunctionReturn(String name) {
        TypeRef t = FUNCTIONS.get(name);
        return t == null ? TypeRef.unknown() : t;
    }

    /** The runtime {@code __doc__} of a member, empty when none. */
    public static String doc(String typeName, String member) {
        for (PyMember m : members(typeName)) if (m.name.equals(member)) return m.doc;
        return "";
    }

    private static List<PyMember> read(String typeName) {
        PyObject type;
        try {
            type = typeName.equals("NoneType") ? Py.None.getType()
                    : Py.getSystemState().getBuiltins().__finditem__(typeName);
        } catch (RuntimeException e) {
            type = null;
        }
        if (type == null) return Collections.emptyList();
        List<PyMember> out = new ArrayList<PyMember>();
        PyObject names = Py.getSystemState().getBuiltins().__getitem__(Py.newString("dir")).__call__(type);
        for (Object o : (PyList) names) {
            String n = o.toString();
            if (n.startsWith("_")) continue;
            String doc = null;
            TypeRef t = TypeRef.unknown();
            try {
                PyObject v = type.__getattr__(n);
                PyObject d = v.__findattr__("__doc__");
                if (d != null && d != Py.None) doc = d.toString();
                if (v.isCallable()) t = TypeRef.pyFunction(typeName + "." + n);
            } catch (RuntimeException e) {
                // attribute not readable on the type object: keep name only
            }
            out.add(new PyMember(n, t, doc, null));
        }
        return Collections.unmodifiableList(out);
    }
}
