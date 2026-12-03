import * as vscode from 'vscode';
import { LanguageClient, LanguageClientOptions, ServerOptions } from 'vscode-languageclient/node';
import * as path from 'node:path';
import { spawnSync } from 'node:child_process';

let client: LanguageClient | undefined;
let output: vscode.OutputChannel;

function configOptions(): Record<string, unknown> {
  const c = vscode.workspace.getConfiguration('jythonls');
  const classpath = (c.get<string[]>('classpath', [])).map(p => path.resolve(vscode.workspace.workspaceFolders?.[0]?.uri.fsPath ?? '.', p));
  const home = c.get<string>('jythonHome', '');
  const docPaths = (c.get<string[]>('docPaths', [])).map(p => path.resolve(vscode.workspace.workspaceFolders?.[0]?.uri.fsPath ?? '.', p));
  return { classpath, docPaths, jythonHome: home ? path.resolve(vscode.workspace.workspaceFolders?.[0]?.uri.fsPath ?? '.', home) : null,
    globals: c.get<Record<string, string | null> | string[]>('globals', {}), hints: c.get<boolean>('hints', true) };
}

function javaExecutable(): string {
  const configured = vscode.workspace.getConfiguration('jythonls').get<string>('java.home', '');
  const home = configured || process.env.JAVA_HOME;
  return home ? path.join(home, 'bin', process.platform === 'win32' ? 'java.exe' : 'java') : 'java';
}

function checkJava(java: string): string | undefined {
  const result = spawnSync(java, ['-version'], { encoding: 'utf8', timeout: 10000 });
  if (result.error) return `Java was not found. Set jythonls.java.home to a Java 17+ installation. (${result.error.message})`;
  const version = `${result.stderr ?? ''}\n${result.stdout ?? ''}`.match(/version "?(\d+)(?:\.(\d+))?/i);
  const major = version ? Number(version[1] === '1' ? version[2] : version[1]) : 0;
  return result.status !== 0 || major < 17 ? `Java 17 or newer is required. Set jythonls.java.home to a Java 17+ installation.` : undefined;
}

async function start(context: vscode.ExtensionContext): Promise<void> {
  const c = vscode.workspace.getConfiguration('jythonls');
  const java = javaExecutable();
  const problem = checkJava(java);
  if (problem) {
    const action = await vscode.window.showErrorMessage(problem, 'Open settings');
    if (action) await vscode.commands.executeCommand('workbench.action.openSettings', 'jythonls.java.home');
    return;
  }
  const jar = c.get<string>('server.jar', '') || context.asAbsolutePath(path.join('server', 'jython-ls-server.jar'));
  const serverOptions: ServerOptions = { command: java, args: ['-jar', jar], options: { cwd: vscode.workspace.workspaceFolders?.[0]?.uri.fsPath } };
  const patterns = c.get<string[]>('include', ['**/*.py']);
  const documentSelector = patterns.map(pattern => ({ scheme: 'file', language: 'python', pattern: `**/${pattern.replace(/^\*\*\//, '')}` }));
  const clientOptions: LanguageClientOptions = {
    documentSelector,
    initializationOptions: configOptions(),
    outputChannel: output
  };
  client = new LanguageClient('jythonls', 'Jython Language Server', serverOptions, clientOptions);
  await client.start();
}

export async function activate(context: vscode.ExtensionContext): Promise<void> {
  output = vscode.window.createOutputChannel('Jython Language Server');
  context.subscriptions.push(output);
  context.subscriptions.push(vscode.commands.registerCommand('jythonls.restart', async () => { await client?.stop(); client = undefined; await start(context); }));
  context.subscriptions.push(vscode.commands.registerCommand('jythonls.showLog', () => output.show()));
  context.subscriptions.push(vscode.workspace.onDidChangeConfiguration(e => { 
    if (e.affectsConfiguration('jythonls.java') || e.affectsConfiguration('jythonls.server') || e.affectsConfiguration('jythonls.include')) void vscode.commands.executeCommand('jythonls.restart');
    else if (e.affectsConfiguration('jythonls')) void client?.sendNotification('workspace/didChangeConfiguration', { settings: { jythonls: configOptions() } }); }));
  await start(context);
}

export async function deactivate(): Promise<void> { await client?.stop(); }
