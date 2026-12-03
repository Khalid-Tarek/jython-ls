package jythonls.core.model;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

/** Names a Jython 2.7 module can use without defining them. Checked against the runtime by BuiltinsTest. */
public final class Builtins {
    private Builtins() {}

    public static final Set<String> NAMES = Collections.unmodifiableSet(new HashSet<String>(Arrays.asList(
            // exceptions and constants
            "ArithmeticError", "AssertionError", "AttributeError", "BaseException", "BufferError",
            "BytesWarning", "DeprecationWarning", "EOFError", "Ellipsis", "EnvironmentError",
            "Exception", "False", "FloatingPointError", "FutureWarning", "GeneratorExit", "IOError",
            "ImportError", "ImportWarning", "IndentationError", "IndexError", "KeyError",
            "KeyboardInterrupt", "LookupError", "MemoryError", "NameError", "None", "NotImplemented",
            "NotImplementedError", "OSError", "OverflowError", "PendingDeprecationWarning",
            "ReferenceError", "RuntimeError", "RuntimeWarning", "StandardError", "StopIteration",
            "SyntaxError", "SyntaxWarning", "SystemError", "SystemExit", "TabError", "True",
            "TypeError", "UnboundLocalError", "UnicodeDecodeError", "UnicodeEncodeError",
            "UnicodeError", "UnicodeTranslateError", "UnicodeWarning", "UserWarning", "ValueError",
            "Warning", "ZeroDivisionError",
            // functions and types
            "abs", "all", "any", "apply", "basestring", "bin", "bool", "buffer", "bytearray", "bytes",
            "callable", "chr", "classmethod", "cmp", "coerce", "compile", "complex", "delattr", "dict",
            "dir", "divmod", "enumerate", "eval", "execfile", "file", "filter", "float", "format",
            "frozenset", "getattr", "globals", "hasattr", "hash", "hex", "id", "input", "int", "intern",
            "isinstance", "issubclass", "iter", "len", "list", "locals", "long", "map", "max",
            "memoryview", "min", "next", "object", "oct", "open", "ord", "pow", "print", "property",
            "range", "raw_input", "reduce", "reload", "repr", "reversed", "round", "set", "setattr",
            "slice", "sorted", "staticmethod", "str", "sum", "super", "tuple", "type", "unichr",
            "unicode", "vars", "xrange", "zip",
            // added by the site module
            "copyright", "credits", "exit", "help", "license", "quit",
            // module attributes and hidden builtins
            "__debug__", "__import__", "__name__", "__file__", "__doc__", "__builtins__", "__package__")));
}
