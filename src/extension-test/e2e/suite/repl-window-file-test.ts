import * as mocha from 'mocha';
import * as expectLib from 'expect';
import * as fs from 'fs';
import * as path from 'path';
import * as vscode from 'vscode';
import * as testUtil from './util';
import * as replWindow from '../../../repl-window/repl-window-doc';
import * as replWindowFile from '../../../repl-window/repl-window-file';

function clojureDocument(...segments: string[]): vscode.TextDocument {
  const uri = vscode.Uri.file(path.join(path.sep, 'elsewhere', 'project', ...segments));
  return { uri, fileName: uri.fsPath, languageId: 'clojure' } as vscode.TextDocument;
}

function isLoaded(uri: vscode.Uri): boolean {
  return vscode.workspace.textDocuments.some((doc) => doc.uri.toString() === uri.toString());
}

function tabsFor(uri: vscode.Uri): vscode.Tab[] {
  return vscode.window.tabGroups.all
    .flatMap((group) => group.tabs)
    .filter(
      (tab) =>
        tab.input instanceof vscode.TabInputText && tab.input.uri.toString() === uri.toString()
    );
}

function textOnDisk(uri: vscode.Uri): string {
  return fs.readFileSync(uri.fsPath, 'utf8');
}

async function closeAllTabs(): Promise<void> {
  await vscode.commands.executeCommand('workbench.action.closeAllEditors');
}

/** Removes the file, and makes VS Code let go of it, by moving it as VS Code does for a user. */
async function removeAndUnload(uri: vscode.Uri): Promise<void> {
  const uriAside = vscode.Uri.file(`${uri.fsPath}.aside`);
  const edit = new vscode.WorkspaceEdit();
  edit.renameFile(uri, uriAside, { overwrite: true });
  expectLib.expect(await vscode.workspace.applyEdit(edit)).toBe(true);
  fs.rmSync(uriAside.fsPath);
  await waitUntilNotLoaded(uri);
}

async function waitUntilNotLoaded(uri: vscode.Uri): Promise<void> {
  await testUtil.waitForCondition(
    () => !isLoaded(uri),
    4000,
    20,
    `Timed out waiting for VS Code to let go of ${uri.fsPath}`
  );
}

/** Runs `fn` with a setting changed for the user, and restores the setting. */
async function withSetting(
  section: string,
  key: string,
  value: unknown,
  fn: () => Promise<unknown>
): Promise<void> {
  const update = (newValue: unknown) =>
    vscode.workspace
      .getConfiguration(section)
      .update(key, newValue, vscode.ConfigurationTarget.Global);
  const original = vscode.workspace.getConfiguration(section).inspect(key)?.globalValue;
  await update(value);
  try {
    await fn();
  } finally {
    await update(original);
  }
}

/** Runs `fn`, and returns true when a document that `isWatched` picks had unsaved changes meanwhile. */
async function wasUnsavedDuring(
  isWatched: (doc: vscode.TextDocument) => boolean,
  fn: () => Promise<unknown>
): Promise<boolean> {
  let wasUnsaved = false;
  const subscription = vscode.workspace.onDidChangeTextDocument(({ document }) => {
    wasUnsaved = wasUnsaved || (isWatched(document) && document.isDirty);
  });
  try {
    await fn();
  } finally {
    subscription.dispose();
  }
  return wasUnsaved;
}

mocha.describe('REPL window file', () => {
  mocha.it('knows a REPL window file by its name, also where the REPL window has no URI', () => {
    expectLib
      .expect(replWindow.isReplWindowFile(clojureDocument('.calva', 'repl.calva-repl')))
      .toBe(true);
    expectLib
      .expect(
        replWindow.isReplWindowFile(clojureDocument('.calva', 'output-window', 'output.calva-repl'))
      )
      .toBe(true);
  });

  mocha.it('leaves other Clojure files alone', () => {
    expectLib.expect(replWindow.isReplWindowFile(clojureDocument('src', 'core.clj'))).toBe(false);
    expectLib.expect(replWindow.isReplWindowFile(clojureDocument('repl.calva-repl'))).toBe(false);
    expectLib.expect(replWindow.isReplWindowFile(undefined)).toBe(false);
  });
});

