package jythonls.core.pylib;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.Charset;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import jythonls.core.model.Binder;
import jythonls.core.model.Scope;
import jythonls.core.model.Symbol;
import jythonls.core.model.SymbolKind;
import jythonls.core.parse.ParsedModule;
import jythonls.core.parse.Parser;
import jythonls.core.types.TypeRef;
import org.python.antlr.ast.Assign;
import org.python.antlr.ast.ClassDef;
import org.python.antlr.ast.Expr;
import org.python.antlr.ast.FunctionDef;
import org.python.antlr.ast.Import;
import org.python.antlr.ast.Name;
import org.python.antlr.ast.Num;
import org.python.antlr.ast.Str;
import org.python.antlr.ast.alias;
import org.python.antlr.ast.arguments;
import org.python.antlr.base.expr;
import org.python.antlr.base.stmt;
import org.python.core.Py;
import org.python.core.PyList;
import org.python.core.PyObject;
import org.python.core.imp;

/**
 * Python modules: builtin modules (those in {@code sys.builtin_module_names}) are inspected through
 * the runtime; everything under {@code Lib/} of the Jython home is parsed, never imported.
 */
public final class PyModules {
    private static final PyModuleInfo MISSING = new PyModuleInfo("", "", Collections.<PyMember>emptyList());

    private final File home;
    private final Set<String> builtinNames = new TreeSet<String>();
    /** Dotted names of every {@code .py} module and package found under {@code Lib/}. */
    private final Set<String> libModules = new TreeSet<String>();
    /** Lib-relative entry path ({@code json/__init__.py}) by module name. */
    private final Map<String, String> libPaths = new HashMap<String, String>();
    private final Map<String, PyModuleInfo> cache = new ConcurrentHashMap<String, PyModuleInfo>();

    /** @param jythonHome a Jython install folder (has {@code Lib/}), a jython-standalone jar, or null for builtins only */
    public PyModules(File jythonHome) {
        this.home = jythonHome;
        for (Object o : Py.getSystemState().builtin_module_names) builtinNames.add(o.toString());
        List<String> entries = new ArrayList<String>();
        try {
            if (home != null && home.isDirectory()) {
                walk(new File(home, "Lib"), "", entries);
            } else if (home != null && home.isFile()) {
                JarFile jar = new JarFile(home);
                try {
                    for (Enumeration<JarEntry> en = jar.entries(); en.hasMoreElements(); ) {
                        String n = en.nextElement().getName();
                        if (n.startsWith("Lib/") && n.endsWith(".py")) entries.add(n.substring(4));
                    }
                } finally {
                    jar.close();
                }
            }
        } catch (IOException e) {
            // unreadable home: builtins only
        }
        for (String e : entries) {
            String dotted = e.endsWith("/__init__.py")
                    ? e.substring(0, e.length() - 12).replace('/', '.')
                    : e.substring(0, e.length() - 3).replace('/', '.');
            if (!dotted.isEmpty() && libModules.add(dotted)) libPaths.put(dotted, e);
        }
    }

    private static void walk(File dir, String prefix, List<String> out) {
        File[] kids = dir.listFiles();
        if (kids == null) return;
        for (File k : kids) {
            if (k.isDirectory()) walk(k, prefix + k.getName() + "/", out);
            else if (k.getName().endsWith(".py")) out.add(prefix + k.getName());
        }
    }

    /** True when this is a module or package found under {@code Lib/} (not a builtin module). */
    public boolean isLibModule(String dotted) { return libModules.contains(dotted); }

    public boolean exists(String dotted) {
        return builtinNames.contains(dotted) || libModules.contains(dotted) || aliasTarget(dotted) != null;
    }

    /** Builtin module names plus the top-level modules and packages under {@code Lib/}. */
    public List<String> topLevel() {
        Set<String> out = new TreeSet<String>(builtinNames);
        for (String m : libModules) if (m.indexOf('.') < 0) out.add(m);
        return new ArrayList<String>(out);
    }

