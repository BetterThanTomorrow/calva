import { expect } from 'expect';
import * as fs from 'fs';
import * as os from 'os';
import * as path from 'path';
import { ensureServerExits, spawnServer } from '../../../lsp/client/server-process';

const cwd = process.cwd();

const spawnNode = (script: string, dir = cwd) =>
  spawnServer({ command: process.execPath, args: ['-e', script], cwd: dir });

const isRunning = (pid: number) => {
  try {
    process.kill(pid, 0);
    return true;
  } catch {
    return false;
  }
};

describe('clojure-lsp server process', () => {
  it('rejects when the command cannot be run', async () => {
    await expect(spawnServer({ command: 'no-such-command', args: [], cwd })).rejects.toThrow(
      'ENOENT'
    );
  });

  it('starts the server in the given directory', async () => {
    const dir = fs.realpathSync(os.tmpdir());
    const server = await spawnNode('process.stdout.write(process.cwd())', dir);
    const serverDir = await new Promise((resolve) =>
      server.stdout.once('data', (data) => resolve(String(data)))
    );
    expect(serverDir).toBe(dir);
  });

  it('starts the server also when the directory cannot be read', async () => {
    const tooLongName = path.join(cwd, 'x'.repeat(300));
    const server = await spawnNode('process.exit(7)', tooLongName);

    await ensureServerExits(server, 5000);
    expect(server.exitCode).toBe(7);
  });

  it('lets a server that exits in time exit by itself', async () => {
    const server = await spawnNode('setTimeout(() => process.exit(7), 10)');

    await ensureServerExits(server, 5000);
    expect(server.exitCode).toBe(7);
  });

  it('kills a server that is still running, and its child processes', async () => {
    const server = await spawnNode(`
      const child = require('child_process').spawn(process.execPath, ['-e', 'setInterval(() => {}, 1000)']);
      process.stdout.write(String(child.pid));
      setInterval(() => {}, 1000);
    `);
    const childPid = await new Promise<number>((resolve) =>
      server.stdout.once('data', (data) => resolve(Number(data)))
    );
    expect(isRunning(childPid)).toBe(true);

    await ensureServerExits(server, 0);
    await new Promise((resolve) => setTimeout(resolve, 100));
    expect(server.signalCode).toBe('SIGKILL');
    expect(isRunning(childPid)).toBe(false);
  });
});
