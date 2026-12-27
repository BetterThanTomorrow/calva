import { expect } from 'expect';
import { ensureServerExits, spawnServer } from '../../../lsp/client/server-process';

const cwd = process.cwd();

const spawnNode = (script: string) =>
  spawnServer({ command: process.execPath, args: ['-e', script], cwd });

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
