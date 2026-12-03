package jythonls.server;

import java.io.File;
import java.util.concurrent.*;
import org.eclipse.lsp4j.*;
import org.eclipse.lsp4j.services.*;

public final class JythonLanguageServer implements LanguageServer, LanguageClientAware {
    private final ExecutorService workers=Executors.newFixedThreadPool(Math.max(2,Runtime.getRuntime().availableProcessors()),daemon());
    final ScheduledExecutorService scheduler=Executors.newScheduledThreadPool(1,daemon());
    private static ThreadFactory daemon(){return r->{Thread t=new Thread(r,"jython-ls-worker");t.setDaemon(true);return t;};}
    private volatile LanguageClient client;
    /** Test hook: runs before every request body; an exception becomes an empty result. */
    volatile Runnable fault;
    /** Called on the LSP exit notification (Main sets it to System.exit). */
    volatile java.util.function.IntConsumer exitHandler=c->{};
    private volatile boolean shutDown;
    volatile ServerConfig config;
    volatile jythonls.core.Engine engine;
    final Documents documents=new Documents();
    final VirtualFiles virtualFiles;
    public JythonLanguageServer(){this(cacheDirectory());}
    JythonLanguageServer(File virtualRoot){virtualFiles=new VirtualFiles(virtualRoot);}
    private final JythonTextDocumentService text=new JythonTextDocumentService(this);
    private final JythonWorkspaceService workspace=new JythonWorkspaceService(this);
    private static File cacheDirectory(){String local=System.getenv("LOCALAPPDATA"),xdg=System.getenv("XDG_CACHE_HOME");File base=local!=null?new File(local):xdg!=null&&!xdg.isEmpty()?new File(xdg):new File(System.getProperty("user.home"),".cache");return new File(base,"jython-ls/virtual");}
    public void connect(LanguageClient client){this.client=client;}
    LanguageClient client(){return client;}
    ExecutorService workers(){return workers;}
    @Override public CompletableFuture<InitializeResult> initialize(InitializeParams params){
        File root=null; if(params.getRootUri()!=null)try{root=new File(java.net.URI.create(params.getRootUri()));}catch(Exception ignored){} if(root==null&&params.getRootPath()!=null)root=new File(params.getRootPath());
        config=ServerConfig.load(root,params.getInitializationOptions()==null?null:com.google.gson.JsonParser.parseString(com.google.gson.GsonBuilder.class.cast(new com.google.gson.GsonBuilder()).create().toJson(params.getInitializationOptions())));
        rebuildEngine();
        ServerCapabilities c=new ServerCapabilities(); c.setTextDocumentSync(TextDocumentSyncKind.Full);
        c.setCompletionProvider(new CompletionOptions(false,java.util.Arrays.asList(".","\"","'")));
        c.setSignatureHelpProvider(new SignatureHelpOptions(java.util.Arrays.asList("(",",")));
        c.setHoverProvider(true); c.setDefinitionProvider(true); c.setReferencesProvider(true); c.setDocumentHighlightProvider(true);
        RenameOptions rename=new RenameOptions();rename.setPrepareProvider(true);c.setRenameProvider(rename);
        c.setSemanticTokensProvider(new SemanticTokensWithRegistrationOptions(new SemanticTokensLegend(jythonls.core.features.SemanticTokens.TOKEN_TYPES,jythonls.core.features.SemanticTokens.TOKEN_MODIFIERS),true));
        c.setInlayHintProvider(true);
        return CompletableFuture.completedFuture(new InitializeResult(c));
    }
    void rebuildEngine(){engine=new jythonls.core.Engine(config.toEngineConfig());for(String p:config.problems)log(MessageType.Warning,p);config.problems.clear();}
    void log(MessageType type,String message){if(client!=null)client.logMessage(new MessageParams(type,message));}
    void scheduleDiagnostics(String uri){text.scheduleDiagnostics(uri);}
    @Override public CompletableFuture<Object> shutdown(){shutDown=true;workers.shutdown();scheduler.shutdown();return CompletableFuture.completedFuture(null);}
    @Override public void exit(){workers.shutdownNow();scheduler.shutdownNow();exitHandler.accept(shutDown?0:1);}
    @Override public TextDocumentService getTextDocumentService(){return text;}
    @Override public WorkspaceService getWorkspaceService(){return workspace;}
    @Override public void initialized(InitializedParams params) { }
}
