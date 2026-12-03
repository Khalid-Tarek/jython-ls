package jythonls.server;

import java.util.ArrayList;
import java.util.List;
import org.eclipse.lsp4j.*;
import org.eclipse.lsp4j.jsonrpc.messages.Either;
import jythonls.core.Range;
import jythonls.core.Diagnostic;
import jythonls.core.features.CompletionItem;
import jythonls.core.features.Location;

final class Convert {
    private Convert() {}
    static org.eclipse.lsp4j.Range range(Range r) { return new org.eclipse.lsp4j.Range(new Position(r.startLine,r.startCol),new Position(r.endLine,r.endCol)); }
    static List<org.eclipse.lsp4j.Diagnostic> diagnostics(List<Diagnostic> ds,boolean hints) {
        List<org.eclipse.lsp4j.Diagnostic> out=new ArrayList<>();
        for(Diagnostic d:ds){ if(!hints&&d.severity!=jythonls.core.Severity.ERROR&&d.severity!=jythonls.core.Severity.WARNING)continue; org.eclipse.lsp4j.Diagnostic x=new org.eclipse.lsp4j.Diagnostic(range(d.range),d.message); x.setCode(Either.forLeft(d.code)); x.setSeverity(d.severity==jythonls.core.Severity.ERROR?DiagnosticSeverity.Error:d.severity==jythonls.core.Severity.WARNING?DiagnosticSeverity.Warning:DiagnosticSeverity.Hint); if(x.getSeverity()==DiagnosticSeverity.Hint)x.setTags(java.util.Collections.singletonList(DiagnosticTag.Unnecessary)); out.add(x); }
        return out;
    }
    static List<org.eclipse.lsp4j.CompletionItem> completions(List<CompletionItem> cs) {
        List<org.eclipse.lsp4j.CompletionItem> out=new ArrayList<>();
        for(CompletionItem c:cs){ org.eclipse.lsp4j.CompletionItem x=new org.eclipse.lsp4j.CompletionItem(c.label); x.setDetail(c.detail); x.setInsertText(c.insertText); x.setSortText(c.sortText); x.setKind(kind(c.kind)); if(c.documentation!=null)x.setDocumentation(Either.forLeft(c.documentation)); if(c.replace!=null)x.setTextEdit(Either.forLeft(new TextEdit(range(c.replace),c.insertText==null?c.label:c.insertText))); out.add(x); }
        return out;
    }
    private static CompletionItemKind kind(jythonls.core.features.CompletionKind k){ if(k==null)return CompletionItemKind.Text; switch(k){case CLASS:return CompletionItemKind.Class;case INTERFACE:return CompletionItemKind.Interface;case METHOD:return CompletionItemKind.Method;case FUNCTION:return CompletionItemKind.Function;case PROPERTY:return CompletionItemKind.Property;case FIELD:return CompletionItemKind.Field;case MODULE:return CompletionItemKind.Module;case PACKAGE:return CompletionItemKind.Module;case VARIABLE:return CompletionItemKind.Variable;case CONSTANT:return CompletionItemKind.Constant;case KEYWORD:return CompletionItemKind.Keyword;case SNIPPET:return CompletionItemKind.Snippet;default:return CompletionItemKind.Text;} }
    static List<org.eclipse.lsp4j.Location> locations(List<Location> ls){List<org.eclipse.lsp4j.Location> out=new ArrayList<>(); for(Location l:ls)out.add(new org.eclipse.lsp4j.Location(l.uri,range(l.range))); return out;}
}
