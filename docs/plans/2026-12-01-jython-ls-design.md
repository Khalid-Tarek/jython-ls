# jython-ls design

Date: 2026-12-01. Status: approved by Khalid 2026-12-01.

## Intent

Jython has no real editor support. Pyright, Pylance and Jedi read Python 3 only, so `print "x"` and `except X, e:` break them, and none of them understand Java classes. Khalid has wanted a Jython linter and language server for a long time.

`jython-ls` is a standalone **language server for Jython 2.7** (Python 2.7 syntax + Java interop), released on GitHub. It knows nothing about any particular host application. Any editor that speaks LSP (VS Code, JetBrains through LSP4IJ, Neovim, Monaco) can use it.

Its first real host is a browser code editor inside an enterprise application, through a plugin that lives in the host's own repo. That plugin is why the engine has a host hook, but nothing host-specific is in this repo.

## Goals

- Understand Jython 2.7 code exactly as Jython parses it.
- Resolve Java classes from a classpath the user supplies (jars and folders), including overloads, static members and Jython's bean-property access (`obj.foo` for `getFoo()`).
- Provide these LSP features:

| Feature | LSP method |
|---|---|
| Diagnostics | `textDocument/publishDiagnostics` |
| Completion (context-aware, incl. snippets) | `textDocument/completion` |
| Signature help | `textDocument/signatureHelp` |
| Hover docs | `textDocument/hover` |
| Go to definition | `textDocument/definition` |
| Find references | `textDocument/references` |
| Rename | `textDocument/rename`, `prepareRename` |
| Semantic highlighting | `textDocument/semanticTokens/full` |
| Inlay hints | `textDocument/inlayHint` |

- A **host hook** so an embedding application can add implicit globals, typed return values and completions inside string arguments (how a host plugin teaches it a `record` global, `getRecords("CUSTOMER")` and `getParent()`).
- Run **inside another JVM as a library** (no LSP transport) and **standalone over stdio** for IDEs.

## Non-goals

- No host-application or other vendor knowledge, jars, indexes or docs in this repo or its releases.
- No Python 3 support.
- No running or debugging code. No formatter (maybe later).
- No cross-file project analysis in v1: one document plus the classpath plus Jython's stdlib. Imports of other `.py` files in the workspace are a later milestone.

## Anti-goals (a failure even if it works)

- Shipping anything derived from proprietary jars.
- Wrong confident answers: a completion list full of things that don't apply in that spot (the problem many host editors have today). When the engine does not know a type, it offers less, not more.
- A server that runs code: Java classes are inspected without running static initializers.

## Constraints

- **Two builds.** Older enterprise hosts run Java 8 with Jython 2.7.1; newer ones run Java 17 with Jython 2.7.4. Khalid wants two artifacts:
  - `jython-ls-<v>-java8.jar`, compiled `--release 8`
  - `jython-ls-<v>-java17.jar`, compiled `--release 17`

  Same source for both. Source must therefore compile on Java 8 (no `var`, records, text blocks).
- **The stdio launcher** uses lsp4j, which needs Java 11+, so the IDE launcher ships only in the modern build. Library use (inside a host) needs no lsp4j.
- **Parser = Jython's own.** Hosts ship Jython 2.7.1 or later with `org.python.antlr`. Standalone, depend on `org.python:jython-slim` or `jython-standalone` 2.7.x. Inside a host, use the host's Jython (do not bundle a second copy).
- **Stdlib source.** Jython's `Lib/*.py` comes from a `jythonHome` setting (an installed Jython or a `jython-standalone` jar); a host passes its own. Without it, only builtins are known. The release does not bundle the stdlib.
- **No class initialization.** Classpath classes load with `Class.forName(name, false, loader)` in an isolated `URLClassLoader`; inside a host, the host passes its own loader.
- **Performance:** completion, hover and signature help under 100 ms p95 on a 2,000-line file on a laptop; a full parse plus analysis under 150 ms. Results cached per document version.

## Approaches considered

| | Picked? | Why |
|---|---|---|
| **Java, Jython's own parser, reflection** | ✅ | Jython is a JVM language: exact grammar, native Java type knowledge, runs inside a host's JVM unchanged, and as a jar for IDEs. |
| TypeScript (tree-sitter + Node LSP) | ❌ | Can't run inside a host JVM (no Node); would need its own `.class` reader; Python 2 grammar only approximate. |
| Python (parso + pygls) | ❌ | Only runs in a host under Jython 2.7 (slow, dated); needs a Java class-file library. |

Server-side was chosen over client-side for a browser-editor host: the browser sends text and cursor and gets answers, so no class data leaves the server and live data is reachable.

## Architecture

```
jython-ls/
├─ core/       library, Java 8: parse, analyse, answer. No LSP types.
│   ├─ parse    Jython parser wrapper → AST + syntax errors (with recovery)
│   ├─ model    scopes, symbols, types (PyType, JavaType, ModuleType, Unknown)
│   ├─ java     classpath → JavaType (reflection, overloads, bean props, statics, packages)
│   ├─ stdlib   Jython Lib/*.py and builtins, analysed on demand and cached
│   ├─ infer    flow-light inference (below)
│   ├─ features one class per feature: Completion, Hover, Signature, Definition, References, Rename, SemanticTokens, InlayHints, Diagnostics
│   └─ host     HostHook interface (below)
└─ server/     stdio LSP server over lsp4j, modern build only: maps core results to LSP.
```

