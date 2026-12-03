package jythonls.core.features;

import java.util.ArrayList;
import java.util.List;

/** The overloads of the call under the cursor and which one and which parameter are active. */
public final class SignatureHelp {
    public final List<Sig> signatures = new ArrayList<Sig>();
    public int activeSignature;
    public int activeParameter;

    public static final class Sig {
        /** {@code set(String key, String value)}; type-only when names are unknown. */
        public String label;
        /** Markdown, or null. */
        public String doc;
        /** Each parameter as it appears in {@link #label}. */
        public List<String> params = new ArrayList<String>();

        @Override
        public String toString() { return label; }
    }
}
