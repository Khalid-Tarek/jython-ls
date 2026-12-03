package jythonls.cli;

import java.io.File;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.Charset;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import jythonls.core.Analysis;
import jythonls.core.Diagnostic;
import jythonls.core.Engine;
import jythonls.core.Severity;
import jythonls.core.features.CompletionItem;
import jythonls.core.features.Hover;
import jythonls.core.features.Location;
import jythonls.core.features.Rename;
import jythonls.core.features.SemanticTokens;
import jythonls.core.features.RenameResult;
import jythonls.core.features.SignatureHelp;
import jythonls.core.lint.LintOptions;
import jythonls.core.lint.Linter;

public final class Main {
    private static final String HELP = ""
            + "Usage:\n"
            + "  jython-ls lint      [options] <file.py>...\n"
            + "  jython-ls complete  [options] <file.py> <line>:<col>\n"
            + "  jython-ls hover     [options] <file.py> <line>:<col>\n"
            + "  jython-ls signature [options] <file.py> <line>:<col>\n"
            + "  jython-ls definition [options] <file.py> <line>:<col>\n"
            + "  jython-ls references [options] <file.py> <line>:<col>\n"
            + "  jython-ls rename     [options] <file.py> <line>:<col> <newName>\n"
            + "  jython-ls tokens     [options] <file.py>\n"
            + "  jython-ls --help | --version\n"
            + "\n"
            + "Commands:\n"
            + "  lint             check Jython 2.7 files for syntax errors, undefined names and unused code\n"
            + "  complete         print completion proposals at a position, one per line: <label> TAB <kind> TAB <detail>\n"
            + "  hover            print the hover markdown at a position (nothing when there is none)\n"
            + "  signature        print the overloads of the call around a position; the active one starts with '>'\n"
            + "  definition       print where the symbol at a position is defined, as <uri>:<line>:<col>; a jythonls:\n"
            + "                   virtual document (Java source or outline, stdlib module) also shows its first 5 lines\n"
            + "  references       print every occurrence of the symbol at a position in the file, as <path>:<line>:<col>\n"
            + "  rename           print the file's text with the symbol at a position renamed (the file is not changed);\n"
            + "                   refused with exit 1 for builtins, host globals, Java members and module names\n"
            + "  tokens           print the semantic tokens of the file, one per line: <line>:<col> <length> <type> [modifiers]\n"
            + "\n"
            + "Positions are 1-based line and column (UTF-16 code units), e.g. 3:12.\n"
            + "\n"
            + "Options:\n"
            + "  --classpath p1;p2  jars and class folders the scripts can use, separated by the platform's path\n"
            + "                     separator; a folder adds every *.jar in it and itself. A jar's\n"
            + "                     <name>-sources.jar next to it supplies parameter names and Javadoc\n"
            + "                     (default: the JDK only)\n"
            + "  --docpath p1;p2    where Javadoc comes from, besides the -sources.jar next to each classpath jar:\n"
            + "                     -sources.jar, a JDK src.zip, source folders, -javadoc.jar, Javadoc HTML zips or\n"
            + "                     folders; opened only when a hover or completion needs a class from it\n"
            + "                     (default: the running JDK's own src.zip for java.* classes, when it has one)\n"
            + "  --jython-home path a Jython install folder or jython-standalone jar, for Python modules\n"
            + "                     (default: builtin modules only)\n"
            + "  --globals a,b,c    names the host injects into scripts; never reported as undefined\n"
            + "                     (default: none)\n"
            + "  --no-hints         lint only: do not report unused imports and variables (default: reported)\n"
            + "\n"
            + "Other options:\n"
            + "  --help           show this help\n"
            + "  --version        show the version\n"
            + "\n"
            + "Lint output, one line per problem:\n"
            + "  <path>:<line>:<column>: <severity> [<code>] <message>\n"
            + "\n"
            + "Exit status: 0 no errors (hints are fine; queries always), 1 lint errors found or a rename refused, 2 usage error or unreadable file\n";

    private Main() {}

    public static void main(String[] args) {
        System.exit(run(args, System.out, System.err));
    }

