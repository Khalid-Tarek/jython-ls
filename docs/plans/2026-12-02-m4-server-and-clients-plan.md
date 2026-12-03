# jython-ls Milestone 4 (LSP server and clients) Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** A stdio LSP server jar any editor can launch, a VS Code extension (`.vsix`) that bundles it, setup docs for JetBrains (LSP4IJ) and Neovim, and everything a first GitHub release needs except the publishing itself.

**Architecture:** New Gradle subproject `server` (Java 17, lsp4j) that adapts `core`'s `Engine`/`Analysis` to LSP. New folder `clients/vscode` (TypeScript, `vscode-languageclient`). Java and stdlib definitions are written as read-only files in a cache folder so every client can open them (no custom LSP request).

**Tech Stack:** lsp4j 0.24.x (`org.eclipse.lsp4j`), Java 17 for `server`; Node 24 + TypeScript + `vscode-languageclient` 9.x + `@vscode/vsce` for the extension.

**Spec:** `docs/plans/2026-12-01-jython-ls-design.md` (Milestone 4: Release). Core API: milestones 2 and 3 plans.

## Global Constraints

- `core` stays Java 8 source and has no lsp4j dependency. `server` compiles `--release 17` and depends on `core` (modern classes) + `jython-slim` + lsp4j.
- Server jar: `server/build/libs/jython-ls-server-<v>.jar`, self-contained (fat), `Main-Class: jythonls.server.Main`, runs with `java -jar` on Java 17+. Only stdio transport.
- Configuration keys (identical in `.jython-ls.json` at the workspace root, LSP `initializationOptions`, and `workspace/didChangeConfiguration` under section `jythonls`): `classpath` (array of paths; a directory adds its `*.jar` and itself; relative paths resolve against the workspace root), `jythonHome` (path or null), `globals` (object name → Java FQN or null for untyped; an array of names is also accepted = all untyped), `hints` (boolean, default true: unused-code hints and inlay hints). Precedence: didChangeConfiguration > initializationOptions > `.jython-ls.json`. A config change rebuilds the Engine and re-publishes diagnostics for open documents.
- Typed globals become `HostHook.globals` entries (`TypeRef.javaInstance(fqn)`), so `"context": "java.util.HashMap"` gives member completion on `context.` when that class is on the classpath.
- Virtual documents (`jythonls:/java/...`, `jythonls:/lib/...` from core) are materialised under `<user cache>/jython-ls/virtual/<same path>` (`%LOCALAPPDATA%` on Windows, `$XDG_CACHE_HOME` or `~/.cache` elsewhere), marked read-only, and returned as `file:` URIs.
- Diagnostics: published on open and on change, debounced 300 ms per document; stale results (older document version) are dropped.
- No GitHub publishing, no marketplace upload, no pushing. Khalid does those.
- Every user-visible change from here on gets a `CHANGELOG.md` entry (create it in Task 4, Keep a Changelog, everything so far under `[Unreleased]`).

## Review Focus

1. **Rapid edits**: 20 `didChange` notifications in 100 ms, then a completion: the answer reflects the last version, diagnostics are published once for the last version, no exception in the log. Test in Task 1.
2. **Missing or bad config**: classpath entry that does not exist, `jythonHome` pointing at nothing, malformed `.jython-ls.json`: the server starts, logs a `window/logMessage` warning naming the problem, and works with what it has. Test in Task 1.
3. **Windows paths and URIs**: `file:///c%3A/Users/...` (VS Code style, encoded colon) and `file:///C:/Users/...` both map to the same document; virtual-file URIs round-trip. Test in Task 2.
4. **Java not found / wrong Java version** in the VS Code extension: a clear error notification naming the `jythonls.java.home` setting, not a silent failure. Covered by the extension's activation code and README (manual check).
5. **Pylance/Pylint also active on the same `.py` files**: README explains how to scope jython-ls with `jythonls.include` and disable the Python extension's language server for those folders. Docs in Task 3.

---

### Task 1: LSP server core loop

