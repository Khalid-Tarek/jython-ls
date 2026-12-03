# Changelog

All notable changes to this project are documented here.

## [Unreleased]

### Changed

- CI and release workflows use `actions/setup-java@v5` (v4 is deprecated).

## [0.1.0] - 2026-12-03

### Changed

- README rewritten (with a demo GIF, `docs/assets/demo.gif`): pitch, badges, quick start with real CLI output, feature and editor tables; duplicate Limits sections merged; Releases download links instead of snapshot paths. Design and plan docs no longer name any host application. Examples, tests and `--globals` help text use generic names (`context`, `log`) instead of host-specific ones.

### Fixed

- `:server:jar` failed on a clean checkout (`Cannot expand ZIP '.../core/build/classes/modern'`): the jar's contents are now resolved at execution time and the task depends on `:core:compileJavaModern`.
- The VS Code extension failed to activate (`Cannot find module 'vscode-languageclient/node'`) because the `.vsix` left out its runtime dependency; `.vscodeignore` no longer excludes `node_modules` (dev dependencies are still pruned by `vsce`).
- `String("x")` from `java.lang` is a Java `String` instance: Java members (`trim`, `toUpperCase`, `equalsIgnoreCase`, ...) complete and hover with Javadoc. Values Java methods return, and string literals, stay Python `str`. `String.valueOf`, `String.format` and the other statics keep resolving on the Java class.
- Semantic tokens on a 2,000-line file took about 230 ms, now about 55 ms: the attribute scan re-split the whole document once per attribute.

### Added

- `CONTRIBUTING.md`, bug and feature issue templates, a pull request template, and private vulnerability reporting in `SECURITY.md`.
- Javadoc doc paths (`docPaths` in `EngineConfig`, `--docpath`, the server's `docPaths` option, the `jythonls.docPaths` VS Code setting): `-sources.jar`, JDK `src.zip` (module-prefixed or not), source folders, `-javadoc.jar`, Javadoc HTML zips and folders (Java 8 and modern anchors), opened lazily with bounded caches. The JDK's own `src.zip` is used automatically for `java.*` when no doc path covers it. Hover shows class and field docs too, and the docs of each remaining overload.
- PEP 484 type comments for parameters (`# type: (A, B) -> C` and per-argument `# type: A`) and variables (`x = f()  # type: A`), resolved through the file's imports, classes and builtins; `List[X]` and `Optional[X]` supported. New warning `unresolved-type-comment`.
- Call-site parameter inference: a parameter takes the type that every call in the same file passes (positional or keyword, methods without `self`, constructors through `__init__`); mixed types give a union, unknown arguments keep it unknown, and defaults count as call-site types. Used by completion and hover, not by diagnostics.
- Jython 2.7 parsing, lint diagnostics, and a command-line linter.
- Java classpath inspection and Jython built-in and standard-library support.
- Context-aware completion, signature help, hover documentation, and parameter-name inlay hints.
- Host hooks for typed globals, refined return types, string argument completion, snippets, and documentation.
- Definition, references, document highlights, rename, semantic tokens, and read-only virtual documents.
- Self-contained stdio LSP server for Java 17 and newer.
- VS Code extension with Java version checks, configuration, restart, and log commands.
- CI build and tagged release workflows, editor setup, and core embedding guide.
- Java 8 and Java 17 thin core jars, plus the CLI jar.

[Unreleased]: https://github.com/Khalid-Tarek/jython-ls/compare/v0.1.0...HEAD
[0.1.0]: https://github.com/Khalid-Tarek/jython-ls/releases/tag/v0.1.0
