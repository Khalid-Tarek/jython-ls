# Embedding jython-ls core

Use the Java 8 or Java 17 thin core jar with the host's existing Jython runtime. The core does not launch a server and does not bundle Jython. Add the selected jar and Jython runtime to the host application's classpath.

## Engine configuration and class loading

```java
EngineConfig config = new EngineConfig();
config.classpath.add(new File("/workspace/lib/host-api.jar"));
config.jythonHome = new File("/opt/jython"); // optional; null means builtins only
config.extraSources.add(new HostClassSource(hostClassLoader));
Engine engine = new Engine(config);
Analysis analysis = engine.analyse("file:///script.py", source, DocumentContext.EMPTY);
List<Diagnostic> diagnostics = analysis.diagnostics();
```

## Javadoc

Hover, completion and signature help show Javadoc for Java members and classes. It comes from the `-sources.jar` next to each classpath jar, then from `config.docPaths`, then from the host hook's `docs(JavaMember)`:

```java
config.docPaths.add(new File("/opt/docs/host-api-javadoc.jar")); // -javadoc.jar or Javadoc HTML zip or folder
config.docPaths.add(new File("/opt/docs/host-api-sources.jar")); // -sources.jar, src.zip or a source folder
```

Each entry is opened the first time a class from it is needed (never at start-up) and parsed pages are kept in a small LRU cache. A path that does not exist simply has no docs. Javadoc HTML is read for the class description and, per member, its description and the Parameters, Returns and Throws lists (Java 8 anchors such as `name-java.lang.String-` and the modern `name(java.lang.String)` ids); overloads are matched by parameter types. If nothing in `docPaths` has a `java.*` class, the JDK's `src.zip` is tried: `<java.home>/lib/src.zip`, `<java.home>/src.zip`, `<java.home>/../src.zip`; set `config.javaHome` to use another JDK's, or `config.includeJdk = false` to skip it. A host that keeps its own documentation overrides `HostHook.docs(JavaMember)`; it is asked last.

## Parameter types

A parameter with no declared type takes the type that every call in the same file passes it, or the type written in a `# type:` comment (see the README). Both feed completion, hover and signature help; only type comments can also be reported (`unresolved-type-comment`). A host does not configure either.

Implement `ClassSource` when the host should resolve classes from its own class loader instead of a separate jar classpath. `load` must not initialize a class; use `Class.forName(name, false, loader)`. Its `packages()` and `classes(packageName)` methods provide names for import completion.

## Typed injected globals

The hook can describe globals that the host injects into each script:

```java
config.hook = new HostHookAdapter() {
    @Override
    public Map<String, TypeRef> globals(DocumentContext context) {
        Map<String, TypeRef> names = new HashMap<>();
        names.put("context", TypeRef.javaInstance("java.util.HashMap"));
        return names;
    }
};
```

Include the corresponding class in `classpath` or expose it from the host `ClassSource`. `analysis.completion(line, column)` can then offer members after `context.`.

## Refined returns and string arguments

`returnType` can refine generic host APIs. A host tag preserves context through a result for later hook calls:

```java
config.hook = new HostHookAdapter() {
    @Override
    public TypeRef returnType(CallSite call, DocumentContext context) {
        if ("getParent".equals(call.method) && call.receiverType != null && call.receiverType.tag != null) {
            return TypeRef.javaInstance("example.api.Owner").withTag(call.receiverType.tag);
        }
        if ("getSet".equals(call.method) && !call.stringArgs.isEmpty()) {
            return TypeRef.javaInstance("java.util.HashMapSet").withTag(call.stringArgs.get(0));
        }
        return null; // use the inferred Java return type
    }

    @Override
    public List<CompletionItem> stringArgument(CallSite call, String prefix, DocumentContext context) {
        if (!"getSet".equals(call.method)) return Collections.emptyList();
        return Arrays.asList(new CompletionItem("CUSTOMER", CompletionKind.VALUE),
                             new CompletionItem("ORDER", CompletionKind.VALUE));
    }
};
```

`CallSite` supplies the method name, receiver type, literal string arguments, active argument index and source range. `DocumentContext` carries host-owned metadata, such as the script kind or file role. Hooks should return null/empty values when they have no additional knowledge.
