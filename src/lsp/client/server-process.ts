import * as child from 'child_process';
import * as fs from 'fs';
import * as kill from 'tree-kill';

type ServerCommand = {
  command: string;
  args: string[];
  cwd: string;
};

const isDirectory = (dir: string) => {
  try {
    return fs.statSync(dir).isDirectory();
  } catch {
    return false;
  }
};

/**
 * Starts a clojure-lsp server, in `cwd` if that is a directory on disk. Rejects when the command
 * can't be run.
 */
export const spawnServer = ({ command, args, cwd }: ServerCommand) =>
  new Promise<child.ChildProcess>((resolve, reject) => {
    const server = child.spawn(command, args, { cwd: isDirectory(cwd) ? cwd : undefined });
    server.on('error', reject);
    server.once('spawn', () => resolve(server));
  });

const exitsWithin = (server: child.ChildProcess, timeoutMs: number) =>
  new Promise<boolean>((resolve) => {
    if (server.exitCode !== null || server.signalCode !== null) {
      resolve(true);
      return;
    }
    const timer = setTimeout(() => resolve(false), timeoutMs);
    server.once('exit', () => {
      clearTimeout(timer);
      resolve(true);
    });
  });

/**
 * Waits for the server process to exit. Kills it, and its child processes, if it is still running
 * after `timeoutMs`.
 *
 * vscode-languageclient does this for the processes it starts itself, but on macOS and Linux it uses
 * a shell script that isn't in Calva's bundle.
 */
export const ensureServerExits = async (server: child.ChildProcess, timeoutMs: number) => {
  if (await exitsWithin(server, timeoutMs)) {
    return;
  }
  kill(server.pid, 'SIGKILL', (err) => {
    if (err) {
      console.error(`Failed to kill the clojure-lsp process ${server.pid}`, err);
    }
  });
  // tree-kill never calls back when the command it lists child processes with is missing.
  if (!(await exitsWithin(server, 1000))) {
    server.kill('SIGKILL');
  }
};
