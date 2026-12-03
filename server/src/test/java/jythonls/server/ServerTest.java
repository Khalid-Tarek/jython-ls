package jythonls.server;

import static org.junit.jupiter.api.Assertions.*;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.io.File;
import java.io.PipedInputStream;
import java.io.PipedOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.BooleanSupplier;
import java.util.stream.Collectors;
import org.eclipse.lsp4j.*;
import org.eclipse.lsp4j.jsonrpc.Launcher;
import org.eclipse.lsp4j.jsonrpc.ResponseErrorException;
import org.eclipse.lsp4j.services.LanguageClient;
import org.eclipse.lsp4j.services.LanguageServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** In-process client and server over piped streams, so the real JSON-RPC layer is exercised. */
class ServerTest {
    static final String TESTLIB = new File(System.getProperty("testlib.jar")).getAbsolutePath();

    private final List<PublishDiagnosticsParams> published = new CopyOnWriteArrayList<>();
    private final List<MessageParams> logs = new CopyOnWriteArrayList<>();
    private JythonLanguageServer impl;
    private LanguageServer remote;
    private File cache;
    private File root;

    final class Client implements LanguageClient {
        public void publishDiagnostics(PublishDiagnosticsParams p) { published.add(p); }
        public void showMessage(MessageParams p) { }
        public CompletableFuture<MessageActionItem> showMessageRequest(ShowMessageRequestParams p) { return CompletableFuture.completedFuture(null); }
        public void logMessage(MessageParams p) { logs.add(p); }
        public void telemetryEvent(Object p) { }
    }

    @AfterEach void stop() { if (impl != null) { impl.shutdown(); impl.exit(); } }

    private InitializeResult start(JsonObject options) throws Exception {
        cache = Files.createTempDirectory("jls-cache").toFile();
        if (root == null) root = Files.createTempDirectory("jls-root").toFile();
        impl = new JythonLanguageServer(cache);
        PipedOutputStream c2s = new PipedOutputStream(), s2c = new PipedOutputStream();
        Launcher<LanguageClient> serverSide = Launcher.createLauncher(impl, LanguageClient.class, new PipedInputStream(c2s, 1 << 16), s2c);
        impl.connect(serverSide.getRemoteProxy());
        serverSide.startListening();
        Launcher<LanguageServer> clientSide = Launcher.createLauncher(new Client(), LanguageServer.class, new PipedInputStream(s2c, 1 << 16), c2s);
        clientSide.startListening();
        remote = clientSide.getRemoteProxy();
        InitializeParams p = new InitializeParams();
        p.setRootUri(root.toURI().toString());
        p.setInitializationOptions(options);
        InitializeResult r = remote.initialize(p).get(20, TimeUnit.SECONDS);
        remote.initialized(new InitializedParams());
        return r;
    }

    private InitializeResult start() throws Exception { return start(new JsonObject()); }

    private static JsonObject options(String globalsJson) {
        JsonObject o = new JsonObject();
        JsonArray cp = new JsonArray();
        cp.add(TESTLIB);
        o.add("classpath", cp);
        if (globalsJson != null) o.add("globals", com.google.gson.JsonParser.parseString(globalsJson));
        return o;
    }

    private void open(String uri, int version, String text) {
        remote.getTextDocumentService().didOpen(new DidOpenTextDocumentParams(new TextDocumentItem(uri, "python", version, text)));
    }

    private static TextDocumentIdentifier id(String uri) { return new TextDocumentIdentifier(uri); }

    private List<String> complete(String uri, int line, int col) throws Exception {
        return remote.getTextDocumentService().completion(new CompletionParams(id(uri), new Position(line, col))).get(20, TimeUnit.SECONDS)
                .getLeft().stream().map(CompletionItem::getLabel).collect(Collectors.toList());
    }

    private static void await(BooleanSupplier c, String what) throws Exception {
        for (int i = 0; i < 100 && !c.getAsBoolean(); i++) Thread.sleep(50);
        assertTrue(c.getAsBoolean(), "timed out waiting for " + what);
    }

    private static boolean hasCode(PublishDiagnosticsParams p, String code) {
        return p.getDiagnostics().stream().anyMatch(d -> d.getCode() != null && code.equals(d.getCode().getLeft()));
    }

    private boolean warned(String fragment) {
        return logs.stream().anyMatch(m -> m.getType() == MessageType.Warning && m.getMessage().contains(fragment));
    }

