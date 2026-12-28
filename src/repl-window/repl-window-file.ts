import * as vscode from 'vscode';
import * as resultsOutputUtil from '../results-output/util';

// VS Code opens a tab for a file that has unsaved changes and no tab. An edit through VS Code makes
// the file unsaved for a moment, so a file that VS Code hasn't loaded is written on disk instead.

const CATCH_UP_TIMEOUT_MS = 1000;
const CATCH_UP_POLL_MS = 10;

export type WrittenRange = { start: vscode.Position; end: vscode.Position };

/** The text goes at the end of the file when `keepText` is true, else it replaces what is there. */
type Change = { text: string; keepText: boolean };

/** The files written on disk since VS Code's copy of them was last known to have the same text. */
const writtenOnDisk = new Set<string>();

let lastTurn: Promise<unknown> = Promise.resolve();

/** Runs `fn` when what was started before it has ended, so that nothing reads a half-written file. */
function inTurn<T>(fn: () => Promise<T>): Promise<T> {
  const thisTurn = lastTurn.then(fn);
  lastTurn = thisTurn.catch(() => undefined);
  return thisTurn;
}

function loadedDocument(uri: vscode.Uri): vscode.TextDocument | undefined {
  return vscode.workspace.textDocuments.find((doc) => doc.uri.toString() === uri.toString());
}

/** True when VS Code reads the file as UTF-8, which is how it is written on disk. */
function isReadAsUtf8(uri: vscode.Uri): boolean {
  const files = vscode.workspace.getConfiguration('files', { uri, languageId: 'clojure' });
  return (
    ['utf8', 'utf8bom'].includes(files.get<string>('encoding', 'utf8')) &&
    !files.get<boolean>('autoGuessEncoding')
  );
}

function isFileNotFound(e: unknown): boolean {
  return e instanceof vscode.FileSystemError && e.code === 'FileNotFound';
}

/** Returns the text on disk, which is empty when the file is missing. */
async function readFromDisk(uri: vscode.Uri): Promise<string> {
  try {
    return new TextDecoder().decode(await vscode.workspace.fs.readFile(uri));
  } catch (e) {
    if (isFileNotFound(e)) {
      return '';
    }
    throw e;
  }
}

async function writeOnDisk(uri: vscode.Uri, text: string): Promise<void> {
  await vscode.workspace.fs.writeFile(uri, new TextEncoder().encode(text));
  writtenOnDisk.add(uri.toString());
}

async function createIfMissing(uri: vscode.Uri): Promise<void> {
  try {
    await vscode.workspace.fs.stat(uri);
  } catch (e) {
    if (!isFileNotFound(e)) {
      throw e;
    }
    await writeOnDisk(uri, '');
  }
}

async function loadDocument(uri: vscode.Uri): Promise<vscode.TextDocument> {
  const doc = loadedDocument(uri);
  if (doc) {
    return doc;
  }
  await createIfMissing(uri);
  return vscode.workspace.openTextDocument(uri);
}

/**
 * Waits until `doc` has the text that was last written on disk. An edit made before that can't be
 * saved. A document with unsaved changes isn't waited for, since VS Code doesn't reload it.
 * Returns false when `doc` is still behind after a second.
 */
async function catchUpWithDisk(doc: vscode.TextDocument): Promise<boolean> {
  const key = doc.uri.toString();
  if (!writtenOnDisk.has(key)) {
    return true;
  }
  const textOnDisk = resultsOutputUtil.normalizeLineEndings(await readFromDisk(doc.uri));
  const hasCaughtUp = () =>
    doc.isDirty || resultsOutputUtil.normalizeLineEndings(doc.getText()) === textOnDisk;
  const deadline = Date.now() + CATCH_UP_TIMEOUT_MS;
  while (!hasCaughtUp() && Date.now() < deadline) {
    await new Promise((resolve) => setTimeout(resolve, CATCH_UP_POLL_MS));
  }
  if (!hasCaughtUp()) {
    return false;
  }
  writtenOnDisk.delete(key);
  return true;
}

async function editDocument(
  doc: vscode.TextDocument,
  { text, keepText }: Change
): Promise<WrittenRange | undefined> {
  const end = doc.positionAt(Infinity);
  const start = keepText ? end : doc.positionAt(0);
  const edit = new vscode.WorkspaceEdit();
  edit.replace(doc.uri, new vscode.Range(start, end), text);
  if (!(await vscode.workspace.applyEdit(edit))) {
    return undefined;
  }
  const written = { start, end: doc.positionAt(Infinity) };
  // The text is in the document also when the save fails, and VS Code tells the user about that
  await doc.save();
  return written;
}

function endPosition(text: string): vscode.Position {
  const { line, character } = resultsOutputUtil.endOfText(text);
  return new vscode.Position(line, character);
}

async function editFileOnDisk(uri: vscode.Uri, { text, keepText }: Change): Promise<WrittenRange> {
  const textBefore = keepText ? await readFromDisk(uri) : '';
  const textAfter = textBefore + text;
  await writeOnDisk(uri, textAfter);
  return { start: endPosition(textBefore), end: endPosition(textAfter) };
}

async function tryToWrite(uri: vscode.Uri, change: Change): Promise<WrittenRange | undefined> {
  const doc = isReadAsUtf8(uri) ? loadedDocument(uri) : await loadDocument(uri);
  return doc && (await catchUpWithDisk(doc))
    ? editDocument(doc, change)
    : editFileOnDisk(uri, change);
}

/** VS Code refuses an edit when the user types or closes the file meanwhile, so it gets a retry. */
async function write(uri: vscode.Uri, change: Change): Promise<WrittenRange | undefined> {
  return (await tryToWrite(uri, change)) ?? tryToWrite(uri, change);
}

/** Adds `text` at the end of the file. Returns where, or undefined when VS Code refused the edit. */
export function append(uri: vscode.Uri, text: string): Promise<WrittenRange | undefined> {
  return inTurn(() => write(uri, { text, keepText: true }));
}

/** Makes `text` all there is in the file. */
export async function replace(uri: vscode.Uri, text: string): Promise<void> {
  await inTurn(() => write(uri, { text, keepText: false }));
}

/** Returns the position after the last character in the file. */
export function getEndPosition(uri: vscode.Uri): Promise<vscode.Position> {
  return inTurn(
    async () => loadedDocument(uri)?.positionAt(Infinity) ?? endPosition(await readFromDisk(uri))
  );
}

/** Loads the file in VS Code, without showing it. Creates the file when it is missing. */
export function openDocument(uri: vscode.Uri): Promise<vscode.TextDocument> {
  return inTurn(() => loadDocument(uri));
}

/** Shows the file in an editor. Creates the file when it is missing. */
export function show(
  uri: vscode.Uri,
  options: vscode.TextDocumentShowOptions
): Promise<vscode.TextEditor> {
  return inTurn(async () => vscode.window.showTextDocument(await loadDocument(uri), options));
}