    /** Direct submodules of a package (names without the package prefix). */
    public List<String> subModules(String pkg) {
        List<String> out = new ArrayList<String>();
        String start = pkg + ".";
        for (String m : libModules) {
            if (m.startsWith(start) && m.indexOf('.', start.length()) < 0) out.add(m.substring(start.length()));
        }
        return out;
    }

    /** Module contents, cached; null when the module does not exist. */
    public PyModuleInfo module(String dotted) {
        PyModuleInfo m = cache.get(dotted);
        if (m == null) {
            m = load(dotted);
            if (m == null) m = MISSING;
            cache.put(dotted, m);
        }
        return m == MISSING ? null : m;
    }

    private PyModuleInfo load(String dotted) { return load(dotted, 0); }

    private PyModuleInfo load(String dotted, int depth) {
        if (builtinNames.contains(dotted)) return runtimeModule(dotted);
        if (libModules.contains(dotted)) return parsedModule(dotted, depth);
        String target = aliasTarget(dotted);
        return target == null ? null : module(target);
    }

    // ponytail: a text match on `import X as name` anywhere in the parent (enough for os.path, which
    // picks posixpath or ntpath inside if/else); upgrade path: walk the AST and sys.modules assignments.
    private String aliasTarget(String dotted) {
        int dot = dotted.lastIndexOf('.');
        if (dot < 0 || !libModules.contains(dotted.substring(0, dot)) || libModules.contains(dotted)) return null;
        ParsedModule pm = parse(dotted.substring(0, dot));
        if (pm == null) return null;
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("^\\s*import\\s+(\\w+)\\s+as\\s+" + java.util.regex.Pattern.quote(dotted.substring(dot + 1)) + "\\s*$",
                        java.util.regex.Pattern.MULTILINE)
                .matcher(pm.text);
        while (m.find()) {
            String t = m.group(1);
            if (builtinNames.contains(t) || libModules.contains(t)) return t;
        }
        return null;
    }

    // ---- builtin modules, via the runtime --------------------------------

    private static PyModuleInfo runtimeModule(String name) {
        List<PyMember> out = new ArrayList<PyMember>();
        String doc = null;
        try {
            PyObject mod = imp.importName(name, false);
            PyObject d = mod.__findattr__("__doc__");
            if (d != null && d != Py.None) doc = d.toString();
            PyObject dir = Py.getSystemState().getBuiltins().__getitem__(Py.newString("dir")).__call__(mod);
            for (Object o : (PyList) dir) {
                String n = o.toString();
                if (n.startsWith("_")) continue;
                String mdoc = null;
                TypeRef t = TypeRef.unknown();
                try {
                    PyObject v = mod.__getattr__(n);
                    PyObject vd = v.__findattr__("__doc__");
                    if (vd != null && vd != Py.None) mdoc = vd.toString();
                    if (v.isCallable()) t = TypeRef.pyFunction(name + "." + n);
                } catch (RuntimeException e) {
                    // unreadable attribute: keep the name only
                }
                out.add(new PyMember(n, t, mdoc, null));
            }
        } catch (RuntimeException e) {
            // module failed to import: no members
        }
        return new PyModuleInfo(name, doc, Collections.unmodifiableList(out));
    }

    // ---- Lib modules, parsed ---------------------------------------------

    /** Lib-relative path ({@code json/__init__.py}) of a stdlib module, or null. */
    public String libPath(String dotted) { return libPaths.get(dotted); }

