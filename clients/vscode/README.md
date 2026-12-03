# Jython Language Server for VS Code

This extension provides Jython 2.7 diagnostics, Java-aware completion, navigation, hover, signature help, semantic tokens and parameter hints for Python files. The extension bundles a Java 17+ server jar.

Set `jythonls.java.home` when Java 17 or newer is not on `PATH` or in `JAVA_HOME`. Configure `jythonls.include` to choose which Python files this server owns. The placeholder publisher is `jython-ls`; set the real publisher before publishing to the Marketplace.

See `docs/editors.md` in the project repository for classpath, typed global and other editor configuration.