mocha.describe('REPL window without a tab', () => {
  mocha.it('stays closed, and never has unsaved changes, when Calva writes to it', async () => {
    await closeAllTabs();
    const { uri } = await replWindow.getEndLocation();
    // Other suites open the file, which keeps it loaded for minutes
    await replWindow.clearReplWindowDoc();
    await removeAndUnload(uri);
    const isWatched = (doc: vscode.TextDocument) => replWindow.isReplWindowDoc(doc);

    const wasUnsaved = await wasUnsavedDuring(isWatched, async () => {
      await replWindow.initReplWindowDoc();
      await new Promise((resolve) => replWindow.appendLine('; written while closed', resolve));
      await replWindow.getEndLocation();
    });

    expectLib.expect(wasUnsaved).toBe(false);
    expectLib.expect(tabsFor(uri)).toEqual([]);
    expectLib.expect(textOnDisk(uri)).toContain('; written while closed');
  });

  mocha.it('opens on a connect when the settings say so', async () => {
    await closeAllTabs();
    await withSetting('calva', 'autoOpenREPLWindow', true, async () => {
      await replWindow.initReplWindowDoc();
    });
    const { uri } = await replWindow.getEndLocation();

    expectLib.expect(tabsFor(uri)).toHaveLength(1);
    await closeAllTabs();
  });

  mocha.it('goes on after a text that could not be written', async () => {
    await closeAllTabs();
    const { uri } = await replWindow.getEndLocation();
    const fileAside = `${uri.fsPath}.aside`;
    fs.renameSync(uri.fsPath, fileAside);
    fs.mkdirSync(uri.fsPath);
    try {
      let isPromptSettled = false;
      replWindow.appendLine('; not written');
      void replWindow.appendPrompt().then(() => (isPromptSettled = true));
      await testUtil.waitForCondition(
        () => isPromptSettled,
        4000,
        20,
        'Timed out waiting for the prompt that could not be written'
      );
    } finally {
      fs.rmdirSync(uri.fsPath);
      fs.renameSync(fileAside, uri.fsPath);
    }
    await new Promise((resolve) => replWindow.appendLine('; written afterwards', resolve));

    expectLib.expect(textOnDisk(uri)).toContain('; written afterwards');
  });
});