Core API in one line: `Analysis a = engine.analyse(uri, text, version); a.completion(line, col)` and the like, returning plain Java objects. The LSP server and a host servlet are both thin adapters over it.

### Type inference (v1 scope)

- Literals, builtins, `import`/`from … import` of Java packages and classes and stdlib modules.
- Assignment: a name's type = the type of its last assignment above the cursor in the same scope (straight-line; branches merge to a union, loops ignored).
- Calls: Java method return types (overload chosen by argument count, then by known argument types); Python functions defined in the file: return type from their `return` statements.
- Attributes: Java fields, methods, bean properties; Python class members defined in the file.
- `for x in <Java Iterable/array>`: element type from generics when known.
- Anything else is `Unknown`, and `Unknown` produces **no** member completions and **no** "unknown attribute" diagnostics.

### Diagnostics (v1)

| Rule | Severity |
|---|---|
| Syntax error | error |
| Undefined name (after builtins, host globals, imports) | error |
| `from X import Y` where X is a known Java package/class and Y does not exist | error |
| Attribute not found on a known Java type | warning |
| No Java overload takes that many arguments | warning |
| Unused import / unused local | hint (faded) |

### Completion contexts

| Cursor after | Offers |
|---|---|
| `import ` / `from ` | top-level packages and modules |
| `from a.b import ` | members of `a.b`: sub-packages, classes, module names |
| `x.` with known type | members of that type |
| `x.` with Unknown | nothing (word completion is the editor's own) |
| start of a statement | names in scope, keywords, snippets |
| inside a string argument | whatever the host hook returns for that call and position; else nothing |

Code being typed is almost always broken (`context.` alone is a syntax error), so completion must work on broken text: parse with recovery, and if the cursor's statement is lost, re-parse with that statement cut at the cursor and completed with a placeholder name. Tests cover each row above on half-typed lines.

### Snippets

Served as completion items of kind Snippet, only at statement start. Core ships generic ones (`for`, `while`, `try/except/finally`, `def`, `class`, `if __name__`). A host adds its own through the hook, each with a guard (e.g. "only when `context` is a global"). Snippet placeholders may chain into string-argument completion.

### Host hook

```java
interface HostHook {
  Map<String, TypeRef> globals(DocumentContext doc);                 // implicit variables
  TypeRef returnType(CallSite call, TypeRef receiver);               // refine e.g. getRecords("CUSTOMER") → set of CUSTOMER; null = default
  List<CompletionItem> stringArgument(CallSite call, int argIndex, TypeRef receiver, String prefix);
  List<Snippet> snippets(DocumentContext doc);
  String docs(JavaMember member);                                    // optional extra docs for hover
}
```

`TypeRef` can carry a host-defined tag (for example the object name), so the refined type flows through assignments and `getParent()` calls. `DocumentContext` is an opaque map the host fills (for example script kind, file role).

### Go to definition

- Python names in the file: jump to the definition.
- Stdlib module members: open the `.py` from Jython's `Lib` (served as a read-only document).
- Java classes and members: a read-only virtual document showing the class signature (fields, constructors, methods); if a `-sources.jar` sits next to the jar, the real source. Decompiling is out of scope for v1.

### Hover

Signature plus docs. Java docs come from a `-sources.jar` Javadoc comment when present, otherwise the signature only; the host hook can add docs.

## Milestones

1. **Skeleton and diagnostics.** Build with two targets, parser wrapper, scopes, builtins, syntax / undefined-name / unused diagnostics. Usable as a Jython linter (CLI: `java -jar jython-ls.jar lint file.py`).
2. **Java interop.** Classpath, import and member completion, signature help, hover, inlay hints (parameter names).
3. **Navigation.** Definition, references, rename, semantic tokens.
4. **Release.** stdio server, README (VS Code config, JetBrains LSP4IJ, Neovim), GitHub release with both jars. VS Code extension as a follow-up.
5. **Host hook hardening** alongside the first host plugin.

## Repo

- Name `jython-ls`, own git repo at `C:\Users\khali\Documents\Projects\jython-ls`, published to GitHub.
- Standard layout (README, AGENTS.md/CLAUDE.md, LICENSE, SECURITY.md, `.gitignore`, `docs/`, `tests/`).
- Gradle (wrapper) with toolchains; JUnit 5. Tests are Jython snippets with expected results (`fixtures/*.py` + expected JSON) plus a tiny fake classpath built from test classes.

## Left to the builder

- Package names, class layout inside `core`.
- Parser error recovery approach (Jython's `ListErrorHandler` or re-parse with the broken line blanked).
- Exact semantic token legend.

## Open

- License: **Apache-2.0** (decided).
- Modern host Java version: 17 (resolved).