    static int run(String[] args, PrintStream out, PrintStream err) {
        if (args.length == 0) return usage(err, "no command given");
        String cmd = args[0];
        if (cmd.equals("--help") || cmd.equals("-h")) {
            out.print(HELP);
            return 0;
        }
        if (cmd.equals("--version")) {
            String v = Main.class.getPackage() == null ? null : Main.class.getPackage().getImplementationVersion();
            out.println("jython-ls " + (v != null ? v : "(development build)"));
            return 0;
        }
        List<String> queries = Arrays.asList("complete", "hover", "signature", "definition", "references", "rename", "tokens");
        if (!cmd.equals("lint") && !queries.contains(cmd)) return usage(err, "unknown command '" + cmd + "'");

        LintOptions options = new LintOptions();
        List<File> classpath = new ArrayList<File>();
        File jythonHome = null;
        List<File> docPaths = new ArrayList<File>();
        List<String> files = new ArrayList<String>();
        for (int i = 1; i < args.length; i++) {
            String a = args[i];
            if (a.equals("--no-hints")) {
                options.unusedHints = false;
            } else if (a.equals("--globals")) {
                if (++i == args.length) return usage(err, "--globals needs a value, e.g. --globals context,service");
                for (String g : args[i].split(",")) {
                    if (!g.trim().isEmpty()) options.globals.add(g.trim());
                }
            } else if (a.equals("--classpath")) {
                if (++i == args.length) return usage(err, "--classpath needs a value, e.g. --classpath lib" + File.pathSeparator + "app.jar");
                for (String p : args[i].split(java.util.regex.Pattern.quote(File.pathSeparator))) addClasspath(classpath, p.trim());
            } else if (a.equals("--docpath")) {
                if (++i == args.length) return usage(err, "--docpath needs a value, e.g. --docpath docs" + File.pathSeparator + "lib-sources.jar");
                for (String p : args[i].split(java.util.regex.Pattern.quote(File.pathSeparator))) {
                    if (!p.trim().isEmpty()) docPaths.add(new File(p.trim()));
                }
            } else if (a.equals("--jython-home")) {
                if (++i == args.length) return usage(err, "--jython-home needs a path");
                jythonHome = new File(args[i]);
            } else if (a.startsWith("-")) {
                return usage(err, "unknown option '" + a + "'");
            } else {
                files.add(a);
            }
        }
        boolean query = queries.contains(cmd);
        int line = 0, col = 0;
        String newName = null;
        if (query && !cmd.equals("tokens")) {
            boolean rename = cmd.equals("rename");
            if (files.size() != (rename ? 3 : 2)) {
                return usage(err, cmd + " needs <file.py> <line>:<col>" + (rename ? " <newName>" : ""));
            }
            if (rename) newName = files.remove(2);
            String pos = files.remove(1);
            java.util.regex.Matcher m = java.util.regex.Pattern.compile("(\\d+):(\\d+)").matcher(pos);
            if (!m.matches() || Integer.parseInt(m.group(1)) < 1 || Integer.parseInt(m.group(2)) < 1) {
                return usage(err, "position must be <line>:<col>, both starting at 1, got '" + pos + "'");
            }
            line = Integer.parseInt(m.group(1)) - 1;
            col = Integer.parseInt(m.group(2)) - 1;
        }
        if (files.isEmpty()) return usage(err, "no file given");

        boolean custom = !classpath.isEmpty() || jythonHome != null || !docPaths.isEmpty();
        Engine engine = custom || query ? Linter.newEngine(classpath, jythonHome, docPaths) : null;
        Charset utf8 = Charset.forName("UTF-8");
        int exit = 0;
        for (String path : files) {
            String text;
            try {
                text = new String(Files.readAllBytes(Paths.get(path)), utf8);
            } catch (IOException | RuntimeException e) {
                err.println("jython-ls: cannot read " + path + ": " + e.getMessage());
                exit = 2;
                continue;
            }
            if (query) {
                if (!query(cmd, engine.analyse(path, text, Linter.context(options.globals)), line, col, newName, out, err)) exit = 1;
                continue;
            }
            List<Diagnostic> found = engine == null ? Linter.lint(path, text, options) : Linter.lint(engine, path, text, options);
            for (Diagnostic d : found) {
                out.println(path + ":" + (d.range.startLine + 1) + ":" + (d.range.startCol + 1) + ": "
                        + d.severity.name().toLowerCase(Locale.ROOT) + " [" + d.code + "] " + d.message);
                if (d.severity == Severity.ERROR && exit == 0) exit = 1;
            }
        }
        return exit;
    }

    /** False when the command failed (a rename that was refused). */
    private static boolean query(String cmd, Analysis a, int line, int col, String newName, PrintStream out, PrintStream err) {
        if (cmd.equals("complete")) {
            for (CompletionItem i : a.completion(line, col)) {
                out.println(i.label + "\t" + i.kind.name().toLowerCase(Locale.ROOT) + "\t" + (i.detail == null ? "" : i.detail));
            }
        } else if (cmd.equals("definition")) {
            for (Location l : a.definition(line, col)) {
                out.println(l.uri + ":" + (l.range.startLine + 1) + ":" + (l.range.startCol + 1));
                if (l.uri.startsWith("jythonls:")) {
                    String doc = a.engine().virtualDocument(l.uri);
                    String[] ls = doc == null ? new String[0] : doc.split("\n", -1);
                    for (int i = 0; i < Math.min(5, ls.length); i++) out.println("    " + ls[i]);
                }
            }
        } else if (cmd.equals("tokens")) {
            for (String t : SemanticTokens.decode(a.semanticTokens())) out.println(t);
        } else if (cmd.equals("references")) {
            for (Location l : a.references(line, col, true)) {
                out.println(l.uri + ":" + (l.range.startLine + 1) + ":" + (l.range.startCol + 1));
            }
        } else if (cmd.equals("rename")) {
            RenameResult r = a.rename(line, col, newName);
            if (r.error != null) {
                err.println("jython-ls: " + r.error);
                return false;
            }
            out.print(Rename.apply(a.parsed().text, r.edits));
        } else if (cmd.equals("hover")) {
            Hover h = a.hover(line, col);
            if (h != null) out.println(h.markdown);
        } else {
            SignatureHelp h = a.signatureHelp(line, col);
            if (h == null) return true;
            for (int i = 0; i < h.signatures.size(); i++) {
                out.println((i == h.activeSignature ? "> " : "  ") + h.signatures.get(i).label);
            }
        }
        return true;
    }

    /** A jar or class folder; a folder also adds its jars (not recursive). */
    private static void addClasspath(List<File> out, String path) {
        if (path.isEmpty()) return;
        File f = new File(path);
        if (f.isDirectory()) {
            File[] jars = f.listFiles();
            if (jars != null) {
                Arrays.sort(jars);
                for (File j : jars) {
                    String n = j.getName().toLowerCase(Locale.ROOT);
                    if (j.isFile() && n.endsWith(".jar") && !n.endsWith("-sources.jar")) out.add(j);
                }
            }
        }
        out.add(f);
    }

    private static int usage(PrintStream err, String problem) {
        err.println("jython-ls: " + problem);
        err.println("Try 'jython-ls --help'.");
        return 2;
    }
}