mocha.describe('Writing the REPL window file', () => {
  let folder: string;
  let uri: vscode.Uri;

  mocha.beforeEach(async () => {
    await closeAllTabs();
    folder = fs.mkdtempSync(path.join(testUtil.testDataDir, 'repl-window-file-'));
    uri = vscode.Uri.file(path.join(folder, '.calva', 'repl.txt'));
  });

  mocha.afterEach(async () => {
    await closeAllTabs();
    fs.rmSync(folder, { recursive: true, force: true });
  });

  mocha.it('creates the file, and does not load it in VS Code', async () => {
    await replWindowFile.append(uri, 'greeting\n');
    const written = await replWindowFile.append(uri, 'one\ntwo');
    const end = await replWindowFile.getEndPosition(uri);

    expectLib.expect(textOnDisk(uri)).toBe('greeting\none\ntwo');
    expectLib.expect(written.start).toEqual(new vscode.Position(1, 0));
    expectLib.expect(written.end).toEqual(new vscode.Position(2, 3));
    expectLib.expect(end).toEqual(written.end);
    expectLib.expect(isLoaded(uri)).toBe(false);
  });

  mocha.it('keeps everything that is written as the file is opened', async () => {
    await replWindowFile.append(uri, 'a\n');
    await vscode.workspace.openTextDocument(uri);
    await replWindowFile.append(uri, 'b\n');
    const editor = await vscode.window.showTextDocument(uri);
    await Promise.all(['c\n', 'd\n', 'e\n'].map((text) => replWindowFile.append(uri, text)));

    expectLib.expect(textOnDisk(uri)).toBe('a\nb\nc\nd\ne\n');
    expectLib.expect(editor.document.getText()).toBe('a\nb\nc\nd\ne\n');
    expectLib.expect(editor.document.isDirty).toBe(false);
  });

  mocha.it('waits for VS Code to read what is on disk before it edits', async () => {
    await replWindowFile.append(uri, 'a\n');
    const doc = await vscode.workspace.openTextDocument(uri);
    fs.writeFileSync(uri.fsPath, 'a\nx\n');
    await replWindowFile.append(uri, 'b\n');

    expectLib.expect(textOnDisk(uri)).toBe('a\nx\nb\n');
    expectLib.expect(doc.isDirty).toBe(false);
  });

  mocha.it('keeps what is written at the moment the user types', async () => {
    await replWindowFile.append(uri, 'a\n');
    const editor = await vscode.window.showTextDocument(uri);
    await replWindowFile.append(uri, 'b\n');
    const typing = editor.edit((builder) => builder.insert(new vscode.Position(0, 0), 'typed '));
    await replWindowFile.append(uri, 'c\n');
    await typing;

    expectLib.expect(textOnDisk(uri)).toBe('typed a\nb\nc\n');
  });

  mocha.it('does not wait when the user has typed in the file', async () => {
    await replWindowFile.append(uri, 'prompt> ');
    const editor = await vscode.window.showTextDocument(uri);
    await editor.edit((builder) => builder.insert(new vscode.Position(0, 8), '(+ 1 2)'));
    const startTime = Date.now();
    await replWindowFile.append(uri, '\n3\n');

    expectLib.expect(Date.now() - startTime).toBeLessThan(900);
    expectLib.expect(textOnDisk(uri)).toBe('prompt> (+ 1 2)\n3\n');
  });

  mocha.it('goes on writing on disk after the tab is closed', async () => {
    await replWindowFile.append(uri, 'a\n');
    // As from the Explorer. A document that an extension opens stays loaded for minutes.
    await vscode.commands.executeCommand('vscode.open', uri);
    await replWindowFile.append(uri, 'b\n');
    await closeAllTabs();
    await waitUntilNotLoaded(uri);
    const isWatched = (doc: vscode.TextDocument) => doc.uri.toString() === uri.toString();
    const wasUnsaved = await wasUnsavedDuring(isWatched, () => replWindowFile.append(uri, 'c\n'));

    expectLib.expect(wasUnsaved).toBe(false);
    expectLib.expect(textOnDisk(uri)).toBe('a\nb\nc\n');
  });

  mocha.it('keeps everything that is written as Calva shows the file', async () => {
    const append = (text: string) => replWindowFile.append(uri, text);
    const [, , editor] = await Promise.all([
      append('a\n'),
      append('b\n'),
      replWindowFile.show(uri, { viewColumn: vscode.ViewColumn.One }),
      append('c\n'),
      append('d\n'),
    ]);

    expectLib.expect(editor.document.getText()).toBe('a\nb\nc\nd\n');
    expectLib.expect(editor.document.isDirty).toBe(false);
    expectLib.expect(textOnDisk(uri)).toBe('a\nb\nc\nd\n');
  });

  mocha.it('shows the file in one tab, in the column that is asked for', async () => {
    const otherUri = vscode.Uri.file(path.join(folder, 'other.txt'));
    fs.writeFileSync(otherUri.fsPath, 'other');
    await vscode.window.showTextDocument(otherUri, { viewColumn: vscode.ViewColumn.One });
    const options = { viewColumn: vscode.ViewColumn.Two, preserveFocus: true, preview: false };
    const editor = await replWindowFile.show(uri, options);
    await replWindowFile.show(uri, options);

    expectLib.expect(editor.viewColumn).toBe(vscode.ViewColumn.Two);
    expectLib.expect(tabsFor(uri).map((tab) => tab.isPreview)).toEqual([false]);
    expectLib
      .expect(vscode.window.activeTextEditor?.document.uri.toString())
      .toBe(otherUri.toString());
    expectLib.expect(vscode.window.tabGroups.activeTabGroup.viewColumn).toBe(vscode.ViewColumn.One);
  });

  mocha.it('leaves a file that VS Code can not open as it is', async () => {
    fs.mkdirSync(path.dirname(uri.fsPath));
    fs.writeFileSync(uri.fsPath, Uint8Array.from([0, 1, 2, 0, 3]));

    await expectLib.expect(replWindowFile.openDocument(uri)).rejects.toThrow();
    expectLib.expect([...fs.readFileSync(uri.fsPath)]).toEqual([0, 1, 2, 0, 3]);
  });

  mocha.it('writes with the encoding that VS Code is set to use', async () => {
    await withSetting('files', 'encoding', 'iso88591', async () => {
      await replWindowFile.append(uri, 'å');
      await replWindowFile.append(uri, 'ä');
    });

    expectLib.expect([...fs.readFileSync(uri.fsPath)]).toEqual([0xe5, 0xe4]);
  });

  mocha.it('goes on writing after a write that failed', async () => {
    const folderPath = path.dirname(uri.fsPath);
    fs.writeFileSync(folderPath, 'a file where the folder should be');
    await expectLib.expect(replWindowFile.append(uri, 'a\n')).rejects.toThrow();
    fs.rmSync(folderPath);
    await replWindowFile.append(uri, 'b\n');

    expectLib.expect(textOnDisk(uri)).toBe('b\n');
  });

  mocha.it('creates the file again when it has been deleted', async () => {
    await replWindowFile.append(uri, 'a\n');
    fs.rmSync(path.dirname(uri.fsPath), { recursive: true });
    await replWindowFile.append(uri, 'b\n');

    expectLib.expect(textOnDisk(uri)).toBe('b\n');
  });

  mocha.it('writes one text at a time, in order', async () => {
    await Promise.all([
      replWindowFile.append(uri, 'last session\n'),
      replWindowFile.replace(uri, 'greeting\n'),
      replWindowFile.append(uri, 'prompt> '),
    ]);

    expectLib.expect(textOnDisk(uri)).toBe('greeting\nprompt> ');
  });
});
