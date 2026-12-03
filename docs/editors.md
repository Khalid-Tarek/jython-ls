# Editor setup

The language server runs as `java -jar <path-to-jython-ls-server.jar>` and requires Java 17 or newer. Configure `classpath` with jars or directories containing jars and classes. Relative paths resolve from the workspace root. `globals` accepts an object mapping injected names to Java class names, or an array of untyped names.

## VS Code

Build/install the extension package from the repository root:

```powershell
powershell -File scripts/package-vscode.ps1
code --install-extension clients/vscode/jython-ls-0.1.0.vsix
```

Example `.vscode/settings.json` for a host project:

```json
{
  "jythonls.include": ["scripts/**/*.py"],
  "jythonls.classpath": ["lib", "build/classes"],
  "jythonls.docPaths": ["docs/api", "lib/host-api-javadoc.jar"],
  "jythonls.globals": { "context": "java.util.HashMap", "log": "java.util.logging.Logger" },
  "jythonls.hints": true
}
```

`jythonls.docPaths` lists where hover and completion take Javadoc from, besides the `-sources.jar` next to each classpath jar. An entry is a `-sources.jar`, a JDK `src.zip`, a source folder, a `-javadoc.jar`, a Javadoc HTML zip or a Javadoc HTML folder (Java 8 or modern layout); relative paths resolve from the workspace root. Entries are opened only when a hover or completion needs a class from them. Without an entry that covers `java.*`, the JDK's own `src.zip` is used when the Java that runs the server has one (`<java.home>/lib/src.zip`, `<java.home>/src.zip` or `<java.home>/../src.zip`).

Set `jythonls.java.home` to the Java 17+ installation directory if Java is not available through `JAVA_HOME` or `PATH`. If Pylance or Pylint is also active, scope jython-ls with `jythonls.include` and disable the Python extension's language server for those folders to avoid duplicate diagnostics.

## JetBrains IDEs with LSP4IJ

Install LSP4IJ, then open **Settings → Languages & Frameworks → Language Servers → New Language Server**. Use:

- Name: `Jython Language Server`
- Command: `java -jar <absolute-path-to-jython-ls-server.jar>`
- File name patterns: `*.py`
- Language: Python
- Initialization options:

```json
{
  "classpath": ["/workspace/lib", "/workspace/classes"],
  "docPaths": ["/workspace/docs/api"],
  "jythonHome": null,
  "globals": { "context": "java.util.HashMap", "log": "java.util.logging.Logger" },
  "hints": true
}
```

Use absolute classpath paths when the IDE starts the server with a different working directory.

## Neovim

With Neovim's built-in LSP client, add a configuration such as:

```lua
vim.lsp.start({
  name = "jython-ls",
  cmd = { "java", "-jar", vim.fn.expand("~/tools/jython-ls-server.jar") },
  filetypes = { "python" },
  root_dir = vim.fs.root(0, { ".git", ".jython-ls.json" }),
  init_options = {
    classpath = { "lib", "build/classes" },
    globals = { context = "java.util.HashMap", log = "java.util.logging.Logger" },
    hints = true,
  },
})
```

With `nvim-lspconfig`, define a custom server with the same `cmd`, `filetypes`, `root_dir`, and `init_options` values, then call `vim.lsp.enable("jython-ls")` on current Neovim or the matching `lspconfig` setup function on older versions.

## Sublime Text (optional)

Install Sublime LSP and add a custom server with command `java -jar <absolute-path-to-jython-ls-server.jar>`, selector `source.python`, and initialization options in the same format shown above.
