package jythonls.core.features;

import jythonls.core.Range;

/** One completion proposal. Fields beyond label and kind are optional. */
public final class CompletionItem {
    public String label;
    public CompletionKind kind;
    /** Type or signature. */
    public String detail;
    /** Markdown, may be null. */
    public String documentation;
    /** Null means the label. */
    public String insertText;
    /** True when {@link #insertText} uses LSP snippet syntax. */
    public boolean snippet;
    public String sortText;
    /** The range this item replaces: the identifier prefix at the cursor. */
    public Range replace;

    public CompletionItem(String label, CompletionKind kind) {
        this.label = label;
        this.kind = kind;
    }

    @Override
    public String toString() { return label; }
}
