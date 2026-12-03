package jythonls.core.features;

import jythonls.core.Range;

/** Markdown for the symbol under the cursor. */
public final class Hover {
    public final String markdown;
    public final Range range;

    public Hover(String markdown, Range range) {
        this.markdown = markdown;
        this.range = range;
    }
}