    @Test void initializeAdvertisesCapabilities() throws Exception {
        ServerCapabilities c = start().getCapabilities();
        assertEquals(TextDocumentSyncKind.Full, c.getTextDocumentSync().getLeft());
        assertEquals(Arrays.asList(".", "\"", "'"), c.getCompletionProvider().getTriggerCharacters());
        assertFalse(c.getCompletionProvider().getResolveProvider());
        assertEquals(Arrays.asList("(", ","), c.getSignatureHelpProvider().getTriggerCharacters());
        assertTrue(c.getHoverProvider().getLeft());
        assertTrue(c.getDefinitionProvider().getLeft());
        assertTrue(c.getReferencesProvider().getLeft());
        assertTrue(c.getDocumentHighlightProvider().getLeft());
        assertTrue(c.getRenameProvider().getRight().getPrepareProvider());
        assertTrue(c.getInlayHintProvider().getLeft());
        assertTrue(c.getSemanticTokensProvider().getFull().getLeft());
    }

    @Test void semanticTokensLegendMatches() throws Exception {
        SemanticTokensLegend legend = start().getCapabilities().getSemanticTokensProvider().getLegend();
        assertEquals(Arrays.asList(jythonls.core.features.SemanticTokens.TOKEN_TYPES.toArray()), Arrays.asList(legend.getTokenTypes().toArray()));
        assertEquals(Arrays.asList(jythonls.core.features.SemanticTokens.TOKEN_MODIFIERS.toArray()), Arrays.asList(legend.getTokenModifiers().toArray()));
        open("file:///t.py", 1, "import os\nx = os.getcwd()\n");
        List<Integer> data = remote.getTextDocumentService().semanticTokensFull(new SemanticTokensParams(id("file:///t.py"))).get(20, TimeUnit.SECONDS).getData();
        assertFalse(data.isEmpty());
        assertEquals(0, data.size() % 5);
    }

    @Test void didOpenPublishesDiagnostics() throws Exception {
        start();
        open("file:///t.py", 1, "print x");
        await(() -> published.stream().anyMatch(p -> hasCode(p, "undefined-name")), "undefined-name diagnostic");
        PublishDiagnosticsParams p = published.get(0);
        assertEquals("file:///t.py", p.getUri());
        assertEquals(1, p.getVersion());
        assertEquals(1, p.getDiagnostics().stream().filter(d -> "undefined-name".equals(d.getCode().getLeft())).count());
    }

    @Test void completionAfterImport() throws Exception {
        start();
        String text = "from java.util import Arr";
        open("file:///t.py", 1, text);
        assertTrue(complete("file:///t.py", 0, text.length()).contains("ArrayList"));
    }

    @Test void hoverAndSignature() throws Exception {
        start();
        String text = "from java.util import ArrayList\nx = ArrayList()\nx.add(";
        open("file:///t.py", 1, text);
        Hover h = remote.getTextDocumentService().hover(new HoverParams(id("file:///t.py"), new Position(1, 6))).get(20, TimeUnit.SECONDS);
        assertNotNull(h);
        assertTrue(h.getContents().getRight().getValue().contains("ArrayList"), h.getContents().getRight().getValue());
        SignatureHelp s = remote.getTextDocumentService().signatureHelp(new SignatureHelpParams(id("file:///t.py"), new Position(2, 6))).get(20, TimeUnit.SECONDS);
        assertNotNull(s);
        assertFalse(s.getSignatures().isEmpty());
        assertTrue(s.getSignatures().get(0).getLabel().contains("add"), s.getSignatures().get(0).getLabel());
    }

    @Test void typedGlobalsFromInitOptions() throws Exception {
        start(options("{\"acct\":\"testlib.Account\"}"));
        open("file:///t.py", 1, "acct.");
        assertTrue(complete("file:///t.py", 0, 5).contains("getName"));
    }

    @Test void rapidEditsLastVersionWins() throws Exception {
        start();
        open("file:///t.py", 1, "print y");
        for (int v = 2; v <= 21; v++) {
            remote.getTextDocumentService().didChange(new DidChangeTextDocumentParams(new VersionedTextDocumentIdentifier("file:///t.py", v),
                    Collections.singletonList(new TextDocumentContentChangeEvent(v < 21 ? "print z" + v : "from java.util import Arr"))));
        }
        assertTrue(complete("file:///t.py", 0, 25).contains("ArrayList"));
        await(() -> !published.isEmpty(), "diagnostics");
        Thread.sleep(800);
        assertEquals(1, published.size(), published.toString());
        assertEquals(21, published.get(0).getVersion());
        assertTrue(published.get(0).getDiagnostics().stream().noneMatch(d -> "undefined-name".equals(d.getCode().getLeft())));
        assertTrue(logs.stream().noneMatch(m -> m.getType() == MessageType.Error), logs.toString());
    }

