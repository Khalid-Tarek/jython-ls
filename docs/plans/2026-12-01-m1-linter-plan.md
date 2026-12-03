# jython-ls Milestone 1 (linter) Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** A Jython 2.7 linter (`java -jar jython-ls-<v>-cli.jar lint file.py`) built on a reusable core library, compiled twice (Java 8 and modern).

**Architecture:** Gradle multi-project with one subproject now, `core` (`server` arrives in milestone 4). Core wraps Jython's own ANTLR parser with error recovery, binds names into Python scopes, and runs lint rules over the result. The CLI is a thin `main` in core.

**Tech Stack:** Java (source level 8), Gradle wrapper (Kotlin DSL), `org.python:jython-slim:2.7.4`, JUnit 5.

**Spec:** `docs/plans/2026-12-01-jython-ls-design.md`

## Global Constraints

- Source must compile with `--release 8`: no `var`, records, text blocks, `List.of`, `String.isBlank`, etc.
- Two thin jars from the same source: `jython-ls-core-<v>-java8.jar` (release 8) and `jython-ls-core-<v>-java17.jar` (release 17; Gradle property `modernRelease=17`: an enterprise host on Java 17). Jython is `compileOnly` for thin jars: a host brings its own.
- One fat CLI jar `jython-ls-core-<v>-cli.jar` (modern classes + jython-slim), `Main-Class: jythonls.cli.Main`.
- Must work with Jython **2.7.1** (older Java 8 hosts) and **2.7.4** (Java 17 hosts) parser APIs (`org.python.antlr.*`).
- No host-application or vendor names, jars or data anywhere in the repo.
- Never initialise user classes (not relevant until M2; don't add class loading here).
- Positions are 0-based line and 0-based column in UTF-16 code units (LSP convention).
- License Apache-2.0. Root package `jythonls`.
- CLI tunables are flags with defaults documented in `--help`; no environment variables.

## Review Focus

1. **Python 2-only syntax** (`print "x"`, `print >>f, x`, `except E, e:`, backticks, `exec "code"`, `<>`, `10L`, `0777`, `u"..."`): must parse with zero diagnostics. Test in Task 2.
2. **Half-typed code** (`context.`, unclosed `(`, two broken lines in one file): no exception, every syntax error reported, and lint rules still run on the parts that parsed. Tests in Tasks 2 and 4.
3. **Positions with CRLF, tabs, a BOM and non-ASCII text** (Arabic string before an error): the reported line and column point at the right character. Test in Task 2.
4. **No false positives in valid scoping**: a name used in a function before its module-level definition, `global`, class attributes not visible in methods, Python 2 list-comprehension variables leaking, `try: import a except ImportError: a = None`, `del`, `from x import *` and `exec` disabling undefined-name checks. Tests in Tasks 3 and 4.
5. **Host globals**: names passed with `--globals context,service` (and via `LintOptions`) are never flagged. Without them, `context` *is* flagged. Test in Task 4.

---

## File Structure

```
jython-ls/
├─ README.md, AGENTS.md (CLAUDE.md hardlink), LICENSE, SECURITY.md, .gitignore
├─ settings.gradle.kts, build.gradle.kts, gradle.properties, gradlew(.bat), gradle/wrapper/
└─ core/
   ├─ build.gradle.kts
   └─ src/
      ├─ main/java/jythonls/
      │  ├─ core/Range.java, Severity.java, Diagnostic.java
      │  ├─ core/parse/Parser.java, ParsedModule.java, Positions.java
      │  ├─ core/model/Scope.java, ScopeKind.java, Symbol.java, SymbolKind.java, Binder.java, Builtins.java
      │  ├─ core/lint/Linter.java, LintOptions.java
      │  └─ cli/Main.java
      └─ test/
         ├─ java/jythonls/... (one test class per main class that has logic)
         └─ resources/lint/*.py   (fixtures with inline expectations)
```

---

### Task 1: Repo skeleton and the two-target build

**Files:**
- Create: `README.md`, `AGENTS.md`, `LICENSE` (Apache-2.0 full text), `SECURITY.md`, `.gitignore` (`build/`, `.gradle/`, `*.class`, `.idea/`, `out/`)
- Create: `settings.gradle.kts`, `build.gradle.kts`, `gradle.properties` (`version=0.1.0`, `modernRelease=17`), `core/build.gradle.kts`, Gradle wrapper
- Create: `core/src/main/java/jythonls/core/Range.java`, `Severity.java`, `Diagnostic.java`
- Test: `core/src/test/java/jythonls/core/DiagnosticTest.java`

**Interfaces:**
- Produces:
  - `final class Range { final int startLine, startCol, endLine, endCol; Range(int,int,int,int); equals/hashCode/toString "l:c-l:c" }`
  - `enum Severity { ERROR, WARNING, HINT }`
  - `final class Diagnostic { final Range range; final Severity severity; final String code; final String message; }` + `toString()` = `"<line+1>:<col+1> <severity lowercase> <code> <message>"`
  - Gradle tasks `jarJava8`, `jarModern`, `cliJar`; `build` produces all three.

- [ ] **Step 1: Bootstrap Gradle.** No Gradle is installed; download the latest Gradle 9.x distribution zip into the scratchpad, run `gradle wrapper` from it once, commit the wrapper. Local JDK is 25.
- [ ] **Step 2: Write `DiagnosticTest.toStringIsOneBased`**: `new Diagnostic(new Range(0,4,0,5), Severity.ERROR, "syntax", "bad")` → `"1:5 error syntax bad"`.
- [ ] **Step 3: Run `./gradlew :core:test`.** Expected: FAIL (classes missing).
- [ ] **Step 4: Implement `Range`, `Severity`, `Diagnostic`; write `core/build.gradle.kts`:**
  - `java` plugin, `options.release.set(8)` on `compileJava`. If JDK 25's javac rejects release 8, switch to a Gradle toolchain for JDK 8 (foojay resolver) and note it in README.
  - `compileOnly` + `testImplementation` `org.python:jython-slim:2.7.4`; JUnit 5.
  - A second `JavaCompile` task `compileJavaModern` over the same sources with `release = modernRelease`, output `build/classes/modern`.
  - `jarJava8` (classifier `java8`, main classes), `jarModern` (classifier `java<N>`, modern classes), `cliJar` (classifier `cli`, modern classes + unzipped `jython-slim` runtime, manifest `Main-Class: jythonls.cli.Main`). The default `jar` task is disabled.
- [ ] **Step 5: Run `./gradlew build`.** Expected: test passes, and `core/build/libs/` holds `-java8.jar`, `-java17.jar`, `-cli.jar`. Check `javap -v` on a class from each thin jar: major version 52 and 61.
- [ ] **Step 6: Write README** (what it is, status "milestone 1: linter", build command, the three jars and who uses which), AGENTS.md (Java 8 source rule, no vendor material, test command), SECURITY.md (report via GitHub security advisory; no secrets in repo; never commit vendor jars). Run `powershell -File $env:USERPROFILE\.agents\sync-skills.ps1` to hardlink CLAUDE.md.
- [ ] **Step 7: Commit** `feat: build skeleton with java8, modern and cli jars`.

### Task 2: Parser wrapper with error recovery

**Files:**
- Create: `core/src/main/java/jythonls/core/parse/Parser.java`, `ParsedModule.java`, `Positions.java`
- Test: `core/src/test/java/jythonls/core/parse/ParserTest.java`, `PositionsTest.java`

**Interfaces:**
- Consumes: `Range`, `Severity`, `Diagnostic` (Task 1).
- Produces:
  - `final class ParsedModule { final String uri; final String text; final org.python.antlr.base.mod ast; final List<Diagnostic> syntaxErrors; final Positions positions; }`
  - `final class Parser { static ParsedModule parse(String uri, String text); }`. Never throws for any input; `ast` is never null (an empty `Module` when nothing parsed).
  - `final class Positions { Positions(String text); Range range(org.python.antlr.PythonTree node); Range rangeOfName(PythonTree node, String name); }`. Converts Jython's (line 1-based, char offset) into `Range` in UTF-16 units; `rangeOfName` covers the identifier only (for `def f` / `import a.b as c` / `Name` nodes).

- [ ] **Step 1: Write failing tests in `ParserTest`:**
  - `python2SyntaxParsesClean`: each of `print "x"`, `print >>f, x`, `try:\n  pass\nexcept E, e:\n  pass`, `` y = `x` ``, `exec "a=1"`, `a <> b`, `n = 10L`, `o = 0777`, `s = u"x"` → `syntaxErrors` empty.
  - `reportsEverySyntaxError`: `"a = (\nb = 1\nmbo.\n"` → at least 2 errors, first on line 0; no exception.
  - `recoversAndKeepsGoodStatements`: `"import os\nx = (\ndef f():\n  return 1\n"` → `ast` body contains an `Import` and a `FunctionDef` named `f`.
  - `emptyAndWhitespaceText`: `""` and `"\n\n"` → no errors, non-null `ast`.
- [ ] **Step 2: Write failing tests in `PositionsTest`:**
  - `crlfAndTabs`: text `"x = 1\r\n\tfoo(\r\n"`: the syntax error is reported on line 1.
  - `nonAsciiBeforeError`: `"s = u'مرحبا' + )\n"` → error column is 15, the index of `)` in UTF-16 units.
  - `bomIsIgnored`: `"\uFEFFimport os\n"` → no errors; the `Import` node range starts at 0:0.
- [ ] **Step 3: Run `./gradlew :core:test`.** Expected: FAIL.
- [ ] **Step 4: Implement.** Use `org.python.antlr.BaseParser` with `setAntlrErrorHandler(new org.python.antlr.ListErrorHandler())` and `parseModule()`. Collect errors by subclassing or wrapping the error handler so each `reportError` becomes a `Diagnostic` (code `syntax`, ERROR). Strip a leading BOM before parsing and add no offset for it. Normalise `\r\n` to `\n` for the parser only; `Positions` maps columns using the original line text. If recovery drops a whole broken line's statement, that is fine in M1 (completion-time recovery is M2). Use only API present in Jython 2.7.1 (`BaseParser`, `ListErrorHandler`, `PythonTree.getLine()/getCharPositionInLine()`).
- [ ] **Step 5: Run `./gradlew :core:test`.** Expected: PASS.
- [ ] **Step 6: Add a `test271` Gradle test task** that runs `ParserTest` and `PositionsTest` with `org.python:jython-standalone:2.7.1` on the test classpath in place of jython-slim 2.7.4; wire it into `check`. Run `./gradlew :core:check`. Expected: PASS on both.
- [ ] **Step 7: Commit** `feat: parser wrapper with error recovery and UTF-16 positions`.

### Task 3: Scopes and builtins

**Files:**
- Create: `core/src/main/java/jythonls/core/model/Scope.java`, `ScopeKind.java`, `Symbol.java`, `SymbolKind.java`, `Binder.java`, `Builtins.java`
- Test: `core/src/test/java/jythonls/core/model/BinderTest.java`, `BuiltinsTest.java`

**Interfaces:**
- Consumes: `ParsedModule`, `Positions` (Task 2).
- Produces:
  - `enum ScopeKind { MODULE, CLASS, FUNCTION, LAMBDA, GENERATOR }`
  - `enum SymbolKind { IMPORT, VARIABLE, PARAMETER, FUNCTION, CLASS, GLOBAL, HOST, BUILTIN }`
  - `final class Symbol { final String name; final SymbolKind kind; final Scope scope; final List<Range> definitions; final List<Range> uses; }`
  - `final class Scope { final ScopeKind kind; final Scope parent; final Range range; Map<String,Symbol> symbols(); List<Scope> children(); boolean hasStarImportOrExec(); Symbol resolve(String name); }`. `resolve` follows Python 2 rules: own scope, then enclosing FUNCTION/LAMBDA/GENERATOR scopes (skipping CLASS scopes), then module, then host, then builtins; returns null if unbound.
  - `final class Binder { static Scope bind(ParsedModule m, Set<String> hostGlobals); }`. Returns the MODULE scope. Host names are symbols of kind HOST in a synthetic parent of the module scope; builtins are kind BUILTIN above that.
  - `final class Builtins { static final Set<String> NAMES; }`. Jython 2.7 builtins plus `__name__`, `__file__`, `__doc__`, `__builtins__`, `__package__`.
  - Unresolved uses are recorded: `List<Unresolved> Scope.unresolved()` where `final class Unresolved { final String name; final Range range; }` (nested in `Scope`).

- [ ] **Step 1: Write `BuiltinsTest.matchesJythonRuntime`**: every key of `org.python.core.PySystemState.builtins` (via `Py.getSystemState().getBuiltins()` keys) that doesn't start with `_` is in `Builtins.NAMES`, and the reverse.
- [ ] **Step 2: Write `BinderTest` cases** (each asserts on `unresolved()` of the relevant scope, or on symbol kinds and use counts):
  - `useBeforeModuleDefInFunction`: `def f():\n  return g()\ndef g(): pass` → no unresolved.
  - `globalStatement`: `def f():\n  global x\n  x = 1\nprint x` → `x` resolves to the module symbol and has 1 use.
  - `classScopeNotVisibleInMethod`: `class C:\n  a = 1\n  def m(self):\n    return a` → `a` unresolved in `m`.
  - `listCompLeaksInPy2`: `[i for i in range(3)]\nprint i` → no unresolved; `(j for j in range(3))\nprint j` → `j` unresolved.
  - `tryImportFallback`: `try:\n  import json\nexcept ImportError:\n  json = None` → one symbol `json` with 2 definitions.
  - `starImportAndExecFlag`: `from os import *` → `hasStarImportOrExec()` true; `def f():\n  exec "x=1"` → that function scope's flag true.
  - `hostGlobals`: bind `context.getString("A")` with `{"context"}` → `context` resolves to HOST; with `{}` → unresolved.
  - `paramsLambdaDefaultsDecorators`: `@dec\ndef f(a, b=c, *args, **kw): return lambda x: a + x` → `dec`, `c` unresolved (module), everything else resolved.
  - `deleteAndAugAssign`: `x = 1\nx += 1\ndel x` → no unresolved.
  - `dottedImportBindsHead`: `import java.util as u\nimport os.path\nu.List; os.sep` → no unresolved; symbols `u` and `os`.
- [ ] **Step 3: Run tests.** Expected: FAIL.
- [ ] **Step 4: Implement `Binder`** as a `org.python.antlr.Visitor` subclass, in two passes per scope: first collect all bindings in the scope (assign targets, for/with/except targets, imports, def/class names, params, `global`), then resolve every `Name` load. Not flow-sensitive: a binding anywhere in the scope counts (avoids false positives; ceiling noted in a `ponytail:` comment). Function bodies resolve after the whole module is bound (late binding).
- [ ] **Step 5: Run tests.** Expected: PASS. Also `./gradlew :core:check` (2.7.1 run).
- [ ] **Step 6: Commit** `feat: python 2 scope binder and builtins`.

### Task 4: Lint rules

**Files:**
- Create: `core/src/main/java/jythonls/core/lint/Linter.java`, `LintOptions.java`
- Create: `core/src/test/resources/lint/python2.py`, `scopes.py`, `unused.py`, `broken.py`, `host.py`
- Test: `core/src/test/java/jythonls/core/lint/LinterFixtureTest.java`

**Interfaces:**
- Consumes: `Parser.parse`, `Binder.bind`, `Scope`, `Symbol` (Tasks 2–3).
- Produces:
  - `final class LintOptions { Set<String> globals = new HashSet<>(); boolean unusedHints = true; }`
  - `final class Linter { static List<Diagnostic> lint(String uri, String text, LintOptions o); }`. Sorted by range; never throws.
  - Codes, exactly: `syntax` (ERROR), `undefined-name` (ERROR, message `undefined name 'x'`), `unused-import` (HINT, `'x' imported but unused`), `unused-variable` (HINT, `local variable 'x' is assigned but never used`).

Rules:
- `undefined-name`: every `Unresolved` in every scope, unless that scope or an enclosing one `hasStarImportOrExec()`.
- `unused-import`: IMPORT symbols with zero uses, in module and function scopes; skip `from __future__`, names listed in a module-level `__all__`, and imports inside a `try` whose `except` catches `ImportError`.
- `unused-variable`: VARIABLE symbols in FUNCTION scopes only, zero uses, not starting with `_`, not bound by tuple unpacking, not declared `global`. Module-level variables are never flagged (hosts read them back as outputs).

Fixture format: a line ending in `# !code` (or `# !code1 !code2`) expects exactly those codes on that line; no other line may have diagnostics. Codes on the line of the `# !` comment only.

- [ ] **Step 1: Write fixtures.**
  - `python2.py`: the Review Focus 1 constructs, no expectations.
  - `scopes.py`: the Review Focus 4 cases that are valid, plus `print undefined_thing  # !undefined-name`.
  - `unused.py`: `import os  # !unused-import`, a used import, `from __future__ import division`, `try: import json except ImportError: json = None` (not flagged), a function with `x = 1  # !unused-variable`, `a, b = t` (not flagged), `_tmp = 1` (not flagged), a module-level unused variable (not flagged).
  - `broken.py`: a valid `import sys` used below, a broken line `x = (  # !syntax`, then `print undefined_after  # !undefined-name`.
  - `host.py`: `context.setValue("A", 1)`, `service.log("x")`. No expectations; the test runs it with `globals={"context","service"}`, then again with none and expects `undefined-name` on both lines.
- [ ] **Step 2: Write `LinterFixtureTest`**: one JUnit `@TestFactory` running every fixture under `lint/` with default options, comparing `{(line, code)}` from `# !` comments with `{(range.startLine, code)}` from `Linter.lint`; plus `hostGlobalsSuppressUndefined` for `host.py` as above; plus `neverThrows` that lints every prefix of `broken.py` (cut at each character) without an exception.
- [ ] **Step 3: Run tests.** Expected: FAIL.
- [ ] **Step 4: Implement `Linter`.** If `broken.py`'s `undefined_after` is lost to recovery, fix it in `Parser` (Task 2's recovery), not by weakening the fixture.
- [ ] **Step 5: Run `./gradlew :core:check`.** Expected: PASS on 2.7.4 and 2.7.1.
- [ ] **Step 6: Commit** `feat: lint rules for syntax, undefined names and unused symbols`.

