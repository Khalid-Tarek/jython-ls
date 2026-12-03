# jython-ls Milestone 3 (navigation) Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Go to definition, find references, document highlight, rename and semantic highlighting on top of the milestone 2 Analysis.

**Architecture:** New feature classes in `jythonls.core.features`, exposed as `Analysis` methods like M2's. Java classes and stdlib modules open as read-only virtual documents addressed by `jythonls:` URIs, rendered by the Engine. Everything stays single-document (spec non-goal: cross-file analysis).

**Tech Stack:** as milestone 2.

**Spec:** `docs/plans/2026-12-01-jython-ls-design.md` (Go to definition, feature table). Conventions: `docs/plans/2026-12-02-m2-java-interop-plan.md`.

## Global Constraints

- All milestone 1 and 2 Global Constraints hold (Java 8 source, 2.7.1 + 2.7.4, UTF-16 positions, never initialise classes, unknown means silent, no vendor material).
- Virtual document URIs, exactly: `jythonls:/java/<fqn with / for .>.java` (e.g. `jythonls:/java/java/util/ArrayList.java`) and `jythonls:/lib/<module path>.py` (e.g. `jythonls:/lib/json/__init__.py`). `Engine.virtualDocument(String uri)` returns the text or null.
- A Java virtual document is the real source from the `-sources.jar` when present, else a generated outline (package, class header with extends/implements, fields, constructors, methods; each member on its own line, signatures with param names when known, Javadoc first sentence as a `/** */` comment). Locations into it point at the member's name.
- Rename never touches: builtins, host globals, Java class/member names, stdlib module names, anything in a virtual document. `import x.y as z` aliases and every Python name bound in the file are renameable. New names must be valid Python 2 identifiers and not keywords; otherwise rename returns an error message.
- Semantic tokens use the LSP relative encoding (5 ints per token) and this legend, in this order: token types `namespace, class, interface, function, method, property, variable, parameter, enumMember`; modifiers `declaration, readonly, static, defaultLibrary, deprecated`.

## Review Focus

1. **Shadowing**: a local `name` in a function vs a module `name`; renaming one leaves the other alone; references of each are disjoint. Test in Task 2.
2. **`global` and closures**: renaming a module variable also renames the `global x` declaration and reads in nested functions; a class attribute and a same-named local in a method are different symbols. Test in Task 2.
3. **Attribute access to Python classes in the file**: `self.count` defined in `__init__` and used in another method: definition jumps to the first assignment; references find all `self.count` in that class; rename renames them (only through `self.` of that class). Tests in Tasks 1 and 2.
4. **Broken file**: definition/references/rename/semantic tokens on a file with a syntax error answer for the parts that parsed, never throw; rename refuses (returns an error) when the symbol has a use on a repaired line. Tests in Tasks 1–3.
5. **Java member without sources and with missing dependencies**: definition still opens a generated outline at the right member line. Test in Task 1.

---

### Task 1: Definition and virtual documents

**Files:**
- Create: `core/src/main/java/jythonls/core/features/Location.java`, `Definitions.java`, `VirtualDocs.java`
- Modify: `Analysis.java` (`List<Location> definition(int line, int col)`), `Engine.java` (`String virtualDocument(String uri)`), `cli/Main.java` (command `definition`)
- Test: `features/DefinitionsTest.java`, `features/VirtualDocsTest.java`

**Interfaces:**
- Produces: `final class Location { final String uri; final Range range; }`; `Definitions.find(Analysis, line, col) → List<Location>` (empty when nothing); `VirtualDocs.javaUri(String fqn)`, `VirtualDocs.libUri(String module)`, `VirtualDocs.render(Engine, String uri) → String`, `VirtualDocs.memberRange(Engine, String fqn, String member, int paramCount) → Range`.
- CLI: `jython-ls definition [--classpath ...] [--jython-home ...] [--globals ...] <file.py> <line>:<col>` prints `<uri>:<line+1>:<col+1>` per location; for a virtual document also prints its first 5 lines indented.

Targets:
- Name bound in the file → its first definition in the scope it resolves to (for a name with several definitions, the one that reaches the cursor per the flow state if cheap, else the first).
- Import alias / imported name → the import statement's name range in this file (a second "go to definition" on the import itself opens the Java class or module).
- `x.member` with x JAVA_* → `jythonls:/java/...` at the member; Java class name → the class header line.
- `x.member` with x a Python class/instance defined in the file → the `def` or first `self.member =` assignment.
- Stdlib module / member → `jythonls:/lib/...` at the def.
- Builtins, host globals, UNKNOWN → empty.

