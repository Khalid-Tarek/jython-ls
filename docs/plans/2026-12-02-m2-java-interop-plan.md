# jython-ls Milestone 2 (Java interop and code insight) Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** The core knows types (Java classes from a classpath, Jython builtins and stdlib, flow-sensitive local inference) and answers completion, signature help, hover and inlay hints at a cursor, with a host hook for embedding applications.

**Architecture:** New packages in `core`: `java` (class listing and reflection), `pylib` (Jython builtin types and stdlib modules), `types` (TypeRef), `infer` (flow-sensitive evaluator), `features` (one class per feature), `host` (HostHook), and the facade `jythonls.core.Engine` / `Analysis`. The linter becomes one consumer of `Analysis`. The CLI gains `--classpath`, `--jython-home`, and `complete` / `hover` / `signature` commands for testing without an editor.

**Tech Stack:** as milestone 1 (Java source level 8, Gradle, jython-slim 2.7.4, JUnit 5). No new runtime dependencies.

**Spec:** `docs/plans/2026-12-01-jython-ls-design.md` (sections Type inference, Diagnostics, Completion contexts, Snippets, Host hook, Hover). Milestone 1 plan for conventions: `docs/plans/2026-12-01-m1-linter-plan.md`.

## Global Constraints

- Everything in milestone 1's Global Constraints still holds (Java 8 source, 2.7.1 and 2.7.4, UTF-16 positions, no vendor material, flags not env vars, Apache-2.0).
- **Never initialise user classes:** `Class.forName(name, false, loader)`. Never call methods on user classes. Never `import` a Python module that is not in `sys.builtin_module_names` (stdlib `.py` modules are parsed, not imported).
- **Unknown means silent:** when a receiver's type is Unknown, no member completions, no attribute diagnostics, no hover type. Never fall back to "everything".
- **Missing dependencies degrade, never fail:** a class whose methods reference classes missing from the classpath (`NoClassDefFoundError`, `TypeNotPresentException`, `LinkageError`) still yields every member that can be resolved; the rest are skipped. One bad class never breaks analysis of the file.
- **Performance:** on a 2,000-line file with the JDK plus a 50 MB classpath: `Engine` start-up (index build) under 3 s, first analysis under 500 ms, then completion / hover / signature p95 under 100 ms. Measured by a test (Task 6).
- Engine and Analysis are thread-safe for concurrent reads; the class index is built once per Engine and shared.

## Review Focus

