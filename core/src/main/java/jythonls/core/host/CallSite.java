package jythonls.core.host;

import java.util.List;
import jythonls.core.Range;
import jythonls.core.types.TypeRef;

/** A call expression as the host hook sees it. */
public final class CallSite {
    /** Source text of the receiver ({@code context} in {@code context.getString("x")}), empty for a plain call. */
    public final String receiverText;
    public final TypeRef receiverType;
    public final String method;
    public final List<TypeRef> argTypes;
    /** Literal string arguments, null where an argument is not a literal. */
    public final List<String> stringArgs;
    /** Argument the cursor is in, -1 if not applicable. */
    public final int argIndex;
    public final Range range;

    public CallSite(String receiverText, TypeRef receiverType, String method, List<TypeRef> argTypes,
                    List<String> stringArgs, int argIndex, Range range) {
        this.receiverText = receiverText;
        this.receiverType = receiverType;
        this.method = method;
        this.argTypes = argTypes;
        this.stringArgs = stringArgs;
        this.argIndex = argIndex;
        this.range = range;
    }
}