**Files:**
- Create: `server/build.gradle.kts`; `server/src/main/java/jythonls/server/Main.java`, `JythonLanguageServer.java`, `JythonTextDocumentService.java`, `JythonWorkspaceService.java`, `ServerConfig.java`, `Documents.java`, `Convert.java` (core types ↔ lsp4j types)
- Modify: `settings.gradle.kts` (include `server`)
- Test: `server/src/test/java/jythonls/server/ServerTest.java` (in-process client/server over piped streams with lsp4j `Launcher`)

**Interfaces:**
- Capabilities advertised: `textDocumentSync` Full; `completionProvider` (trigger characters `.`, `"`, `'`; resolveProvider false); `signatureHelpProvider` (triggers `(`, `,`); `hoverProvider`; `definitionProvider`; `referencesProvider`; `documentHighlightProvider`; `renameProvider` with `prepareProvider: true`; `semanticTokensProvider` full with core's legend; `inlayHintProvider`.
- `ServerConfig.load(File workspaceRoot, JsonElement initOptions) → ServerConfig`; `ServerConfig.merge(JsonElement settings) → ServerConfig`; `EngineConfig toEngineConfig()`; `List<String> problems()` (warnings to log).
- `Documents`: uri → (version, text, cached Analysis); normalises Windows file URIs.
- Each request runs on a worker pool via `CompletableFuture`, honours lsp4j cancellation, and catches every exception into a `window/logMessage` error plus an empty result.

- [ ] **Step 1: Failing tests in `ServerTest`:** `initializeAdvertisesCapabilities`; `didOpenPublishesDiagnostics` (`print x` → one `undefined-name`); `completionAfterImport` (`from java.util import Arr` → `ArrayList`); `hoverAndSignature`; `typedGlobalsFromInitOptions` (`globals: {"acct": "testlib.Account"}`, classpath testlib.jar → `acct.` completes `getName`); `rapidEditsLastVersionWins`; `badConfigStillStarts` (missing jar, missing jythonHome, malformed `.jython-ls.json` → logMessage warnings, completion still works); `configChangeRebuildsEngine`; `exceptionsBecomeEmptyResults` (force an exception via a test hook).
- [ ] **Step 2: Run** `gradlew.bat :server:test`. Expected: FAIL.
- [ ] **Step 3: Implement.**
- [ ] **Step 4: Run** `gradlew.bat build`. Expected: PASS; `server/build/libs/jython-ls-server-0.1.0.jar` exists; `java -jar` on it with no stdin closes cleanly.
- [ ] **Step 5: Commit** `feat: stdio language server`.

### Task 2: Navigation over LSP and virtual files

**Files:**
- Create: `server/src/main/java/jythonls/server/VirtualFiles.java`
- Modify: `JythonTextDocumentService.java`, `Convert.java`
- Test: `ServerTest` (extend), `VirtualFilesTest.java`

**Interfaces:**
- `VirtualFiles(File cacheRoot)`: `URI materialise(Engine, String jythonlsUri)` (writes once per content hash, read-only), `File root()`.
- definition/references/documentHighlight/rename/prepareRename/semanticTokens/inlayHint wired to core. A request on a materialised virtual file answers hover/definition (it is a read-only Java or Python file) but rename there returns an error.

- [ ] **Step 1: Failing tests:** `definitionOfJavaMemberIsReadOnlyFile` (location URI is `file:` under the cache root, file exists, read-only, line points at the member), `referencesAndRename` (WorkspaceEdit with the right edits), `semanticTokensLegendMatches`, `inlayHintsInRange`, `windowsUriForms` (`file:///c%3A/...` and `file:///C:/...` same document), `VirtualFilesTest.writesOnceAndRoundTrips`.
- [ ] **Step 2: Run.** Expected: FAIL.
- [ ] **Step 3: Implement.**
- [ ] **Step 4: Run** `gradlew.bat build`. Expected: PASS.
- [ ] **Step 5: Commit** `feat: navigation over lsp with read-only virtual files`.

### Task 3: VS Code extension and editor docs

**Files:**
- Create: `clients/vscode/package.json`, `tsconfig.json`, `src/extension.ts`, `README.md`, `.vscodeignore`, `LICENSE` (copy of root), `icon.png` (simple 128×128 mark, generated, no third-party logo)
- Create: `docs/editors.md` (VS Code, JetBrains via LSP4IJ, Neovim via `vim.lsp.start` / nvim-lspconfig custom config, Sublime LSP optional one-liner)
- Create: `scripts/package-vscode.ps1` (builds the server jar, copies it to `clients/vscode/server/jython-ls-server.jar`, runs `npm ci`, `npm run compile`, `npx @vscode/vsce package`; output `clients/vscode/jython-ls-<v>.vsix`)
- Modify: `.gitignore` (`clients/vscode/node_modules/`, `clients/vscode/out/`, `clients/vscode/server/`, `*.vsix`)

