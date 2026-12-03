package jythonls.core;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import jythonls.core.features.CompletionItem;
import jythonls.core.features.Definitions;
import jythonls.core.features.Location;
import jythonls.core.features.References;
import jythonls.core.features.Rename;
import jythonls.core.features.RenameResult;
import jythonls.core.features.SemanticTokens;
import jythonls.core.features.Completer;
import jythonls.core.features.Highlight;
import jythonls.core.features.Hover;
import jythonls.core.features.Hovers;
import jythonls.core.features.InlayHint;
import jythonls.core.features.InlayHints;
import jythonls.core.features.SignatureHelp;
import jythonls.core.features.Signatures;
import jythonls.core.host.DocumentContext;
import jythonls.core.infer.Evaluator;
import jythonls.core.lint.Linter;
import jythonls.core.model.Binder;
import jythonls.core.model.Scope;
import jythonls.core.parse.ParsedModule;
import jythonls.core.parse.Parser;
import jythonls.core.types.TypeRef;
import org.python.antlr.ast.FunctionDef;

/** Everything known about one version of one document. Parsed and bound eagerly, typed on first use. */
public final class Analysis {
    private final Engine engine;
    private final DocumentContext context;
    private final ParsedModule parsed;
    private final Scope moduleScope;
    private final Map<String, TypeRef> hostGlobals;
    private Evaluator evaluator; // types: call-site parameter types applied
    private Evaluator plain;     // no call-site types: what the diagnostics are based on
    private List<Diagnostic> diagnostics;

    Analysis(Engine engine, String uri, String text, DocumentContext context) {
        this.engine = engine;
        this.context = context;
        Map<String, TypeRef> globals;
        try {
            globals = engine.config().hook.globals(context);
        } catch (RuntimeException e) {
            globals = null; // host code must not break analysis
        }
        this.hostGlobals = globals == null ? Collections.<String, TypeRef>emptyMap() : new HashMap<String, TypeRef>(globals);
        this.parsed = Parser.parse(uri, text);
        this.moduleScope = Binder.bind(parsed, hostGlobals.keySet());
    }

    public ParsedModule parsed() { return parsed; }

    public Scope moduleScope() { return moduleScope; }

    public Engine engine() { return engine; }

    public DocumentContext context() { return context; }

    /** Syntax errors, undefined names, unused hints and the type-based rules. */
    public synchronized List<Diagnostic> diagnostics() {
        if (diagnostics == null) diagnostics = Collections.unmodifiableList(Linter.lint(this));
        return diagnostics;
    }

    /** Only the diagnostics that need types (flow, Java attribute, overload and import rules). */
    public List<Diagnostic> inferenceDiagnostics() {
        evaluator();
        return new ArrayList<Diagnostic>(plain.diagnostics());
    }

    /** Type of the expression that ends at the cursor. */
    public TypeRef typeAt(int line, int col) { return evaluator().typeAt(line, col); }

    public TypeRef typeOfName(String name, int line, int col) { return evaluator().typeOfName(name, line, col); }

    /** Members bound in the body of a module-level Python class. */
    public Map<String, TypeRef> classMembers(String className) { return evaluator().userClassMembers(className); }

    /** Completion proposals at a 0-based position; works on half-typed text. */
    public List<CompletionItem> completion(int line, int col) { return Completer.complete(this, line, col); }

    /** Overloads of the call around the cursor, or null. */
    public SignatureHelp signatureHelp(int line, int col) { return Signatures.help(this, line, col); }

    /** Markdown for the symbol at the position, or null. */
    public Hover hover(int line, int col) { return Hovers.hover(this, line, col); }

    /** Parameter-name hints for literal arguments that start inside the range. */
    public List<InlayHint> inlayHints(Range range) { return InlayHints.hints(this, range); }

    /** Where the symbol at the position is defined: this file or a {@code jythonls:} virtual document; empty when unknown. */
    public List<Location> definition(int line, int col) { return Definitions.find(this, line, col); }

    /** Occurrences of the symbol at the position in this document (a Java member only counts in this file). */
    public List<Location> references(int line, int col, boolean includeDeclaration) {
        return References.find(this, line, col, includeDeclaration);
    }

    /** Same occurrences as {@link #references}, tagged read or write. */
    public List<Highlight> documentHighlight(int line, int col) { return References.highlight(this, line, col); }

    /** The identifier range when the symbol there can be renamed, else null. */
    public Range prepareRename(int line, int col) { return Rename.prepare(this, line, col); }

    /** Edits for renaming the symbol at the position, or an error message. Never throws. */
    public RenameResult rename(int line, int col, String newName) { return Rename.rename(this, line, col, newName); }

    /** LSP semantic tokens, relative encoding (5 ints per token); see {@link SemanticTokens#TOKEN_TYPES}. */
    public int[] semanticTokens() { return SemanticTokens.compute(this); }

    /**
     * Types come from a run that knows the parameter types implied by this file's own calls (a function may be
     * called from elsewhere too, so those types feed completion and hover but never a diagnostic).
     * ponytail: up to 3 extra runs, only when a call changes what a parameter is taken to be; chains of calls
     * longer than that stay unknown past the third function.
     */
    private synchronized Evaluator evaluator() {
        if (evaluator == null) {
            Evaluator e = run(null);
            plain = e;
            Map<FunctionDef, Map<String, TypeRef>> h = e.hints();
            for (int i = 0; i < 3 && !h.isEmpty(); i++) {
                e = run(h);
                Map<FunctionDef, Map<String, TypeRef>> next = e.hints();
                if (next.equals(h)) break;
                h = next;
            }
            evaluator = e;
        }
        return evaluator;
    }

    private Evaluator run(Map<FunctionDef, Map<String, TypeRef>> hints) {
        Evaluator e = new Evaluator(parsed, moduleScope, engine::classes, engine::modules,
                engine.config().hook, context, hostGlobals);
        if (hints != null) e.applyHints(hints);
        e.run();
        return e;
    }
}
