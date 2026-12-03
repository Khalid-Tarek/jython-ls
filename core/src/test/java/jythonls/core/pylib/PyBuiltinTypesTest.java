package jythonls.core.pylib;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashSet;
import java.util.Set;
import jythonls.core.types.TypeKind;
import jythonls.core.types.TypeRef;
import org.junit.jupiter.api.Test;

class PyBuiltinTypesTest {
    private static Set<String> names(String type) {
        Set<String> out = new HashSet<String>();
        for (PyMember m : PyBuiltinTypes.members(type)) out.add(m.name);
        return out;
    }

    @Test
    void strMembersComeFromRuntime() {
        Set<String> n = names("str");
        assertTrue(n.containsAll(java.util.Arrays.asList("split", "startswith", "join")), n.toString());
        assertFalse(n.contains("__len__"));
        assertFalse(PyBuiltinTypes.doc("str", "split").isEmpty());
        System.out.println("str members: " + n.size());
    }

    @Test
    void everyListedTypeHasMembers() {
        for (String t : new String[] {"str", "unicode", "int", "long", "float", "bool", "list", "tuple",
                "dict", "set", "file", "NoneType"}) {
            if (t.equals("NoneType")) continue; // has only dunders
            assertFalse(PyBuiltinTypes.members(t).isEmpty(), t);
        }
        assertTrue(names("dict").contains("keys"));
        assertTrue(names("file").contains("readline"));
    }

    @Test
    void returnTables() {
        TypeRef split = PyBuiltinTypes.returnTypeOf("str", "split");
        assertEquals(TypeKind.PY_INSTANCE, split.kind);
        assertEquals("builtins.list", split.name);
        assertEquals(TypeRef.pyInstance("builtins.str"), split.element);
        assertEquals(TypeRef.pyInstance("builtins.str"), PyBuiltinTypes.returnTypeOf("str", "strip"));
        assertEquals(TypeKind.UNKNOWN, PyBuiltinTypes.returnTypeOf("dict", "get").kind);
        assertEquals(TypeRef.pyInstance("builtins.int"), PyBuiltinTypes.builtinFunctionReturn("len"));
        assertEquals(TypeRef.pyInstance("builtins.file"), PyBuiltinTypes.builtinFunctionReturn("open"));
        assertEquals(TypeKind.UNKNOWN, PyBuiltinTypes.builtinFunctionReturn("nosuch").kind);
    }
}