    @Test void badConfigStillStarts() throws Exception {
        root = Files.createTempDirectory("jls-bad").toFile();
        Files.write(new File(root, ".jython-ls.json").toPath(), "{ not json".getBytes(StandardCharsets.UTF_8));
        JsonObject o = new JsonObject();
        JsonArray cp = new JsonArray();
        cp.add("does-not-exist.jar");
        o.add("classpath", cp);
        o.addProperty("jythonHome", new File(root, "no-jython").getAbsolutePath());
        start(o);
        assertTrue(warned(".jython-ls.json"), logs.toString());
        assertTrue(warned("does-not-exist.jar"), logs.toString());
        assertTrue(warned("jythonHome"), logs.toString());
        String text = "from java.util import Arr";
        open("file:///t.py", 1, text);
        assertTrue(complete("file:///t.py", 0, text.length()).contains("ArrayList"));
    }

    @Test void configChangeRebuildsEngine() throws Exception {
        start();
        open("file:///t.py", 1, "print acct");
        await(() -> published.stream().anyMatch(p -> hasCode(p, "undefined-name")), "undefined-name before");
        published.clear();
        JsonObject settings = new JsonObject();
        JsonObject section = new JsonObject();
        JsonArray globals = new JsonArray();
        globals.add("acct");
        section.add("globals", globals);
        settings.add("jythonls", section);
        remote.getWorkspaceService().didChangeConfiguration(new DidChangeConfigurationParams(settings));
        await(() -> !published.isEmpty(), "re-published diagnostics");
        assertFalse(hasCode(published.get(published.size() - 1), "undefined-name"));
    }

    @Test void docPathsSupplyJavadocToHover() throws Exception {
        root = Files.createTempDirectory("jls-docs").toFile();
        File page = new File(root, "docs/testlib/Account.html");
        page.getParentFile().mkdirs();
        Files.write(page.toPath(), ("<html><body><a name=\"set-java.lang.String-java.lang.String-long-\"></a>"
                + "<div class=\"block\">Sets a value with flags.</div></body></html>").getBytes(StandardCharsets.UTF_8));
        JsonObject o = options(null);
        JsonArray dp = new JsonArray();
        dp.add("docs");
        dp.add("no-such-docs.zip");
        o.add("docPaths", dp);
        start(o);
        String text = "from testlib import Account\na = Account()\na.set(\"k\", \"v\", 1)\n";
        open("file:///t.py", 1, text);
        String md = remote.getTextDocumentService().hover(new HoverParams(id("file:///t.py"), new Position(2, 3)))
                .get(20, TimeUnit.SECONDS).getContents().getRight().getValue();
        assertTrue(md.contains("Sets a value with flags."), md);
        assertTrue(warned("no-such-docs.zip"), logs.toString()); // a bad entry is reported and skipped
    }

    @Test void hintsFalseSuppressesHints() throws Exception {
        JsonObject o = new JsonObject();
        o.addProperty("hints", false);
        start(o);
        open("file:///t.py", 1, "import os\n");
        await(() -> !published.isEmpty(), "diagnostics");
        assertTrue(published.get(0).getDiagnostics().isEmpty(), published.get(0).getDiagnostics().toString());
    }

    @Test void exceptionsBecomeEmptyResults() throws Exception {
        start();
        open("file:///t.py", 1, "import os\nos.");
        impl.fault = () -> { throw new IllegalStateException("boom"); };
        assertTrue(complete("file:///t.py", 2, 2).isEmpty());
        assertTrue(logs.stream().anyMatch(m -> m.getType() == MessageType.Error && m.getMessage().contains("boom")), logs.toString());
        impl.fault = null;
        assertFalse(complete("file:///t.py", 2, 2).isEmpty());
    }

    @Test void windowsUriFormsShareDocument() throws Exception {
        start();
        open("file:///c%3A/Users/khali/script.py", 1, "from java.util import Arr");
        assertTrue(complete("file:///C:/Users/khali/script.py", 0, 25).contains("ArrayList"));
        Documents docs = new Documents();
        Documents.Doc a = docs.put("file:///c%3A/Users/khali/script.py", 1, "x=1");
        assertSame(a, docs.get("file:///C:/Users/khali/script.py"));
    }

