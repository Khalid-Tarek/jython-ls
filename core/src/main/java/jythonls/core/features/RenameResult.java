package jythonls.core.features;

import java.util.Collections;
import java.util.List;

/** Either {@code error} (a message for the user, edits empty) or the edits, sorted and non-overlapping. */
public final class RenameResult {
    public final String error;
    public final List<TextEdit> edits;

    RenameResult(String error, List<TextEdit> edits) {
        this.error = error;
        this.edits = edits;
    }

    static RenameResult error(String message) {
        return new RenameResult(message, Collections.<TextEdit>emptyList());
    }
}
