import { ChildProcess } from 'child_process';
import * as expectLib from 'expect';
import * as fs from 'fs';
import * as mocha from 'mocha';
import * as os from 'os';
import * as path from 'path';
import * as vscode from 'vscode';
import { createClient } from '../../../lsp/client/client';
import { stopClient } from '../../../lsp/commands/stop-client';
import { LspStatus } from '../../../lsp/definitions';
import * as testUtil from './util';

/**
 * An LSP server that takes its time to shut down and to exit, and keeps running when its connection
 * is closed. `onInitialize` is the body of its function for the initialize request.
 */
const serverScript = (onInitialize: string) => `#!/usr/bin/env node
const rpc = require(${JSON.stringify(require.resolve('vscode-jsonrpc/node'))});
const connection = rpc.createMessageConnection(process.stdin, process.stdout);
connection.onRequest('initialize', () => { ${onInitialize} });
connection.onRequest('shutdown', () => new Promise((resolve) => setTimeout(resolve, 300, null)));
connection.onNotification('exit', () => setTimeout(() => process.exit(7), 300));
connection.listen();
setInterval(() => {}, 1000);
`;

suite('clojure-lsp client suite', () => {
  const suite = 'clojure-lsp client';
  let dir: string;
  let server: ChildProcess;

  const startClient = async (onInitialize: string) => {
    const lsp_server_path = path.join(dir, 'server');
    fs.writeFileSync(lsp_server_path, serverScript(onInitialize), { mode: 0o755 });
    const client = createClient({ lsp_server_path, uri: vscode.Uri.file(dir), id: dir });
    server = await client.serverProcess;
    return client;
  };

  const serverExits = () =>
    testUtil.waitForCondition(
      () => server.exitCode !== null || server.signalCode !== null,
      10000,
      50,
      'Timed out waiting for the server to exit'
    );

  mocha.before(() => {
    testUtil.showMessage(suite, `suite starting!`);
  });

  mocha.beforeEach(() => {
    dir = fs.mkdtempSync(path.join(os.tmpdir(), 'calva-lsp-client-'));
  });

  mocha.afterEach(() => {
    server?.kill('SIGKILL');
    fs.rmSync(dir, { recursive: true, force: true });
  });

  mocha.after(() => {
    testUtil.showMessage(suite, `suite done!`);
  });

  test('a server that shuts down slowly gets to exit by itself', async () => {
    const client = await startClient('return { capabilities: {} };');
    await client.started;
    expectLib.expect(client.status).toBe(LspStatus.Running);

    await stopClient(new Map([[client.id, client]]), client.id);
    expectLib.expect([server.exitCode, server.signalCode]).toEqual([7, null]);
  });

  test('a server that fails to initialize is killed', async () => {
    const client = await startClient('throw new Error("No classpath");');
    await expectLib.expect(client.started).rejects.toThrow('No classpath');

    await serverExits();
    expectLib.expect(server.signalCode).toBe('SIGKILL');
  });

  test('a server that breaks the connection while starting is killed', async () => {
    const client = await startClient(
      'process.stdout.write("Loading\\n"); return { capabilities: {} };'
    );

    await serverExits();
    expectLib.expect(server.signalCode).toBe('SIGKILL');
    await testUtil.waitForCondition(() => client.status === LspStatus.Stopped);
  });
});
