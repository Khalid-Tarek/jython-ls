# jython-ls

Language tooling for Jython 2.7: completion, hover, diagnostics and navigation for scripts that mix Python 2 syntax with Java classes.

[![Build](https://github.com/Khalid-Tarek/jython-ls/actions/workflows/build.yml/badge.svg)](https://github.com/Khalid-Tarek/jython-ls/actions/workflows/build.yml)
[![Release](https://img.shields.io/github/v/release/Khalid-Tarek/jython-ls?include_prereleases)](https://github.com/Khalid-Tarek/jython-ls/releases/latest)
[![License](https://img.shields.io/badge/license-Apache--2.0-blue.svg)](LICENSE)
![Java 8+ core](https://img.shields.io/badge/core-Java%208%2B-orange)
![Java 17+ server](https://img.shields.io/badge/server-Java%2017%2B-orange)

![jython-ls in VS Code: a diagnostic on an undefined name, Javadoc on hover, member completion and signature help for java.util.ArrayList](docs/assets/demo.gif)

## Why

A Jython 2.7 script looks like this:

```python
from java.util import ArrayList

names = ArrayList()
names.add("jython")
print "found", names.size()
```

Pylance and Pylint report `print "found"` as a syntax error and know nothing about `from java.util import ArrayList`, so you get red squiggles on valid code and no completion on the Java side. jython-ls parses with Jython's own parser, reads the Java classes on your classpath, and understands both halves.

## Who is it for

Anyone writing Jython 2.7 scripts: standalone Jython, or Jython scripting in enterprise Java platforms such as IBM Maximo automation scripts.

## Quick start

**VS Code** (needs Java 17+):

1. Download `jython-ls-<version>.vsix` from the [latest release](https://github.com/Khalid-Tarek/jython-ls/releases/latest).
2. `code --install-extension jython-ls-<version>.vsix`
3. Open a folder with `.py` scripts. Set `jythonls.classpath` if they use your own Java jars (see [Editor setup](docs/editors.md)).

**Command line** (needs Java 8+): download `jython-ls-core-<version>-cli.jar` from the same page.

```
java -jar jython-ls-core-<version>-cli.jar lint script.py
```

## Example

Given `script.py`:

```python
import os
from java.util import ArrayList

names = ArrayList()
names.add("jython")
print "found", names.size()
print undefined_name
```

`lint` accepts the Python 2 `print` statements and reports what is really wrong (exit status `1`):

```
$ java -jar jython-ls-core-<version>-cli.jar lint script.py
script.py:1:8: hint [unused-import] 'os' imported but unused
script.py:7:7: error [undefined-name] undefined name 'undefined_name'
```

`complete script.py 5:7` (after `names.`) lists the members of `java.util.ArrayList`:

```
add	method	2 overloads
addAll	method	2 overloads
addFirst	method	addFirst(E) → void
...
```

`hover script.py 5:9` (on `add`) shows the signature and the JDK's Javadoc:

```
(method) ArrayList.add(E) → boolean

Appends the specified element to the end of this list.
```

## Features

| Area | What you get |
|---|---|
| Diagnostics | Jython 2.7 syntax errors (every one, even in half-typed files), undefined names, unused imports and variables, Java-aware type checks |
| Completion | Context-aware, works on broken code; Java classes, members and imports; Jython built-ins and stdlib; string-argument completion through host hooks |
| Hover and signatures | Javadoc from `-sources.jar`, `src.zip`, source folders and Javadoc HTML, opened lazily; the JDK's own `src.zip` is picked up automatically |
| Inference | Parameter types inferred from calls in the same file; PEP 484 [type comments](#type-comments) |
| Navigation | Go to definition (into Java sources and stdlib), references, highlights, rename, semantic tokens, parameter-name inlay hints |
| Embedding | Reusable core library for Java 8 and 17 hosts, with hooks for typed globals, refined return types and docs: [Embedding](docs/embedding.md) |

Unknown types produce fewer suggestions, not wrong ones.

## Editor support

| Editor | How | Setup |
|---|---|---|
| VS Code | bundled extension (`.vsix`) | [docs/editors.md](docs/editors.md#vs-code) |
| JetBrains IDEs | LSP4IJ plugin plus the server jar | [docs/editors.md](docs/editors.md#jetbrains-ides-with-lsp4ij) |
| Neovim | `vim.lsp` with the server jar | [docs/editors.md](docs/editors.md#neovim) |
| Sublime Text | LSP package with the server jar | [docs/editors.md](docs/editors.md#sublime-text-optional) |

The server is `jython-ls-server-<version>.jar` (Java 17+, stdio). If Pylance or Pylint also run in the same folders, disable the Python extension's language server there to avoid duplicate diagnostics. The extension's `jythonls.include` setting scopes the files it owns.

## Command-line reference

<details>
<summary>All commands and options</summary>

```
java -jar jython-ls-core-<version>-cli.jar lint      [options] <file.py>...
java -jar jython-ls-core-<version>-cli.jar complete  [options] <file.py> <line>:<col>
java -jar jython-ls-core-<version>-cli.jar hover     [options] <file.py> <line>:<col>
java -jar jython-ls-core-<version>-cli.jar signature [options] <file.py> <line>:<col>
java -jar jython-ls-core-<version>-cli.jar definition [options] <file.py> <line>:<col>
java -jar jython-ls-core-<version>-cli.jar references [options] <file.py> <line>:<col>
java -jar jython-ls-core-<version>-cli.jar rename     [options] <file.py> <line>:<col> <newName>
java -jar jython-ls-core-<version>-cli.jar tokens     [options] <file.py>
```

Options (all optional):

- `--classpath p1;p2` the jars and class folders the scripts can use, separated by the platform's path separator (`;` on Windows, `:` elsewhere). A folder adds every `*.jar` directly in it, plus the folder itself as a class folder. A jar's `<name>-sources.jar` next to it supplies parameter names and Javadoc. Without it only the JDK is known. Use it to point at an application's jars.
- `--docpath p1;p2` where Javadoc comes from, besides the `-sources.jar` next to each classpath jar: a `-sources.jar`, a JDK `src.zip`, a source folder, a `-javadoc.jar`, a Javadoc HTML zip or a Javadoc HTML folder (Java 8 or modern layout). Entries are opened only when a hover or completion needs a class from them. Without an entry that has `java.*`, the running JDK's `src.zip` is used when it exists.
- `--jython-home path` a Jython install folder or a `jython-standalone` jar, so that Python modules such as `json` can be completed and checked. Without it only the built-in modules are known.
- `--globals a,b,c` names that the host application injects into scripts (for example `context` or `log`); they are never reported as undefined. Without it they are.
- `--no-hints` (lint only) hides the two unused-code hints.
- `--help`, `--version`.

### lint

Each problem is one line, `<path>:<line>:<column>: <severity> [<code>] <message>`:

```
script.py:2:5: error [syntax] '(' was never closed
script.py:3:7: error [undefined-name] undefined name 'undefined_after'
script.py:1:8: hint [unused-import] 'os' imported but unused
```

| Code | Severity | Meaning |
|---|---|---|
| `syntax` | error | Jython 2.7 cannot parse the line (Python 2 syntax such as `print "x"` is fine) |
| `undefined-name` | error | a name is read that nothing defines; not reported where a `from x import *` or `exec` could define it |
| `unused-import` | hint | an import nothing uses (skipped for `try: import x` / `except ImportError`, `__all__` and `__future__`) |
| `unused-variable` | hint | a local variable that is assigned and never read |
| `unresolved-type-comment` | warning | a name in a `# type:` comment that nothing in the file binds (see [Type comments](#type-comments)) |

With `--classpath` and `--jython-home` the type-based checks (unknown Java attributes, wrong argument counts, unresolved imports) apply to those classes too.

Exit status: `0` no errors (hints do not count), `1` at least one error, `2` usage error or unreadable file. Files are read as UTF-8, and a half-typed file is fine: every broken statement is reported and the rest is still checked.

### complete, hover, signature, definition, references, rename, tokens

Positions are 1-based line and column in UTF-16 code units, so `3:12` is the 12th character of line 3. The file may be half-typed. These commands exit `0` (a refused `rename` exits `1`; usage errors and unreadable files exit `2`), except `tokens`, which takes only the file.

- `complete` prints one proposal per line: `<label>`, a tab, `<kind>` (`class`, `method`, `property`, ...), a tab, `<detail>` (may be empty).
- `hover` prints the hover markdown, or nothing when the position has none (unknown types, keywords, literals, comments).
- `signature` prints the overloads of the call whose parentheses surround the position, one per line, the active one starting with `> `, the others with two spaces.
- `definition` prints `<uri>:<line>:<col>` per location. A Java class or stdlib module opens as a read-only virtual document, `jythonls:/java/java/util/ArrayList.java` (the real source from a `-sources.jar` when there is one, else a generated outline) or `jythonls:/lib/json/__init__.py`; the first 5 lines of such a document are printed indented. A second `definition` on an import statement goes from the import to the class or module.
- `references` prints every occurrence of the symbol in the file, `<path>:<line>:<col>`. Locals and module names with the same name stay apart; `self.attr` finds the attribute across the methods of its class.
- `rename` prints the file's text with the symbol renamed (the file itself is not changed). It refuses, with exit `1`, builtins, host globals, Java members, stdlib module names and invalid new names.
- `tokens` prints the semantic tokens, `<line>:<col> <length> <type> [modifiers]`, one per line. The library returns them in the LSP relative encoding.

</details>

## Type comments

When a parameter cannot be inferred, say what it is with a PEP 484 type comment. Names resolve through the file's imports, its own classes and the builtins; dotted names such as `java.util.List` work.

```python
from java.util import HashMap

def handle(response, options, retries=3):
    # type: (JSONObject, HashMap, int) -> str
    response.            # completes JSONObject members

def build(resp,  # type: java.util.ArrayList
          n):
    ...

cache = lookup()  # type: HashMap
```

A method may leave `self` out of the list. `List[X]` and `Optional[X]` are understood (`List[str]` keeps its element type, `Optional[X]` is `X | None`); other generic arguments are read and ignored. A type comment wins over the type inferred from calls. `# type: ignore` and `...` are skipped. A name that nothing in the file binds is reported as `unresolved-type-comment` on the name.

## Server configuration

The server accepts these keys in workspace-root `.jython-ls.json`, LSP `initializationOptions`, and `workspace/didChangeConfiguration` under `jythonls`. Later sources override earlier ones.

| Key | Type | Meaning |
|---|---|---|
| `classpath` | string array | Jars and class folders. A directory adds its direct `*.jar` files and itself. Relative paths resolve from the workspace root. |
| `jythonHome` | string or null | Jython install folder or standalone jar; omit for builtins only. |
| `globals` | object or string array | Map injected names to Java FQNs (`null` for untyped), or list untyped names. |
| `docPaths` | string array | Javadoc sources: `-sources.jar`, `src.zip`, source folders, `-javadoc.jar`, Javadoc HTML zips or folders. Relative paths resolve from the workspace root; a missing entry is reported and skipped. |
| `hints` | boolean | Enables unused-code diagnostics and inlay hints; defaults to `true`. |

See [Embedding](docs/embedding.md) for using the core `Engine`, `EngineConfig`, a host `ClassSource`, and `HostHook` directly.

## Limits

- **Single document.** Analysis covers one file; imports of other workspace Python files are not resolved.
- **Parameter types come from this file's calls only.** A function nothing calls, a call with an unknown argument, a call through `*args`/`**kwargs`, a decorated function or one used as a value (`register(f)`) keeps unknown parameters. These types feed completion, hover and signatures, never diagnostics, because the function may be called from elsewhere too.
- **Every edit re-parses the whole file.** Jython's ANTLR parser is the cost: about 0.15 s for 500 lines and 0.6-0.8 s for 2000 lines once warm (first analyse of 2000 lines: 2-3 s). Queries on an analysed document are fast (p95 under 100 ms). `PerformanceTest` asserts those and prints the rest. Upgrade path: re-parse only the changed top-level statement chunks and reuse the cached ASTs of the rest.
- **Cold start.** A command-line run pays for Jython's own start-up (a few seconds before the first answer); hosts that already run Jython do not.
- The server needs Java 17+; thin core jars do not bundle Jython or host application classes.

## Build from source

```
./gradlew build        # Windows: gradlew.bat build
```

Needs a JDK 17 or newer to run Gradle (developed on JDK 25). Output is in `core/build/libs/`:

| Jar | Contents | For |
|---|---|---|
| `jython-ls-core-<v>-java8.jar` | classes compiled with `--release 8` | hosts running Java 8; Jython is not bundled, the host brings its own |
| `jython-ls-core-<v>-java17.jar` | classes compiled with `--release 17` (`modernRelease` in `gradle.properties`) | hosts running Java 17; Jython not bundled |
| `jython-ls-core-<v>-cli.jar` | modern classes plus Jython, `Main-Class: jythonls.cli.Main` | command line (`java -jar`) |
| `jython-ls-server-<v>.jar` (in `server/build/libs/`) | stdio language server | editors (Java 17+) |

To build the VS Code extension: `powershell -File scripts/package-vscode.ps1` produces `clients/vscode/jython-ls-<v>.vsix`.

Sources stay at Java 8 level, so both thin jars come from the same code. JDK 25's `javac` accepts `--release 8` (with a deprecation warning), so no extra toolchain is needed. The core works with Jython 2.7.1 and later; `./gradlew check` also runs the parser, scope and lint tests against Jython 2.7.1.

## Contributing

Bug reports, ideas and pull requests are welcome. See [CONTRIBUTING.md](CONTRIBUTING.md). Report security problems as described in [SECURITY.md](SECURITY.md).

## License

Apache-2.0, see [LICENSE](LICENSE).
