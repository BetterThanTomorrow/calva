import { ChildProcess } from 'child_process';
import { expect } from 'expect';
import { spawnServer } from '../../../lsp/client/server-process';
import { stopClient } from '../../../lsp/commands/stop-client';
import { LspClient, LspStatus } from '../../../lsp/definitions';

const timeoutMs = 50;

const createLanguageClient = (stop: () => Promise<unknown>) =>
  ({ clientOptions: {}, error: () => undefined, stop } as unknown as LspClient['client']);

const createClient = (overrides: Partial<LspClient>): LspClient => ({
  id: 'project',
  uri: undefined,
  status: LspStatus.Running,
  started: Promise.resolve(),
  serverProcess: Promise.resolve({ exitCode: 0 } as ChildProcess),
  client: createLanguageClient(() => Promise.resolve()),
  ...overrides,
});

const spawnNode = (script: string) =>
  spawnServer({ command: process.execPath, args: ['-e', script], cwd: process.cwd() });

const spawnIdleServer = () => spawnNode('setInterval(() => {}, 1000)');

describe('stopping a clojure-lsp client', () => {
  it('keeps the project occupied until initialization and shutdown finish', async () => {
    let initialize: () => void;
    const started = new Promise<void>((resolve) => (initialize = resolve));
    let stops = 0;
    const client = createClient({
      status: LspStatus.Starting,
      started,
      client: {
        stop: () => {
          stops++;
          expect(client.status).toBe(LspStatus.Running);
          expect(clients.get('project')).toBe(client);
          return Promise.resolve();
        },
      } as LspClient['client'],
    });
    const clients = new Map([['project', client]]);

    const stopping = stopClient(clients, 'project');
    expect(stops).toBe(0);
    expect(clients.has('project')).toBe(true);

    client.status = LspStatus.Running;
    initialize();
    await stopping;
    expect(stops).toBe(1);
    expect(clients.has('project')).toBe(false);
  });

  it('stops a running client right away', async () => {
    let stops = 0;
    const client = createClient({ client: createLanguageClient(() => Promise.resolve(stops++)) });

    const stopping = stopClient(new Map([['project', client]]), 'project', timeoutMs);
    expect(stops).toBe(1);
    await stopping;
  });

  const unresponsive: Record<string, Partial<LspClient>> = {
    'does not finish starting': {
      status: LspStatus.Starting,
      started: new Promise(() => undefined),
    },
    'does not answer the shutdown request': {
      client: createLanguageClient(() => Promise.reject(new Error('Stopping timed out'))),
    },
    'does not exit after the shutdown': {},
  };
  Object.entries(unresponsive).forEach(([behavior, overrides]) => {
    it(`kills a server that ${behavior}`, async () => {
      const server = await spawnIdleServer();
      const client = createClient({ ...overrides, serverProcess: Promise.resolve(server) });
      const clients = new Map([['project', client]]);

      await stopClient(clients, 'project', timeoutMs);
      expect(server.signalCode).toBe('SIGKILL');
      expect(clients.has('project')).toBe(false);
    });
  });

  it('gives a server time to exit after the shutdown', async () => {
    const server = await spawnNode('setTimeout(() => process.exit(7), 300)');
    const client = createClient({ serverProcess: Promise.resolve(server) });

    await stopClient(new Map([['project', client]]), 'project');
    expect(server.exitCode).toBe(7);
  });

  it('does not show the errors that killing the server causes', async () => {
    const server = await spawnIdleServer();
    const shown: unknown[] = [];
    const languageClient = {
      clientOptions: {},
      error: (_message: string, _data: unknown, showNotification: unknown) =>
        shown.push(showNotification),
    } as unknown as LspClient['client'];
    server.once('exit', () => languageClient.error('Connection got closed', undefined, 'force'));
    const client = createClient({
      ...unresponsive['does not finish starting'],
      client: languageClient,
      serverProcess: Promise.resolve(server),
    });

    await stopClient(new Map([['project', client]]), 'project', timeoutMs);
    expect(shown).toEqual([false]);
  });

  it('removes a client whose server could not be started', async () => {
    const client = createClient({
      status: LspStatus.Stopped,
      client: createLanguageClient(() => Promise.reject(new Error('Client is not running'))),
      serverProcess: Promise.reject(new Error('No such file')),
    });
    const clients = new Map([['project', client]]);

    await stopClient(clients, 'project', timeoutMs);
    expect(clients.has('project')).toBe(false);
  });

  it('leaves a client that replaced the stopped one', async () => {
    const replacement = createClient({});
    const clients = new Map([['project', createClient({})]]);

    const stopping = stopClient(clients, 'project', timeoutMs);
    clients.set('project', replacement);
    await stopping;
    expect(clients.get('project')).toBe(replacement);
  });
});
