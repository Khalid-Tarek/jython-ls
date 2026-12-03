package jythonls.core.host;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import jythonls.core.Analysis;
import jythonls.core.features.CompletionItem;
import jythonls.core.java.JavaMember;
import jythonls.core.types.TypeRef;

/** Does nothing everywhere; hosts override what they need. */
public abstract class HostHookAdapter implements HostHook {
    @Override
    public Map<String, TypeRef> globals(DocumentContext ctx) { return Collections.emptyMap(); }

    @Override
    public TypeRef returnType(CallSite call, DocumentContext ctx) { return null; }

    @Override
    public List<CompletionItem> stringArgument(CallSite call, String prefix, DocumentContext ctx) {
        return Collections.emptyList();
    }

    @Override
    public List<Snippet> snippets(DocumentContext ctx, Analysis a) { return Collections.emptyList(); }

    @Override
    public String docs(JavaMember member) { return null; }
}
