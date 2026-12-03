package jythonls.core.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import java.util.Set;
import java.util.TreeSet;
import org.junit.jupiter.api.Test;
import org.python.core.Py;
import org.python.core.PyObject;
import org.python.core.PyStringMap;

class BuiltinsTest {
    /** Added by Jython's site module, so absent from the bare runtime dict. */
    private static final Set<String> SITE = new TreeSet<String>(
            Arrays.asList("exit", "quit", "help", "copyright", "credits", "license"));

    @Test
    void matchesJythonRuntimePlusSiteNames() {
        PyObject builtins = Py.getSystemState().getBuiltins();
        Set<String> runtime = new TreeSet<String>();
        for (Object k : ((PyStringMap) builtins).keys()) {
            String name = k.toString();
            if (!name.startsWith("_")) runtime.add(name);
        }
        runtime.addAll(SITE);
        Set<String> ours = new TreeSet<String>();
        for (String name : Builtins.NAMES) {
            if (!name.startsWith("_")) ours.add(name);
        }
        assertEquals(runtime, ours);
    }

    @Test
    void includesModuleAttributes() {
        for (String n : new String[] {"__name__", "__file__", "__doc__", "__builtins__", "__package__"}) {
            assertTrue(Builtins.NAMES.contains(n), n);
        }
    }
}
