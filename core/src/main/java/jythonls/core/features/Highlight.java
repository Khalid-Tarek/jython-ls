package jythonls.core.features;

import jythonls.core.Range;

/** One occurrence of the symbol under the cursor; {@code write} when it binds or assigns. */
public final class Highlight {
    public final Range range;
    public final boolean write;
    /** True for the binding itself (a {@code def}, a parameter, an import name, a {@code global} statement). */
    final boolean declaration;

    Highlight(Range range, boolean write, boolean declaration) {
        this.range = range;
        this.write = write;
        this.declaration = declaration;
    }

    @Override
    public String toString() { return range + (write ? " write" : " read"); }
}