### Task 5: CLI

**Files:**
- Create: `core/src/main/java/jythonls/cli/Main.java`
- Modify: `README.md` (usage section)
- Test: `core/src/test/java/jythonls/cli/MainTest.java`

**Interfaces:**
- Consumes: `Linter.lint`, `LintOptions` (Task 4).
- Produces: `public static void main(String[] args)` and, for tests, `static int run(String[] args, PrintStream out, PrintStream err)` returning the exit code.

CLI contract:
```
jython-ls lint [--globals a,b,c] [--no-hints] <file.py>...
jython-ls --help | --version
```
- Output, one per diagnostic: `<path>:<line+1>:<col+1>: <severity> [<code>] <message>`.
- Exit 0 when no ERROR diagnostics, 1 when any ERROR, 2 on usage error or unreadable file (message on `err`).
- Files read as UTF-8.

- [ ] **Step 1: Write `MainTest`**: `cleanFileExitsZero`, `undefinedNameExitsOneWithFormattedLine` (temp file `print x\n` → out contains `:1:7: error [undefined-name] undefined name 'x'`), `globalsFlagSuppresses` (`--globals x` → exit 0), `noHintsHidesUnused`, `helpListsEveryFlag` (`--help` output contains `--globals` and `--no-hints`, exit 0), `missingFileExitsTwo`.
- [ ] **Step 2: Run tests.** Expected: FAIL.
- [ ] **Step 3: Implement `Main`** with hand-rolled argument parsing (no CLI library).
- [ ] **Step 4: Run `./gradlew build`, then `java -jar core/build/libs/jython-ls-core-0.1.0-cli.jar lint core/src/test/resources/lint/broken.py`.** Expected: prints the `syntax` and `undefined-name` lines, exit 1.
- [ ] **Step 5: Write the README usage section** (CLI, `--globals` for host-injected variables, the three jars).
- [ ] **Step 6: Commit** `feat: jython-ls lint command`.
