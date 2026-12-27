import { ensureServerExits } from '../client/server-process';
import { LspClient, LspClientStore, LspStatus } from '../definitions';

const resolvesWithin = (promise: Promise<void>, timeoutMs: number) =>
  new Promise<boolean>((resolve) => {
    const timer = setTimeout(() => resolve(false), timeoutMs);
    const settle = (resolved: boolean) => {
      clearTimeout(timer);
      resolve(resolved);
    };
    promise.then(
      () => settle(true),
      () => settle(false)
    );
  });

/**
 * Makes the client log its errors without showing them. A client that is starting, or has messages
 * left to send, otherwise shows several error messages when its server is killed.
 */
const muteErrorMessages = ({ client }: LspClient) => {
  const logError = client.error.bind(client);
  client.error = (message, data) => logError(message, data, false);
  client.clientOptions.initializationFailedHandler = () => false;
};

const shutdownServer = async ({ id, client }: LspClient, timeoutMs: number) => {
  try {
    await client.stop(timeoutMs);
    return true;
  } catch (err) {
    console.error(`Failed to shut down the clojure-lsp server for ${id}`, err);
    return false;
  }
};

/**
 * Stops the client's server. The server is killed if it doesn't finish starting, shut down and exit,
 * within `timeoutMs` for each.
 */
export const stopServer = async (client: LspClient, timeoutMs = 2000) => {
  // vscode-languageclient rejects stop() while initialize is pending. A running client is stopped
  // right away, so that its status is Stopped when stopClient() returns its promise.
  const hasStarted =
    client.status !== LspStatus.Starting || (await resolvesWithin(client.started, timeoutMs));
  const isShutDown = hasStarted && (await shutdownServer(client, timeoutMs));
  if (!isShutDown) {
    muteErrorMessages(client);
  }
  const server = await client.serverProcess.catch(() => undefined);
  if (server) {
    await ensureServerExits(server, isShutDown ? timeoutMs : 0);
  }
};

/**
 * Stops the client with the given `id`, and its server, as `stopServer` does. The client stays in
 * `clients` until the server is gone, unless another client replaces it.
 */
export const stopClient = async (clients: LspClientStore, id: string, timeoutMs?: number) => {
  const client = clients.get(id);
  if (!client) {
    return;
  }

  await stopServer(client, timeoutMs);
  if (clients.get(id) === client) {
    clients.delete(id);
  }
};