    /** Source text of a stdlib module, or null (builtin modules have none). */
    public String source(String dotted) {
        String path = libPaths.get(dotted);
        if (path == null) return null;
        try {
            byte[] bytes;
            if (home.isDirectory()) {
                bytes = Files.readAllBytes(new File(new File(home, "Lib"), path).toPath());
            } else {
                JarFile jar = new JarFile(home);
                try {
                    InputStream in = jar.getInputStream(jar.getEntry("Lib/" + path));
                    ByteArrayOutputStream buf = new ByteArrayOutputStream();
                    byte[] chunk = new byte[8192];
                    for (int n; (n = in.read(chunk)) > 0; ) buf.write(chunk, 0, n);
                    bytes = buf.toByteArray();
                } finally {
                    jar.close();
                }
            }
            return new String(bytes, Charset.forName("UTF-8"));
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    private ParsedModule parse(String dotted) {
        String text = source(dotted);
        try {
            return text == null ? null : Parser.parse("lib:" + dotted, text);
        } catch (RuntimeException e) {
            return null;
        }
    }

    private PyModuleInfo parsedModule(String dotted, int depth) {
        ParsedModule pm = parse(dotted);
        if (pm == null || !(pm.ast instanceof org.python.antlr.ast.Module)) return null;
        List<stmt> body = ((org.python.antlr.ast.Module) pm.ast).getInternalBody();
        Map<String, String> docs = new HashMap<String, String>();
        Map<String, String> sigs = new HashMap<String, String>();
        Set<String> all = null;
        for (stmt s : body) {
            if (s instanceof FunctionDef) {
                FunctionDef f = (FunctionDef) s;
                docs.put(f.getInternalName(), PySignatures.docstring(f.getInternalBody()));
                sigs.put(f.getInternalName(), f.getInternalName() + "(" + PySignatures.params(f.getInternalArgs()) + ")");
            } else if (s instanceof ClassDef) {
                ClassDef c = (ClassDef) s;
                docs.put(c.getInternalName(), PySignatures.docstring(c.getInternalBody()));
            } else if (s instanceof Assign) {
                Assign a = (Assign) s;
                if (a.getInternalTargets().size() == 1 && a.getInternalTargets().get(0) instanceof Name
                        && "__all__".equals(((Name) a.getInternalTargets().get(0)).getInternalId())) {
                    all = strings(a.getInternalValue());
                }
            }
        }
        Scope scope = Binder.bind(pm, Collections.<String>emptySet());
        List<PyMember> out = new ArrayList<PyMember>();
        for (Symbol sym : scope.symbols().values()) {
            // __all__ only adds names (os.py extends it at run time, so it is never the full list)
            boolean listed = all != null && all.contains(sym.name);
            if (!listed && (sym.name.startsWith("_") || sym.kind == SymbolKind.IMPORT)) continue;
            TypeRef t = sym.kind == SymbolKind.FUNCTION ? TypeRef.pyFunction(dotted + "." + sym.name)
                    : sym.kind == SymbolKind.CLASS ? TypeRef.pyClass(dotted + "." + sym.name) : TypeRef.unknown();
            out.add(new PyMember(sym.name, t, docs.get(sym.name), sigs.get(sym.name)));
        }
        // `from X import *` re-exports X's members (os does this with posix)
        Set<String> have = new HashSet<String>();
        for (PyMember m : out) have.add(m.name);
        java.util.regex.Matcher star = STAR_IMPORT.matcher(pm.text);
        while (depth < 3 && star.find()) {
            String target = star.group(1);
            if (target.equals(dotted) || !(builtinNames.contains(target) || libModules.contains(target))) continue;
            PyModuleInfo t = load(target, depth + 1);
            if (t != null) for (PyMember m : t.members()) if (have.add(m.name)) out.add(m);
        }
        return new PyModuleInfo(dotted, PySignatures.docstring(body), Collections.unmodifiableList(out));
    }

    private static final java.util.regex.Pattern STAR_IMPORT =
            java.util.regex.Pattern.compile("^\\s*from\\s+([\\w.]+)\\s+import\\s+\\*", java.util.regex.Pattern.MULTILINE);

    private static Set<String> strings(expr value) {
        List<expr> elts = value instanceof org.python.antlr.ast.List ? ((org.python.antlr.ast.List) value).getInternalElts()
                : value instanceof org.python.antlr.ast.Tuple ? ((org.python.antlr.ast.Tuple) value).getInternalElts() : null;
        if (elts == null) return null;
        Set<String> out = new HashSet<String>();
        for (expr e : elts) if (e instanceof Str) out.add(String.valueOf(((Str) e).getInternalS()));
        return out;
    }
}