- [ ] **Step 1: Failing tests:** `localVariable`, `functionAndClass`, `importedNameGoesToImport`, `javaMemberOpensOutline` (testlib `Account.set` 3-arg; sources jar present → real source, range on `set`), `javaOutlineWithoutSources` (JDK `ArrayList.add` → generated outline contains `public boolean add(E e)` or type-only form, range on `add`), `missingDependencyClass` (testlib.broken.UsesMissing.ok → outline), `selfAttribute`, `stdlibMember` (`json.dumps` with jythonHome = standalone jar), `builtinsAndUnknownAreEmpty`, `brokenFileStillAnswers`. `VirtualDocsTest.urisRoundTrip`, `renderIsCached`.
- [ ] **Step 2: Run** `gradlew.bat :core:check`. Expected: FAIL.
- [ ] **Step 3: Implement.**
- [ ] **Step 4: Run.** Expected: PASS (test + test271).
- [ ] **Step 5: Commit** `feat: go to definition and virtual documents`.

### Task 2: References, document highlight, rename

**Files:**
- Create: `features/References.java`, `features/Rename.java`, `features/TextEdit.java`, `features/RenameResult.java`, `features/Highlight.java`
- Modify: `Analysis.java`, `cli/Main.java` (commands `references`, `rename`)
- Test: `features/ReferencesTest.java`, `features/RenameTest.java`

**Interfaces:**
- Produces:
  - `References.find(Analysis, line, col, boolean includeDeclaration) → List<Location>` (this document only).
  - `Analysis.documentHighlight(line, col) → List<Highlight>` where `final class Highlight { Range range; boolean write; }` (write = binding/assignment).
  - `final class TextEdit { Range range; String newText; }`; `final class RenameResult { String error; /* null on success */ List<TextEdit> edits; }`.
  - `Analysis.prepareRename(line, col) → Range` (the identifier range) or null when not renameable; `Analysis.rename(line, col, String newName) → RenameResult`.
- Rules: references of a Python symbol = its definitions + uses (M1 Symbol) plus `global` declarations and nested-function reads that resolve to it; references of a Java member = every `x.member` in the file where x's type has that member (same declaring class or an override); references of a `self.attr` = every `self.attr` in methods of that class. Rename only for Python symbols and `self.attr` (Constraints).
- CLI: `references <file> <line>:<col>` prints locations; `rename <file> <line>:<col> <newName>` prints the edited file text to stdout (does not write the file).

- [ ] **Step 1: Failing tests:** `ReferencesTest`: `localAndModuleShadowingAreDisjoint`, `globalAndNestedReads`, `classAttributeVsMethodLocal`, `javaMemberReferences` (two `a.getName()` calls and one `a.name` → getName references are the 2 calls only), `selfAttributeAcrossMethods`, `documentHighlightMarksWrites`. `RenameTest`: `renameLocalLeavesModuleName`, `renameModuleVarWithGlobal`, `renameImportAlias`, `renameSelfAttribute`, `refusesBuiltinJavaHostAndKeyword` (prepareRename null; rename error messages), `refusesInvalidIdentifier`, `refusesWhenUseOnRepairedLine`, `editsAreSortedAndNonOverlapping`.
- [ ] **Step 2: Run.** Expected: FAIL.
- [ ] **Step 3: Implement.**
- [ ] **Step 4: Run** `gradlew.bat :core:check`. Expected: PASS.
- [ ] **Step 5: Commit** `feat: references, document highlight and rename`.

### Task 3: Semantic tokens

**Files:**
- Create: `features/SemanticTokens.java`
- Modify: `Analysis.java` (`int[] semanticTokens()`, `static final List<String> TOKEN_TYPES, TOKEN_MODIFIERS` on `SemanticTokens`), `cli/Main.java` (command `tokens` printing `line:col len type [modifiers]` decoded, one per line)
- Test: `features/SemanticTokensTest.java`

Classification of every Name / attribute / def / class / import identifier:
| Thing | type | modifiers |
|---|---|---|
| Java package / Python module | namespace | |
| Java class / Python class | class (interface for Java interfaces) | declaration on `class X` |
| Python function (module level) | function | declaration on `def` |
| Python method, Java method | method | static for Java static; deprecated for @Deprecated |
| Java field, bean property, Python instance attribute | property | static, readonly for `static final` |
| Java enum constant | enumMember | readonly, static |
| parameter | parameter | declaration at the def |
| other local/module names | variable | declaration on first binding; readonly for ALL_CAPS module names |
| builtins | function / class / variable as fits | defaultLibrary |
| host globals | variable | defaultLibrary |
| UNKNOWN attribute | no token (leave to the syntax colouring) |

- [ ] **Step 1: Failing test** `SemanticTokensTest.classifiesFixture`: a fixture using every row of the table; decode the int[] and compare with an expected list written in the test. Plus `encodingIsRelativeAndSorted`, `brokenFileStillTokenizes`, `unknownAttributesHaveNoToken`.
- [ ] **Step 2: Run.** Expected: FAIL.
- [ ] **Step 3: Implement.**
- [ ] **Step 4: Run** `gradlew.bat build`. Expected: PASS; PerformanceTest also measures `semanticTokens()` on the 2,000-line file (add it; budget 150 ms).
- [ ] **Step 5: README:** list the new CLI commands. **Commit** `feat: semantic tokens`.
