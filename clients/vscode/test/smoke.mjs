import assert from 'node:assert/strict';
import { spawn } from 'node:child_process';
import { createMessageConnection, StreamMessageReader, StreamMessageWriter } from 'vscode-jsonrpc/node.js';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const here = path.dirname(fileURLToPath(import.meta.url));
const jar = path.join(here, '..', 'server', 'jython-ls-server.jar');
const java = process.env.JAVA_HOME ? path.join(process.env.JAVA_HOME, 'bin', process.platform === 'win32' ? 'java.exe' : 'java') : 'java';
const child = spawn(java, ['-jar', jar], { stdio: ['pipe', 'pipe', 'pipe'] });
let stderr = '';
child.stderr.setEncoding('utf8').on('data', chunk => stderr += chunk);
const connection = createMessageConnection(new StreamMessageReader(child.stdout), new StreamMessageWriter(child.stdin));
connection.listen();
try {
  const root = path.resolve(here, '..', '..', '..').replaceAll('\\', '/');
  const rootUri = new URL(`file:///${root.replace(/^\//, '')}`).toString();
  await connection.sendRequest('initialize', { processId: process.pid, rootUri, capabilities: {}, initializationOptions: {} });
  connection.sendNotification('initialized', {});
  const uri = `${rootUri.replace(/\/$/, '')}/smoke.py`;
  const text = 'from java.util import Arr';
  connection.sendNotification('textDocument/didOpen', { textDocument: { uri, languageId: 'python', version: 1, text } });
  const items = await connection.sendRequest('textDocument/completion', { textDocument: { uri }, position: { line: 0, character: text.length } });
  assert(items.some(item => item.label === 'ArrayList'), `ArrayList missing; got ${items.map(x => x.label).join(', ')}; stderr: ${stderr}`);
  await connection.sendRequest('shutdown');
  const exited = new Promise(resolve => child.once('exit', resolve));
  await connection.sendNotification('exit');
  assert.equal(await exited, 0, 'server exits 0 after shutdown + exit');
} finally {
  if (child.exitCode === null) child.kill();
}
connection.dispose();
console.log('PASS: bundled server initialized and completed ArrayList over stdio');