**Interfaces:**
- Extension id `jython-ls`, display name "Jython Language Server", publisher placeholder `jython-ls` (Khalid sets the real publisher before Marketplace upload; say so in README).
- Activates on `onLanguage:python`. Document selector: `{ scheme: "file", language: "python", pattern }` for each glob in `jythonls.include` (default `["**/*.py"]`).
- Settings: `jythonls.java.home` (string, default empty → `JAVA_HOME`, then `java` on PATH), `jythonls.server.jar` (default: bundled), `jythonls.include` (string[]), `jythonls.classpath` (string[]), `jythonls.jythonHome` (string), `jythonls.globals` (object or string[]), `jythonls.hints` (boolean, true). The last four are sent as `initializationOptions` and on change via `workspace/didChangeConfiguration` section `jythonls`.
- On start, run `java -version`; if missing or < 17, show an error with a button "Open settings" focused on `jythonls.java.home`.
- Commands: `jythonls.restart` ("Jython: Restart Language Server"), `jythonls.showLog`.

- [ ] **Step 1:** Write the extension; `npm run compile` must pass with `strict` TypeScript.
- [ ] **Step 2:** Run `powershell -File scripts/package-vscode.ps1`. Expected: a `.vsix` produced; list its size and contents (`npx @vscode/vsce ls`).
- [ ] **Step 3: Smoke test without UI:** a small Node script `clients/vscode/test/smoke.mjs` (run by `npm test`) that spawns the bundled server jar with `vscode-jsonrpc/node` over stdio, sends initialize + didOpen (`from java.util import Arr`) + completion, and asserts `ArrayList` is returned. Run `npm test`. Expected: PASS.
- [ ] **Step 4:** Write `docs/editors.md` with exact config for each editor (VS Code: install the vsix with `code --install-extension`, settings example for a host-style project with typed globals and a classpath folder; JetBrains: LSP4IJ "New Language Server" → command `java -jar <path>`, mappings `*.py`, initialization options JSON; Neovim: Lua snippet with `cmd`, `filetypes = {"python"}`, `root_dir`, `init_options`). Link it from README.
- [ ] **Step 5: Commit** `feat: vs code extension and editor setup docs`.

### Task 4: Release readiness

**Files:**
- Create: `CHANGELOG.md` (Keep a Changelog; `[Unreleased]` with Added entries for: linter, Java interop, completion, signature help, hover, inlay hints, definition, references, rename, semantic tokens, LSP server, VS Code extension, two core builds)
- Create: `.github/workflows/build.yml` (on push/PR: JDK 17 + Node 24, `gradlew build`, package the vsix, upload jars + vsix as artifacts) and `.github/workflows/release.yml` (on tag `v*`: same build, create a GitHub Release with `jython-ls-core-<v>-java8.jar`, `-java17.jar`, `-cli.jar`, `jython-ls-server-<v>.jar`, the `.vsix`)
- Modify: `README.md` (features list with a one-line example each, install for CLI / VS Code / JetBrains / Neovim / embedding as a library with `HostHook`, configuration reference, limits, license), `gradle.properties` stays `0.1.0`
- Create: `docs/embedding.md` (using `core` as a library: `EngineConfig`, `ClassSource` for a host class loader, `HostHook` with a worked example of typed globals, `returnType` tags and `stringArgument`)

- [ ] **Step 1:** Write the files. Validate workflow YAML syntax with `npx --yes yaml-lint .github/workflows/*.yml` (or any available YAML parser).
- [ ] **Step 2:** `gradlew.bat build` and `scripts/package-vscode.ps1` from a clean tree (`git clean -xdf` is NOT allowed; instead `gradlew.bat clean` and delete `clients/vscode/out`). Expected: all artifacts produced.
- [ ] **Step 3: Commit** `docs: release readiness (changelog, workflows, embedding guide)`.
