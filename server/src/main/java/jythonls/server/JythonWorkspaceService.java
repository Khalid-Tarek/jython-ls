package jythonls.server;

import org.eclipse.lsp4j.*;
import org.eclipse.lsp4j.services.WorkspaceService;

final class JythonWorkspaceService implements WorkspaceService {
    private final JythonLanguageServer server;
    JythonWorkspaceService(JythonLanguageServer server){this.server=server;}
    @Override public void didChangeConfiguration(DidChangeConfigurationParams params){
        try { server.config.merge(com.google.gson.JsonParser.parseString(new com.google.gson.Gson().toJson(params.getSettings())));server.rebuildEngine();for(String uri:server.documents.all().keySet())server.scheduleDiagnostics(uri); }
        catch(RuntimeException e){server.log(MessageType.Warning,"Could not apply configuration: "+e.getMessage());}
    }
    @Override public void didChangeWatchedFiles(DidChangeWatchedFilesParams params) { }
}