    @Test void definitionOfJavaMemberIsReadOnlyFile() throws Exception {
        start();
        open("file:///t.py", 1, "from java.util import ArrayList\na = ArrayList()\na.add(1)\n");
        List<? extends Location> locs = remote.getTextDocumentService().definition(new DefinitionParams(id("file:///t.py"), new Position(2, 3)))
                .get(20, TimeUnit.SECONDS).getLeft();
        assertEquals(1, locs.size());
        Location l = locs.get(0);
        assertTrue(l.getUri().startsWith("file:"), l.getUri());
        File f = new File(java.net.URI.create(l.getUri()));
        assertTrue(f.isFile());
        assertTrue(f.getCanonicalPath().startsWith(cache.getCanonicalPath()), f.getPath());
        assertFalse(f.canWrite());
        String line = Files.readAllLines(f.toPath()).get(l.getRange().getStart().getLine());
        assertTrue(line.contains("add"), line);

        // the materialised file itself answers requests, but cannot be renamed
        String vuri = l.getUri();
        open(vuri, 1, new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8));
        ExecutionException e = assertThrows(ExecutionException.class, () -> remote.getTextDocumentService()
                .rename(new RenameParams(id(vuri), l.getRange().getStart(), "other")).get(20, TimeUnit.SECONDS));
        assertTrue(e.getCause() instanceof ResponseErrorException, String.valueOf(e.getCause()));
    }

    @Test void stdlibDefinitionIsFileToo() throws Exception {
        JsonObject o = new JsonObject();
        o.addProperty("jythonHome", System.getProperty("jython.standalone"));
        start(o);
        open("file:///t.py", 1, "import json\njson.dumps(1)\n");
        List<? extends Location> locs = remote.getTextDocumentService().definition(new DefinitionParams(id("file:///t.py"), new Position(1, 6)))
                .get(20, TimeUnit.SECONDS).getLeft();
        assertFalse(locs.isEmpty());
        assertTrue(locs.get(0).getUri().startsWith("file:"), locs.get(0).getUri());
        assertTrue(locs.get(0).getUri().endsWith("__init__.py"), locs.get(0).getUri());
    }

    @Test void referencesAndRename() throws Exception {
        start();
        String uri = "file:///c%3A/proj/t.py";
        open(uri, 1, "x = 1\nprint x\nx = 2\n");
        ReferenceParams rp = new ReferenceParams(id(uri), new Position(1, 6), new ReferenceContext(true));
        assertEquals(3, remote.getTextDocumentService().references(rp).get(20, TimeUnit.SECONDS).size());
        WorkspaceEdit we = remote.getTextDocumentService().rename(new RenameParams(id(uri), new Position(1, 6), "y")).get(20, TimeUnit.SECONDS);
        assertEquals(1, we.getChanges().size());
        List<TextEdit> edits = we.getChanges().values().iterator().next();
        assertEquals(3, edits.size());
        assertTrue(edits.stream().allMatch(t -> "y".equals(t.getNewText())));
        assertEquals(Arrays.asList(0, 1, 2), edits.stream().map(t -> t.getRange().getStart().getLine()).sorted().collect(Collectors.toList()));
        assertNotNull(remote.getTextDocumentService().prepareRename(new PrepareRenameParams(id(uri), new Position(1, 6))).get(20, TimeUnit.SECONDS));
        assertEquals(3, remote.getTextDocumentService().documentHighlight(new DocumentHighlightParams(id(uri), new Position(1, 6))).get(20, TimeUnit.SECONDS).size());
    }

    @Test void inlayHintsInRange() throws Exception {
        start(options(null));
        open("file:///t.py", 1, "from testlib import Account\na = Account()\na.set(\"k\", \"v\", 1)\nb = 1\n");
        List<InlayHint> all = remote.getTextDocumentService().inlayHint(
                new InlayHintParams(id("file:///t.py"), new Range(new Position(0, 0), new Position(10, 0)))).get(20, TimeUnit.SECONDS);
        assertEquals(Arrays.asList("key:", "value:", "flags:"), all.stream().map(h -> h.getLabel().getLeft()).collect(Collectors.toList()));
        assertEquals(2, all.get(0).getPosition().getLine());
        assertTrue(remote.getTextDocumentService().inlayHint(
                new InlayHintParams(id("file:///t.py"), new Range(new Position(3, 0), new Position(4, 0)))).get(20, TimeUnit.SECONDS).isEmpty());
    }
}
