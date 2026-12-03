package jythonls.core.host;

import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

/** Host-defined facts about the document being edited (for example the kind of script). Immutable. */
public final class DocumentContext {
    public static final DocumentContext EMPTY = new DocumentContext(Collections.<String, String>emptyMap());

    private final Map<String, String> values;

    public DocumentContext(Map<String, String> values) {
        this.values = Collections.unmodifiableMap(new HashMap<String, String>(values));
    }

    public Map<String, String> values() { return values; }

    public String get(String key) { return values.get(key); }

    @Override
    public boolean equals(Object o) {
        return o instanceof DocumentContext && values.equals(((DocumentContext) o).values);
    }

    @Override
    public int hashCode() { return values.hashCode(); }
}