1. **Half-typed member access** (`context.`, `x.getM`, `from java.util import `, `from java.util import Arr`, `import java.ut`, a `(` left open on the line above): completion still answers for the cursor's context. Tests in Task 4.
2. **Classes with missing dependencies** on the classpath (a jar whose classes reference a jar that isn't given): members that can be resolved still complete; no exception escapes. Test in Task 1.
3. **Overloads and Jython's Java mapping**: `setValue` with 5 overloads (signature help lists all, active one chosen by argument count), bean properties (`obj.name` for `getName()`, `isActive()` → `obj.active`), static vs instance members (`ArrayList.` vs `ArrayList().`), Java arrays, inner classes (`Map.Entry`), inherited members from superclasses and interfaces. Tests in Tasks 1 and 4.
4. **Flow-sensitive types**: `m = s.moveFirst()` then `while m: ... m = s.moveNext()`; a name assigned differently in `if`/`else` (a union: completion shows the members of every option, each marked with its type in `detail`); reassignment to a different type later in the function. Tests in Task 3.
5. **Host-provided context**: host globals typed, `returnType` refinement carried through assignments, `stringArgument` completion inside the quotes of `getRecords("` style calls, host snippets gated by a predicate. Tests in Tasks 3 and 4 with a fake hook.

---

## File Structure

```
core/src/main/java/jythonls/core/
├─ Engine.java, EngineConfig.java, Analysis.java          facade (Task 3)
├─ types/TypeRef.java, TypeKind.java                       (Task 1)
├─ java/ClassSource.java, JarClassSource.java, JdkClassSource.java, ClassIndex.java,
│       JavaClassInfo.java, JavaMember.java, SourcesJar.java   (Tasks 1, 5)
├─ pylib/PyBuiltinTypes.java, PyModules.java, PyModuleInfo.java   (Task 2)
├─ infer/Evaluator.java, FlowState.java                    (Task 3)
├─ host/HostHook.java, DocumentContext.java, CallSite.java, Snippet.java   (Task 3)
├─ features/CompletionItem.java, CompletionKind.java, Completer.java, Snippets.java   (Task 4)
├─ features/SignatureHelp.java, Signatures.java, Hover.java, Hovers.java, InlayHint.java, InlayHints.java   (Task 5)
└─ lint/Linter.java (modified: new rules; delegates to Analysis)
core/src/testlib/java/testlib/...   tiny Java library used as a test classpath (Task 1)
core/src/test/resources/insight/*.py   completion / hover fixtures (Tasks 4, 5)
```

---

### Task 1: Types and the Java class model

**Files:**
- Create: `types/TypeRef.java`, `types/TypeKind.java`, `java/ClassSource.java`, `java/JarClassSource.java`, `java/JdkClassSource.java`, `java/ClassIndex.java`, `java/JavaClassInfo.java`, `java/JavaMember.java`
- Create: source set `testlib` (`core/src/testlib/java/testlib/...`) built into `testlib.jar` and `testlib-sources.jar` by Gradle, plus `testlib-broken.jar` = classes of `testlib.broken` compiled against a `testlib.missing` class that is NOT packaged.
- Test: `java/ClassIndexTest.java`, `java/JavaClassInfoTest.java`

**Interfaces:**
- Produces:
  - `enum TypeKind { UNKNOWN, JAVA_PACKAGE, JAVA_CLASS, JAVA_INSTANCE, JAVA_ARRAY, PY_MODULE, PY_CLASS, PY_INSTANCE, PY_FUNCTION, NONE, UNION }`
  - `final class TypeRef` (immutable): `kind`, `String name` (FQN for Java, dotted module or `builtins.str` style for Python), `TypeRef element` (array / iterable element, may be null), `List<TypeRef> options` (UNION), `String tag` (host tag, may be null). Factories `unknown()`, `none()`, `javaPackage(String)`, `javaClass(String)`, `javaInstance(String)`, `javaArray(TypeRef)`, `pyModule(String)`, `pyClass(String)`, `pyInstance(String)`, `pyFunction(String)`, `union(TypeRef...)` (flattens, dedupes, a single option returns itself, any UNKNOWN option makes the union UNKNOWN), `withTag(String)`, `withElement(TypeRef)`. `equals`/`hashCode`, `toString()` short display (`ArrayList`, `str`, `ArrayList | None`).
  - `interface ClassSource { Set<String> packages(); List<String> classes(String pkg); Class<?> load(String fqn); }`. `classes` returns simple names of top-level public classes; `load` returns null when the class can't be loaded (never throws).
  - `JarClassSource(List<File> jarsAndDirs, ClassLoader parent)`: lists by reading entry names (no loading); loads with a private `URLClassLoader`, `initialize=false`.
  - `JdkClassSource()`: lists JDK packages and classes from `jrt:/` when present, else from `${java.home}/lib/rt.jar`; loads via the bootstrap/platform loader.
  - `ClassIndex(List<ClassSource>)`: `boolean isPackage(String)`, `List<String> subPackages(String prefix)` (direct children; `""` = top level), `List<String> classesIn(String pkg)`, `JavaClassInfo classInfo(String fqn)` (cached, null if unknown). Built eagerly over package/class names, members resolved lazily per class.
  - `JavaClassInfo`: `String fqn`, `boolean isInterface`, `List<JavaMember> members(boolean statics)` (instance view = instance + inherited instance members; static view = static fields/methods/inner classes/constructors), `List<JavaMember> constructors()`, `List<JavaMember> named(String name, boolean statics)`, `TypeRef iterableElement()` (element type when the class is an `Iterable<T>`/`Iterator<T>`/`Enumeration<T>`/array or a Jython-iterable `Map` (keys), else null).
  - `JavaMember`: `enum Kind { METHOD, FIELD, BEAN_PROPERTY, INNER_CLASS, CONSTRUCTOR }`, `name`, `kind`, `boolean isStatic`, `TypeRef type` (field type / return type / class), `List<TypeRef> paramTypes`, `List<String> paramNames` (from `-parameters` or null; filled by Task 5 from sources), `String declaringClass`, `String signature()` display like `setValue(String attributeName, String val, long accessModifier) → void`.

- [ ] **Step 1: Write the testlib.** `testlib.Account` (fields `public static final int MAX`, private name; `getName()`, `setName(String)`, `isActive()`, overloads `set(String,String)`, `set(String,int)`, `set(String,String,long)`; `List<Item> items()`; `Item[] itemArray()`; inner `public static class Item { public String getCode(); }`; extends `testlib.Base` with `public void baseMethod()`; implements `testlib.Named` with `String displayName()`; `Account child(String rel)`). `testlib.Cursor` with `Account first()` and `Account next()`. `testlib.Explodes` whose static initialiser throws. `testlib.broken.UsesMissing` with `public String ok()` and `public testlib.missing.Gone bad()`. Javadoc comments on Account's methods (used in Task 5). Gradle: compile with `-parameters` OFF (so names come from sources in Task 5); tasks `testlibJar`, `testlibSourcesJar`, `testlibBrokenJar`; tests get their paths via system properties `testlib.jar`, `testlib.sources`, `testlib.broken`.
- [ ] **Step 2: Write failing tests.**
  - `ClassIndexTest.listsJdkPackagesAndClasses`: `isPackage("java.util")`, `subPackages("java")` contains `util`, `classesIn("java.util")` contains `ArrayList`, not `ArrayList$Itr`.
  - `ClassIndexTest.listsJarWithoutLoading`: index over testlib.jar has `testlib`, `testlib.broken`; `classesIn("testlib")` = Account, Base, Named (+ any others you add).
  - `JavaClassInfoTest.instanceMembersIncludeInheritedAndBeanProps`: instance view of Account has `getName`, `setName`, `name` (BEAN_PROPERTY, type str-equivalent `java.lang.String`), `active` (from `isActive`), `baseMethod`, `displayName`, and Object's `toString`; no `MAX`.
  - `staticViewHasStaticsAndInnerClasses`: static view has `MAX`, `Item` (INNER_CLASS).
  - `overloadsAreAllListed`: `named("set", false)` has 3 entries.
  - `genericsGiveElementTypes`: `items()` returns `JAVA_INSTANCE java.util.List` with element `testlib.Account$Item`; `itemArray()` returns `JAVA_ARRAY` of Item.
  - `missingDependencyDegrades`: class `testlib.broken.UsesMissing` from a source of only testlib-broken.jar: `named("ok")` present, no exception; `bad` absent or present with UNKNOWN return.
  - `neverInitialises`: a testlib class with a static initialiser that throws: listing and members work.
- [ ] **Step 3: Run `gradlew.bat :core:test`.** Expected: FAIL.
- [ ] **Step 4: Implement.** Reflection per class in the hierarchy separately (`getDeclaredMethods` of each superclass/interface, public only) so one failing class doesn't hide the rest; catch `LinkageError`, `TypeNotPresentException`, `SecurityException` per member. Bean properties follow Jython: `getX()`/`isX()` with no params → property `x` (lower-case first char unless the second char is upper-case too).
- [ ] **Step 5: Run `gradlew.bat :core:check`.** Expected: PASS (test + test271).
- [ ] **Step 6: Commit** `feat: java class index and reflection model`.

### Task 2: Jython builtins and stdlib

**Files:**
- Create: `pylib/PyBuiltinTypes.java`, `pylib/PyModules.java`, `pylib/PyModuleInfo.java`
- Test: `pylib/PyBuiltinTypesTest.java`, `pylib/PyModulesTest.java`

**Interfaces:**
- Consumes: `TypeRef` (Task 1), `Parser`, `Binder` (M1).
- Produces:
  - `PyBuiltinTypes`: `List<PyMember> members(String typeName)` for `str`, `unicode`, `int`, `long`, `float`, `bool`, `list`, `tuple`, `dict`, `set`, `file`, `NoneType`; `TypeRef returnTypeOf(String typeName, String member)` (hand table for the common ones: `str.split → list(str)`, `str.strip/lower/upper/replace/join/format → str`, `dict.get → unknown`, `dict.keys/values/items → list`, `list.pop → unknown`, `len → int`, etc.); `TypeRef builtinFunctionReturn(String name)` (`len→int`, `str→str`, `int→int`, `range→list(int)`, `open→file`, `dir→list(str)`, `isinstance→bool`, ...); `String doc(String typeName, String member)` from the runtime `__doc__`. Member names come from the Jython runtime (`__dir__()` of a sample instance), not hand-written.
  - `final class PyMember { name; TypeRef type; String doc; String signature; }` (shared with modules; put it in `pylib`).
  - `PyModules(File jythonHomeOrNull)`: `boolean exists(String dotted)`, `List<String> topLevel()` (builtin module names + `Lib/*.py` and packages), `List<String> subModules(String pkg)`, `PyModuleInfo module(String dotted)` (cached). Builtin modules (`sys.builtin_module_names`) are inspected through the runtime; `.py` modules are parsed with `Parser` + `Binder` (top-level defs, classes, assignments, `__all__`, docstrings), never imported. `jythonHome` may be a Jython install dir (has `Lib/`) or a `jython-standalone` jar (has `Lib/` inside); null = builtin modules only.
  - `PyModuleInfo`: `String name`, `List<PyMember> members()`, `String doc`.
- [ ] **Step 1: Failing tests:** `strMembersComeFromRuntime` (`split`, `startswith`, `join` present; `doc("str","split")` non-empty), `returnTables` (`returnTypeOf("str","split")` is a list of str), `builtinModuleListed` (`sys`, `time` in `topLevel()`; `module("sys").members()` has `argv`), `stdlibParsedNotImported` (with `jythonHome` = the jython-standalone 2.7.4 jar from the test classpath, `exists("os.path")`, `module("os").members()` has `getcwd`... note in Jython `os` is a .py module; and `module("json").members()` has `dumps` and `loads` with their docstrings), `noJythonHomeIsBuiltinsOnly` (`exists("json") == false`, no exception).
- [ ] **Step 2: Run.** Expected: FAIL. Add `org.python:jython-standalone:2.7.4` as a `testRuntimeOnly`-style file dependency resolved into a system property `jython.standalone` for this test only.
- [ ] **Step 3: Implement.**
- [ ] **Step 4: Run `gradlew.bat :core:check`.** Expected: PASS.
- [ ] **Step 5: Commit** `feat: jython builtin types and stdlib modules`.

### Task 3: Engine, host hook and flow-sensitive inference

**Files:**
- Create: `Engine.java`, `EngineConfig.java`, `Analysis.java`, `host/HostHook.java`, `host/DocumentContext.java`, `host/CallSite.java`, `host/Snippet.java`, `infer/Evaluator.java`, `infer/FlowState.java`
- Modify: `lint/Linter.java` (keep `Linter.lint(uri, text, LintOptions)` working; add rules below; `LintOptions` gains nothing: classpath/jythonHome live in `EngineConfig`, `Linter.lint(Analysis)` is the new entry)
- Test: `infer/EvaluatorTest.java`, `EngineTest.java`, lint fixtures `core/src/test/resources/lint/flow.py`, `java.py`

**Interfaces:**
- Consumes: Tasks 1–2, M1 `Parser`, `Binder`, `Scope`, `Symbol`.
- Produces:
  - `final class EngineConfig { List<File> classpath = new ArrayList<File>(); File jythonHome; HostHook hook = HostHook.NONE; List<ClassSource> extraSources = new ArrayList<ClassSource>(); boolean includeJdk = true; }` (a host passes its own `ClassSource` in `extraSources` and an empty classpath).
  - `final class Engine { Engine(EngineConfig); Analysis analyse(String uri, String text, DocumentContext ctx); ClassIndex classes(); PyModules modules(); }`. Results cached per (uri, text hash, ctx).
  - `final class Analysis { ParsedModule parsed(); Scope moduleScope(); List<Diagnostic> diagnostics(); TypeRef typeAt(int line, int col); /* type of the expression ending at the cursor */ TypeRef typeOfName(String name, int line, int col); Engine engine(); DocumentContext context(); }` (Tasks 4–5 add `completion`, `signatureHelp`, `hover`, `inlayHints` as methods delegating to `features/*`).
  - `final class DocumentContext { static final DocumentContext EMPTY; Map<String,String> values(); DocumentContext(Map<String,String>); String get(String key); }`
  - `final class CallSite { String receiverText; TypeRef receiverType; String method; List<TypeRef> argTypes; List<String> stringArgs; /* literal string args, null where not a literal */ int argIndex; /* argument the cursor is in, -1 if n/a */ Range range; }`
  - `final class Snippet { String label; String description; String body; /* LSP snippet syntax ${1:x} */ }`
  - `interface HostHook { Map<String, TypeRef> globals(DocumentContext ctx); TypeRef returnType(CallSite call, DocumentContext ctx); /* null = default */ List<CompletionItem> stringArgument(CallSite call, String prefix, DocumentContext ctx); List<Snippet> snippets(DocumentContext ctx, Analysis a); String docs(JavaMember member); /* null = none */ HostHook NONE = ...; }` (Java 8: `NONE` is a constant of an abstract adapter class `HostHookAdapter` that returns empty/null everywhere; hosts extend the adapter). `CompletionItem` is defined in Task 4; create the class now with the fields listed there so the interface compiles.
  - Host globals become Binder host names (their keys) and their types seed the module FlowState.
- Flow-sensitive evaluator (the algorithm the tests pin):
  - Per scope, walk statements in order carrying `FlowState` = map name → TypeRef plus a set of names *definitely assigned*.
  - Assignment / import / def / class / for target / with-as / except-as set the type (and mark assigned). `del` removes.
  - `if/elif/else`, `try/except/else/finally`: evaluate each branch from a copy; merge = per-name `union` of the branch types, a name is definitely assigned only if assigned in every branch that falls through (a branch ending in `return`/`raise`/`continue`/`break` doesn't fall through).
  - `while`/`for`: evaluate the body twice from the entry state (second pass with the first pass's merged result) and merge with the entry state; names assigned only inside the loop are not definitely assigned after it (except `while True:` with a `break`, which you may treat as not definitely assigned: keep it simple).
  - Expression types: literals → py types; Name → current state (or enclosing scope's final state, or host global type, or builtin); `a.b` → member type (Java: field / bean property / method → PY_FUNCTION-like bound method; Python class/module: member); call → Java overload by arg count then by known arg types (first match), Python function → union of its `return` expression types, class → instance, builtin function table, host `returnType` first when non-null; subscript of JAVA_ARRAY/list with element → element; `for x in e` → `iterableElement` / list element. Host tags pass through method calls whose return type equals the receiver type (e.g. `getMbo`, `moveFirst` returning the same interface) unless the hook refines them.
  - Function parameters are UNKNOWN unless defaulted to a literal.
  - Module-level names seen from inside functions take the module scope's type at the END of the module.
- New lint rules (fixtures `flow.py`, `java.py`):
  - `used-before-assignment` (ERROR): a function-local name read where it is definitely NOT assigned on any path (`print total` before `total = 0`).
  - `possibly-unbound` (WARNING): a function-local name read where it is assigned on some paths but not all (`if ok: msg = 1` then `print msg`).
  - `unresolved-import` (ERROR): `from P import X` where P is a known Java package or class and X is neither a class, sub-package nor static member; `import a.b` where `a` is a known Java top-level package but `a.b` doesn't exist. Python modules: only when jythonHome is set and the module is absent. Unknown roots are never flagged (a host may add them).
  - `unknown-attribute` (WARNING): `x.y` where x is JAVA_INSTANCE/JAVA_CLASS of a fully listed class and y is not a member in that view.
  - `no-matching-overload` (WARNING): a call on a Java method where no overload takes that many arguments (varargs accept any count ≥ fixed params).
  - Module-scope reads are never flagged by the two flow rules (module order is the host's concern).
- [ ] **Step 1: Failing tests** (`EvaluatorTest`, each asserts `typeOfName` or `typeAt` at a position):
  - `literalsAndBuiltins`: `s = "x"` → str; `n = len(s)` → int; `parts = s.split(",")` → list of str.
  - `javaConstructionAndMethods` (classpath testlib.jar): `from testlib import Account`; `a = Account()` → JAVA_INSTANCE testlib.Account; `nm = a.getName()` → java.lang.String; `its = a.items()` → List with element Item; `for it in its:` → `it` is Item; `arr = a.itemArray(); arr[0]` → Item.
  - `beanPropertyType`: `a.name` → String.
  - `reassignmentChangesType`: `x = "a"` then line later `x = Account()` → each position sees its own type.
  - `branchesUnion`: if/else assign str and Account → union at the merge.
  - `whileLoopMoveNext`: with a fake hook typing global `s` as `testlib.Cursor`, `m = s.first()` / `while m: ... m = s.next()` → `m` is Account inside the loop.
  - `hostGlobalsAndReturnType`: fake hook: globals `{"acct": javaInstance("testlib.Account").withTag("A")}`, `returnType` maps `acct.child("X")` (`Account.child(String)` from the testlib) to Account tagged `X`; `c = acct.child("X")` → tag X; `d = c.child("Y")` → tag Y; `e = c.getName()` → String, no tag.
  - `functionReturnTypes`: `def f(): return Account()` then `v = f()` → Account.
  - `unknownStaysUnknown`: `def g(p): return p.foo()` → `g(1)` UNKNOWN.
  - `EngineTest.cachesAndIsThreadSafe`: same text twice → same Analysis instance; 8 threads analysing different texts → no exception.
  - lint fixtures `flow.py` (used-before-assignment, possibly-unbound, and valid cases: assigned in both branches, assigned before loop, `try/except` where both assign, `global`) and `java.py` (unresolved-import for `from java.util import NoSuchThing`, unknown-attribute `ArrayList().nosuch`, no-matching-overload `Account().set("a")`, and valid ones). The fixture runner gets an optional first-line header `# classpath: testlib` that the test resolves to testlib.jar.
- [ ] **Step 2: Run.** Expected: FAIL.
- [ ] **Step 3: Implement** `Engine`, `Analysis`, host types, `Evaluator`, the lint rules; `Linter.lint(uri, text, LintOptions)` builds a default Engine (JDK only, cached static) so the CLI keeps working.
- [ ] **Step 4: Run `gradlew.bat :core:check`.** Expected: PASS, including all M1 fixtures unchanged.
- [ ] **Step 5: Commit** `feat: engine, host hook and flow-sensitive inference` (and a separate `feat: flow and java lint rules` commit if convenient).

### Task 4: Completion and snippets

**Files:**
- Create: `features/CompletionItem.java` (fields defined here, class created in Task 3), `features/CompletionKind.java`, `features/Completer.java`, `features/Snippets.java`
- Modify: `Analysis.java` (`List<CompletionItem> completion(int line, int col)`)
- Test: `features/CompleterTest.java`, fixtures `core/src/test/resources/insight/*.py`

**Interfaces:**
- Produces:
  - `enum CompletionKind { MODULE, PACKAGE, CLASS, INTERFACE, METHOD, FUNCTION, FIELD, PROPERTY, VARIABLE, CONSTANT, KEYWORD, SNIPPET, VALUE }`
  - `final class CompletionItem { String label; CompletionKind kind; String detail; /* type or signature */ String documentation; /* markdown, may be null */ String insertText; /* null = label */ boolean snippet; String sortText; Range replace; /* the range the item replaces: the identifier prefix at the cursor */ }`
  - `Completer.complete(Analysis a, int line, int col) → List<CompletionItem>`
- Contexts (exactly the spec table): `import ` / `import a.` → top-level / sub-packages and modules; `from ` / `from a.` → packages and modules; `from a.b import ` and after a comma in that list → classes, sub-packages, static members of a class, module members; `x.` → members of x's type (Java instance view vs static view; Python module/class/instance members; union = all options' members, `detail` names the type); `x.` with UNKNOWN → empty list; start of statement → names in scope (locals, enclosing, module, host globals, builtins), keywords, snippets; elsewhere in an expression → names in scope + keywords valid in expressions (`not`, `and`, `or`, `lambda`, `None`, `True`, `False`, `if`, `else`), no snippets; inside a string literal that is an argument of a call → host `stringArgument`, else nothing; inside a comment → nothing.
- Broken text: if the cursor's statement didn't survive the parse, cut the statement at the cursor, append a placeholder identifier `__jls__` (and close open brackets), re-analyse that text, and complete as if the cursor were at the end of `__jls__`. Placeholder never appears in results.
- Ordering: items matching the typed prefix only (case-insensitive prefix match; Monaco/VS Code also filter, we just don't send non-matching items); `sortText`: locals < enclosing < module < host < builtins < keywords < snippets; members: own declaring class first, `java.lang.Object` members last; bean properties next to their getter.
- Generic snippets in `Snippets` (only at statement start): `for`, `while`, `if`, `try/except`, `try/finally`, `def`, `class`, `with`, `ifmain` (`if __name__ == "__main__":`). Host snippets from `HostHook.snippets` appended.
- [ ] **Step 1: Failing tests** (`CompleterTest`, fixtures mark the cursor with `|` in the text; helper strips it and returns line/col). Each asserts labels contained / not contained:
  - `fromPackageImport`: `from java.util import Arr|` → contains `ArrayList`, `Arrays`; not `HashMap`, not `getName`.
  - `fromImportAfterComma`: `from java.util import List, Arr|` → `ArrayList`.
  - `bareFrom`: `from |` → `java`, `javax`, `testlib`; no snippets, no `len`.
  - `importDotted`: `import java.ut|` → `util`.
  - `memberOfJavaInstance`: `a = Account()\na.|` → `getName`, `name`, `set` (3 overloads collapsed into one item with `detail` "3 overloads"), `baseMethod`; not `MAX`.
  - `staticMembers`: `Account.|` → `MAX`, `Item`.
  - `unknownReceiverIsEmpty`: `def f(p):\n  p.|` → empty.
  - `halfTypedAfterOpenParenAbove`: `x = foo(\na = Account()\na.|` → still `getName`.
  - `statementStartHasSnippetsAndScope`: `|` in a function body → locals, `len`, `for` snippet, keywords; in expression position `x = |` → no snippets.
  - `insideStringUsesHook`: fake hook returns `["CUSTOMER","ORDER"]` for `acct.child(` arg 0 → `c = acct.child("OR|` → `ORDER` only, `replace` covers `OR`.
  - `insideCommentIsEmpty`.
  - `hostSnippetGated`: hook returns a snippet only when `ctx.get("kind")` is `object`; with `kind=adhoc` it is absent.
  - `pythonModuleMembers` (jythonHome set): `import json\njson.|` → `dumps`, `loads`.
  - `builtinTypeMembers`: `s = "x"\ns.|` → `split`, `startswith`.
- [ ] **Step 2: Run.** Expected: FAIL.
- [ ] **Step 3: Implement.**
- [ ] **Step 4: Run `gradlew.bat :core:check`.** Expected: PASS.
- [ ] **Step 5: Commit** `feat: context-aware completion and snippets`.

### Task 5: Signature help, hover, inlay hints, sources-jar docs

**Files:**
- Create: `java/SourcesJar.java`, `features/SignatureHelp.java`, `features/Signatures.java`, `features/Hover.java`, `features/Hovers.java`, `features/InlayHint.java`, `features/InlayHints.java`
- Modify: `Analysis.java` (`SignatureHelp signatureHelp(int line, int col)`, `Hover hover(int line, int col)`, `List<InlayHint> inlayHints(Range range)`), `java/ClassIndex.java` (attach sources)
- Test: `features/SignaturesTest.java`, `features/HoversTest.java`, `features/InlayHintsTest.java`, `java/SourcesJarTest.java`

**Interfaces:**
- Produces:
  - `SourcesJar.forJar(File jar) → SourcesJar` or null (looks for `<name>-sources.jar` next to it); `String javadoc(String fqn, String member, int paramCount)` (markdown: first sentence + `@param`/`@return` lines; HTML tags stripped, `{@code x}` → `` `x` ``); `List<String> paramNames(String fqn, String member, List<String> paramTypeSimpleNames)`. Light scanner over the `.java` text (comments, strings, braces); no Java parser dependency. Mark it `// ponytail:` with its ceiling (generics-heavy signatures may not match; upgrade path: JavaParser).
  - `final class SignatureHelp { List<Sig> signatures; int activeSignature; int activeParameter; static final class Sig { String label; String doc; List<String> params; /* labels as substrings of label */ } }`
  - `final class Hover { String markdown; Range range; }`
  - `final class InlayHint { int line; int col; String label; /* "name:" */ }`
- Behaviour:
  - Signature help inside the parens of a call to a Java method/constructor or Python function: all overloads, active signature = first overload whose parameter count ≥ current argument index + 1 and whose known arg types match; active parameter = argument index under the cursor. Docs from sources jar, else host `docs`, else none.
  - Hover on a name / attribute / call: code block with the type or signature (`(variable) m: Account`, `(method) Account.set(String key, String value) → void`, `(class) java.util.ArrayList`, `(module) json`), then the docs. UNKNOWN → null (no hover).
  - Inlay hints: for calls to Java methods/constructors whose param names are known (sources jar or `-parameters`), before each positional literal argument (string, number, `None`, `True`/`False`) show `name:`; skip when the argument is a variable whose name equals the parameter name, and skip single-argument setters (`setName("x")`). Never show `arg0`.
- [ ] **Step 1: Failing tests:** `SourcesJarTest.javadocAndParamNames` (Account.set(String,String,long) → names `key, value, flags` and doc first sentence as written in the testlib), `SignaturesTest.overloadsAndActiveParam` (`a.set("k", |` → 3 sigs, active param 1, active sig is one with ≥2 params), `constructorSignature`, `pythonFunctionSignature` (`def f(a, b=1)` → `f(a, b=1)`), `HoversTest.variableMethodClassModule` (four cases above, docs included for Account.set), `unknownHasNoHover`, `InlayHintsTest.literalsGetNames` (`a.set("k", "v", 1)` → hints `key:`, `value:`, `flags:`), `noHintsWithoutNames` (a JDK method without sources → none), `noHintForMatchingVariableName`.
- [ ] **Step 2: Run.** Expected: FAIL.
- [ ] **Step 3: Implement.**
- [ ] **Step 4: Run `gradlew.bat :core:check`.** Expected: PASS.
- [ ] **Step 5: Commit** `feat: signature help, hover and inlay hints`.

### Task 6: CLI query commands and performance

**Files:**
- Modify: `cli/Main.java`, `README.md`
- Test: `cli/MainTest.java` (extend), `PerformanceTest.java`

**Interfaces:**
- CLI additions:
  ```
  jython-ls lint     [--classpath p1;p2] [--jython-home path] [--globals a,b] [--no-hints] <file.py>...
  jython-ls complete [--classpath ...] [--jython-home ...] [--globals ...] <file.py> <line>:<col>
  jython-ls hover    (same options) <file.py> <line>:<col>
  jython-ls signature (same options) <file.py> <line>:<col>
  ```
  `--classpath` entries separated by `File.pathSeparator`; a directory entry adds every `*.jar` in it (non-recursive) plus the directory itself as a class folder. Line and column are 1-based on the command line. `complete` prints one item per line: `<label>\t<kind>\t<detail>`. `hover` prints the markdown. `signature` prints each signature, the active one prefixed with `>`. Exit 0 always for queries unless usage error (2).
- [ ] **Step 1: Failing tests:** `MainTest.completeFromImport` (temp file `from java.util import Arr`, `complete file 1:26` → output has a line starting `ArrayList\tclass`), `hoverPrintsType`, `classpathDirectoryAddsJars`, `helpListsNewCommandsAndFlags`.
- [ ] **Step 2: `PerformanceTest`** (tagged `perf`, run by `check`): generate a 2,000-line script (functions using Account / ArrayList / str methods), Engine over JDK + testlib + jython-standalone jar as extra classpath; assert engine build < 3 s, first `analyse` < 500 ms, then 200 random completion/hover/signature queries with p95 < 100 ms. Print the measured numbers.
- [ ] **Step 3: Run.** Expected: FAIL (commands missing).
- [ ] **Step 4: Implement.** If performance misses, profile and fix the hot spot (index build, re-analysis per query); do not loosen the thresholds without saying so in the report.
- [ ] **Step 5: Run `gradlew.bat build`; then by hand:** `java -jar core/build/libs/jython-ls-core-0.1.0-cli.jar complete <tmp file with "from java.util import Arr"> 1:26`. Expected: `ArrayList`, `Arrays`, ... printed.
- [ ] **Step 6: README** usage for the new commands and flags; how to point `--classpath` at an application's jars and `--jython-home` at a Jython install.
- [ ] **Step 7: Commit** `feat: classpath-aware cli queries and performance test`.
