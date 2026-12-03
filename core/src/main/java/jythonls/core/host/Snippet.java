package jythonls.core.host;

public final class Snippet {
    public final String label;
    public final String description;
    /** LSP snippet syntax, e.g. {@code ${1:x}}. */
    public final String body;

    public Snippet(String label, String description, String body) {
        this.label = label;
        this.description = description;
        this.body = body;
    }
}
