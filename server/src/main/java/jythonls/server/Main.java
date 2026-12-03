package jythonls.server;

import org.eclipse.lsp4j.jsonrpc.Launcher;
import org.eclipse.lsp4j.services.LanguageClient;

public final class Main {
    private Main() {}
    public static void main(String[] args) throws Exception {
        JythonLanguageServer server=new JythonLanguageServer();
        Launcher<LanguageClient> launcher=Launcher.createLauncher(server,LanguageClient.class,System.in,System.out);
        server.connect(launcher.getRemoteProxy());
        server.exitHandler=System::exit;
        launcher.startListening().get();
        System.exit(0);
    }
}
