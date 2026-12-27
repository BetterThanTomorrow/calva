import { LspClientStore, LspStatus } from '../definitions';

export const stopClient = async (clients: LspClientStore, id: string) => {
  const client = clients.get(id);
  if (!client) {
    return;
  }

  try {
    // vscode-languageclient rejects stop() while initialize is pending.
    if (client.status === LspStatus.Starting) {
      await client.started;
    }
    await client.client.stop();
    if (clients.get(id) === client) {
      clients.delete(id);
      return client;
    }
  } catch (err) {
    console.error(`Failed to stop client ${id}`, err);
  }
};
