package jythonls.core.host;

import java.util.List;
import java.util.Map;
import jythonls.core.Analysis;
import jythonls.core.features.CompletionItem;
import jythonls.core.java.JavaMember;
import jythonls.core.types.TypeRef;

/** What an embedding application tells the core about its scripts. Extend {@link HostHookAdapter}. */
public interface HostHook {
    HostHook NONE = new HostHookAdapter() {};

    /** Names the host injects into scripts, with their types. */
    Map<String, TypeRef> globals(DocumentContext ctx);

    /** Refines the type of a call; null means use the default. */
    TypeRef returnType(CallSite call, DocumentContext ctx);

    /** Proposals inside the quotes of a string argument. */
    List<CompletionItem> stringArgument(CallSite call, String prefix, DocumentContext ctx);

    List<Snippet> snippets(DocumentContext ctx, Analysis a);

    /** Documentation for a Java member; null for none. */
    String docs(JavaMember member);
}
