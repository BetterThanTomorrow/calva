import { expect } from 'expect';
import { stopClient } from '../../../lsp/commands/stop-client';
import { LspClient, LspStatus } from '../../../lsp/definitions';

describe('stopping a clojure-lsp client', () => {
  it('keeps the project occupied until initialization and shutdown finish', async () => {
    let initialize: () => void;
    const started = new Promise<void>((resolve) => (initialize = resolve));
    let stops = 0;
    const client: LspClient = {
      id: 'project',
      uri: undefined,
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
    };
    const clients = new Map([['project', client]]);

    const stopping = stopClient(clients, 'project');
    expect(stops).toBe(0);
    expect(clients.has('project')).toBe(true);

    client.status = LspStatus.Running;
    initialize();
    expect(await stopping).toBe(client);
    expect(stops).toBe(1);
    expect(clients.has('project')).toBe(false);
  });
});
