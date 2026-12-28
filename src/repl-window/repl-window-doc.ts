import * as path from 'path';
import * as vscode from 'vscode';
import * as state from '../state';
import * as highlightExtension from '../highlight/src/extension';
import * as nrepl from '../nrepl';
import * as cider from '../nrepl/cider';
import * as util from '../utilities';
import * as getText from '../util/get-text';
import * as formatter from '../calva-fmt/src/format';
import * as namespace from '../namespace';
import * as config from '../config';
import * as replHistory from './repl-history';
import * as replWindowFile from './repl-window-file';
import * as docMirror from '../doc-mirror/index';
import * as codelense from '../providers/codelense';
import * as replSession from '../nrepl/repl-session';
import * as resultsOutputUtil from '../results-output/util';
import * as output from '../results-output/output';
import * as outputDestinations from '../results-output/output-destinations';

const REPL_DOC_NAME = `repl.${config.REPL_FILE_EXT}`;

const PROMPT_HINT = 'Use `alt+enter` to evaluate';

const START_GREETINGS = [
  'This is the Calva REPL Window.',
  "It's just a file, really, with some special treatment from Calva.",
  'Use it as a REPL input prompt if you like. (When the REPL is connected.)',
  'TIPS: The keyboard shortcut `ctrl+alt+o r` shows and focuses this window',
  'Please see https://calva.io/repl-window/ for more info.',
  'Happy coding! ♥️',
].join(`\n`);

const OUTPUT_DESTINATION_SETTINGS_MESSAGE = `

This file is configured as the output destination for all REPL output.
You can configure this with the setting:
  "calva.outputDestinations"
`;

function outputDestinationSettingMessage() {
  const destinations = config.getConfig().outputDestinations;
  if (
    outputDestinations.normalizeDestinations(destinations.evalResults).includes('repl-window') ||
    outputDestinations.normalizeDestinations(destinations.evalOutput).includes('repl-window') ||
    outputDestinations.normalizeDestinations(destinations.otherOutput).includes('repl-window')
  ) {
    return OUTPUT_DESTINATION_SETTINGS_MESSAGE;
  }
  return '';
}

export const CLJ_CONNECT_GREETINGS = [
  'TIPS: As with any Clojure file when the REPL is connected:',
  '- `alt+enter` evaluates the current top level form.',
  '- `ctrl+enter` evaluates the current form.',
  'Special for this file:',
  '- `alt+up` and `alt+down` traverse up and down the REPL command history',
  '   when the cursor is after the last contents at the prompt',
  '',
  'See also the Calva Inspector: https://calva.io/inspector/',
].join(`\n`);

export const CLJS_CONNECT_GREETINGS = [
  'TIPS: You can choose which REPL to use (clj or cljs):',
  '   *Calva: REPL Sessions*',
  '   (Click the session indicator in the status bar to open it)',
].join(`\n`);

function computeDocUri(projectRootUri?: vscode.Uri): vscode.Uri {
  const projectRoot = projectRootUri ?? vscode.workspace.workspaceFolders?.[0]?.uri;
  util.assertIsDefined(projectRoot, 'Expected there to be a project root!');
  try {
    return vscode.Uri.joinPath(projectRoot, '.calva', REPL_DOC_NAME);
  } catch {
    return vscode.Uri.file(path.join(projectRoot.fsPath, '.calva', REPL_DOC_NAME));
  }
}

let _docUri: vscode.Uri | undefined;
let isInitialized = false;

/**
 * Returns the REPL window document. The first call decides where it lives:
 * in `projectRootUri`, else in the first workspace folder.
 */
function getDocUri(projectRootUri?: vscode.Uri): vscode.Uri {
  if (!_docUri) {
    _docUri = computeDocUri(projectRootUri);
  }
  return _docUri;
}

type SessionInfo = {
  ns?: string;
  session?: nrepl.NReplSession;
  /** False when `session` may lack `ns`: a new session, or one that switched runtime, until it evaluates in a namespace. */
  hasNs?: boolean;
};

let _sessionType: config.ReplSessionType = 'clj';
const _sessionInfo: Record<string, SessionInfo> = {
  clj: {},
  cljs: {},
};
const showPrompt: Record<string, boolean> = {
  clj: true,
  cljs: true,
};

function ensureSessionEntries(sessionType: string) {
  if (!_sessionInfo[sessionType]) {
    _sessionInfo[sessionType] = {};
  }
  if (!Object.prototype.hasOwnProperty.call(showPrompt, sessionType)) {
    showPrompt[sessionType] = true;
  }
}

function resolveSessionType(
  session?: nrepl.NReplSession,
  override?: string
): config.ReplSessionType {
  if (override) {
    return override;
  }
  const metadataKey = (session as any)?._calvaSessionMetadata?.key;
  if (metadataKey) {
    return metadataKey;
  }
  if (session?.replType) {
    return session.replType;
  }
  return _sessionType;
}

export function getPrompt(): string {
  ensureSessionEntries(_sessionType);
  // eslint-disable-next-line no-irregular-whitespace
  let prompt = `${_sessionType}꞉${getNs()}꞉> `;
  if (showPrompt[_sessionType]) {
    showPrompt[_sessionType] = false;
    prompt = `${prompt} ${resultsOutputUtil.formatAsLineComments(PROMPT_HINT)}`;
  }
  return prompt;
}

export function getNs(): string | undefined {
  ensureSessionEntries(_sessionType);
  return _sessionInfo[_sessionType].ns;
}

export function getSessionType(): config.ReplSessionType {
  return _sessionType;
}

export function getSession(): nrepl.NReplSession | undefined {
  ensureSessionEntries(_sessionType);
  return _sessionInfo[_sessionType].session;
}

export function setSession(session: nrepl.NReplSession, newNs?: string, sessionKey?: string): void {
  const resolvedType = resolveSessionType(session, sessionKey);
  ensureSessionEntries(resolvedType);
  _sessionType = resolvedType;

  const info = _sessionInfo[resolvedType];
  if (session && session !== info.session) {
    info.session = session;
    info.hasNs = false;
  }
  if (newNs) {
    info.ns = newNs;
    info.hasNs = true;
  }
}

function sessionInfoOf(session: nrepl.NReplSession): SessionInfo | undefined {
  const info = _sessionInfo[resolveSessionType(session)];
  return info?.session === session ? info : undefined;
}

/** Returns the namespace `session` last evaluated in, or undefined when the REPL window hasn't seen `session`. */
export function getSessionNs(session: nrepl.NReplSession): string | undefined {
  return sessionInfoOf(session)?.ns;
}

/** True when `session` last evaluated in `ns`, and hasn't switched runtime since. */
export function sessionHasNs(session: nrepl.NReplSession, ns: string): boolean {
  const info = sessionInfoOf(session);
  return !!info?.hasNs && info.ns === ns;
}

/** Forgets that `session` has its namespace, as after a switch to a runtime that may lack it. */
export function forgetSessionNs(session: nrepl.NReplSession): void {
  const info = sessionInfoOf(session);
  if (info) {
    info.hasNs = false;
  }
}

export function isReplWindowDoc(doc?: vscode.TextDocument): boolean {
  return isReplWindowUri(doc?.uri);
}

export function isReplWindowUri(uri?: vscode.Uri): boolean {
  if (!uri || !_docUri) {
    return false;
  }
  return uri.toString() === _docUri.toString();
}

/**
 * Checks if a document looks like a Calva REPL window file.
 * Must have `.calva-repl` extension AND be in a `.calva` directory.
 */
function looksLikeReplWindowFile(doc?: vscode.TextDocument): boolean {
  if (!doc) {
    return false;
  }
  const fileName = doc.fileName;
  const looksLikeCurrentReplWindowFile = fileName.endsWith(
    `${path.sep}.calva${path.sep}${REPL_DOC_NAME}`
  );
  const looksLikeLegacyReplWindowFile = fileName.endsWith(
    `${path.sep}.calva${path.sep}output-window${path.sep}output.calva-repl`
  );
  return looksLikeCurrentReplWindowFile || looksLikeLegacyReplWindowFile;
}

/**
 * Checks if `doc` is the REPL window, or a file that looks like a REPL window file, which it can be
 * before a connect has given the REPL window its URI.
 */
export function isReplWindowFile(doc?: vscode.TextDocument): boolean {
  return isReplWindowDoc(doc) || looksLikeReplWindowFile(doc);
}

// Track which files have been warned to avoid repeated warnings
const warnedFiles = new Set<string>();

async function warnIfNotActiveReplWindow(doc: vscode.TextDocument): Promise<void> {
  // Only warn if the repl is connected and there IS an active REPL window to compare against
  if (!util.getConnectedState() || !_docUri) {
    return;
  }

  if (!looksLikeReplWindowFile(doc) || isReplWindowDoc(doc)) {
    return;
  }

  const fileKey = doc.uri.toString();
  if (warnedFiles.has(fileKey)) {
    return;
  }
  warnedFiles.add(fileKey);

  return vscode.window
    .showWarningMessage(
      'This file is NOT the active Calva REPL Window. To open the active REPL Window, use the command: Calva: Show/Open REPL Window',
      'Open REPL Window'
    )
    .then((selection) => {
      if (selection === 'Open REPL Window') {
        void revealReplWindowDoc(false);
      }
    });
}

// Track if we've already informed user about results going elsewhere
let havePrintedResultsElsewhereMessage = false;

/**
 * When evaluating in the REPL window but results are configured to go elsewhere,
 * prints a one-time informational message to the REPL window.
 */
export function maybePrintResultsInOtherDestinationMessage(): void {
  if (
    outputDestinations
      .normalizeDestinations(output.getDestinationConfiguration().evalResults)
      .includes('repl-window')
  ) {
    return;
  }
  if (havePrintedResultsElsewhereMessage) {
    return;
  }
  havePrintedResultsElsewhereMessage = true;

  const destinations = outputDestinations.normalizeDestinations(
    output.getDestinationConfiguration().evalResults
  );
  const destinationNames: Record<output.OutputDestination, string> = {
    'repl-window': 'REPL Window',
    'output-channel': 'Output Channel',
    terminal: 'Output Terminal',
    'output-view': 'Output View',
    'output-sidebar': 'Output Sidebar',
  };
  const destinationName =
    destinations.map((d) => destinationNames[d] || d).join(' and ') || 'unknown';

  const message = `Results are configured to appear in the ${destinationName}.
To reveal the output, use the command:
> Calva: Show/Open the result output destination`;
  appendLine();
  appendLine(resultsOutputUtil.formatAsLineComments(message));
}

function getViewColumn(): vscode.ViewColumn {
  const column: vscode.ViewColumn | undefined =
    state.extensionContext.workspaceState.get(`replWindowViewColumn`);
  return column ? column : vscode.ViewColumn.Two;
}

function setViewColumn(column: vscode.ViewColumn | undefined) {
  return state.extensionContext.workspaceState.update(`replWindowViewColumn`, column);
}

export function setContextForReplWindowActive(isActive: boolean): void {
  void state.extensionContext.workspaceState.update(`outputWindowActive`, isActive);
  void vscode.commands.executeCommand('setContext', 'calva:outputWindowActive', isActive);
}

export function registerSubmitOnEnterHandler(context: vscode.ExtensionContext) {
  context.subscriptions.push(
    vscode.window.onDidChangeTextEditorSelection((event) => {
      let submitOnEnter = false;
      if (event.textEditor) {
        const document = event.textEditor.document;
        if (isReplWindowDoc(document)) {
          const idx = document.offsetAt(event.selections[0].active);
          const mirrorDoc = docMirror.getDocument(document);
          const selectionCursor = mirrorDoc.getTokenCursor(idx);
          selectionCursor.forwardWhitespace();
          if (selectionCursor.atEnd()) {
            const promptCursor = mirrorDoc.getTokenCursor(idx);
            do {
              promptCursor.previous();
            } while (promptCursor.getPrevToken().type !== 'prompt' && !promptCursor.atStart());
            const submitRange = selectionCursor.rangeForCurrentForm(idx);
            submitOnEnter = submitRange && submitRange[1] > promptCursor.offsetStart;
          }
        }
      }
      void vscode.commands.executeCommand(
        'setContext',
        'calva:replWindowSubmitOnEnter',
        submitOnEnter
      );
    })
  );
}

export function registerOutputWindowActiveWatcher(context: vscode.ExtensionContext) {
  // For some reason onDidChangeTextEditorViewColumn won't fire
  state.extensionContext.subscriptions.push(
    vscode.window.onDidChangeActiveTextEditor((event) => {
      if (event) {
        const isReplWindow = isReplWindowDoc(event.document);
        setContextForReplWindowActive(isReplWindow);
        if (isReplWindow) {
          void setViewColumn(event.viewColumn);
        } else {
          // Warn if user opened a .calva-repl file that isn't the active REPL window
          void warnIfNotActiveReplWindow(event.document);
        }
      }
    })
  );
  // If the repl window is active when initReplWindowDoc is run, these contexts won't be set properly without the below
  // until the next time it's focused
  const activeTextEditor = util.tryToGetActiveTextEditor();
  if (activeTextEditor && isReplWindowDoc(activeTextEditor.document)) {
    setContextForReplWindowActive(true);
    replHistory.setReplHistoryCommandsActiveContext(activeTextEditor);
  }
}

export async function clearReplWindowDoc() {
  resultsBuffer = [];
  await replWindowFile.replace(getDocUri(), '');
}

/**
 * Writes the greeting the first time it is called, and opens what the settings say to open on a
 * connect. The REPL window itself is only opened when a setting says so.
 */
export async function initReplWindowDoc(projectRootUri?: vscode.Uri): Promise<void> {
  const docUri = getDocUri(projectRootUri);
  if (!isInitialized) {
    await writeGreetingAndRegister(docUri);
  }
  if (config.getConfig().autoOpenREPLWindow) {
    const resultsEditor = await revealReplWindowDoc(true);
    const firstPos = resultsEditor.document.positionAt(0);
    const lastPos = resultsEditor.document.positionAt(Infinity);
    resultsEditor.selections = [new vscode.Selection(lastPos, lastPos)];
    resultsEditor.revealRange(new vscode.Range(firstPos, firstPos));
  }
  if (config.getConfig().autoOpenResultOutputDestination) {
    void output.showResultOutputDestination(true);
  }
}

async function writeGreetingAndRegister(docUri: vscode.Uri): Promise<void> {
  const greetings = `${resultsOutputUtil.formatAsLineComments(
    START_GREETINGS
  )}\n\n${resultsOutputUtil.formatAsLineComments(
    CLJ_CONNECT_GREETINGS
  )}${outputDestinationSettingMessage()}\n\n`;
  try {
    await replWindowFile.replace(docUri, greetings);
  } catch (e) {
    // Connecting goes on without the greeting
    console.error('Failed writing the greeting to the REPL window file', e);
  }

  registerReplWindowDocSubscriptions();

  vscode.languages.registerCodeLensProvider(
    config.documentSelector,
    new codelense.PrintStackTraceCodelensProvider()
  );

  replHistory.resetState();
  isInitialized = true;
}

export function openReplWindowDoc(): Promise<vscode.TextDocument> {
  return replWindowFile.openDocument(getDocUri());
}

/** Returns the location after the last character in the REPL window, without opening the window. */
export async function getEndLocation(): Promise<vscode.Location> {
  const docUri = getDocUri();
  return new vscode.Location(docUri, await replWindowFile.getEndPosition(docUri));
}

export function revealReplWindowDoc(preserveFocus = true): Promise<vscode.TextEditor> {
  return replWindowFile.show(getDocUri(), {
    viewColumn: getViewColumn(),
    preserveFocus,
    preview: false,
  });
}

export async function revealReplWindowDocForCurrentNS(preserveFocus = true) {
  const uri = await getUriForCurrentNamespace();
  return vscode.workspace.openTextDocument(uri).then((doc) =>
    vscode.window.showTextDocument(doc, {
      preserveFocus,
    })
  );
}

export function setNamespaceFromCurrentFile() {
  const session = replSession.getSession();
  const document = util.tryToGetDocument({});
  const editor = util.tryToGetActiveTextEditor();
  const [ns, _] = namespace.getNamespace(
    document,
    editor?.document === document ? editor.selections[0].active : undefined
  );
  setSession(session, ns);
  replSession.updateReplSessionType();
  void output.replWindowAppendPrompt();
}

function appendFormGrabbingSessionAndNS(topLevel: boolean): void {
  const editor = util.getActiveTextEditor();
  const doc = editor.document;
  const selection = editor.selections[0];
  const session = replSession.getSession(doc);
  const [ns, _] = namespace.getNamespace(doc, selection.active);
  let code = '';
  if (selection.isEmpty) {
    const [formSelection] = (topLevel ? getText.currentTopLevelFormText : getText.currentFormText)(
      doc,
      selection.active
    );
    code = formatter.formatCode(doc.getText(formSelection), doc.eol);
  } else {
    code = formatter.formatCode(doc.getText(selection), doc.eol);
  }
  if (code != '') {
    setSession(session, ns);
    appendLine(code, (_) => revealReplWindowDoc(false));
  }
}

export function appendCurrentForm() {
  appendFormGrabbingSessionAndNS(false);
}

export function appendCurrentTopLevelForm() {
  appendFormGrabbingSessionAndNS(true);
}

export async function lastLineIsEmpty(): Promise<boolean> {
  try {
    return (await getEndLocation()).range.start.character === 0;
  } catch (error) {
    console.error('Failed reading the REPL window file', error);
  }
}

function visibleReplWindowEditors(): vscode.TextEditor[] {
  return vscode.window.visibleTextEditors.filter((editor) => isReplWindowDoc(editor.document));
}

function handleReplWindowDocEditorDidOpen(editor: vscode.TextEditor) {
  util.scrollToBottom(editor);
}

function registerReplWindowDocSubscriptions() {
  let currentResultDocs = visibleReplWindowEditors();
  const subOpen = vscode.window.onDidChangeVisibleTextEditors((editors) => {
    const current = editors.filter((editor) => isReplWindowDoc(editor.document));
    const opened = current.filter((editor) => currentResultDocs.includes(editor));
    currentResultDocs = current;
    opened.forEach(handleReplWindowDocEditorDidOpen);
  });
  state.extensionContext.subscriptions.push(subOpen);
}

async function writeToReplWindowDoc({
  text,
  onAppended,
  onFailed,
}: ResultsBufferEntry): Promise<void> {
  const docUri = getDocUri();
  let written: replWindowFile.WrittenRange | undefined;
  try {
    written = await replWindowFile.append(docUri, util.stripAnsi(text));
  } catch (e) {
    console.error('Error writing to the REPL window file:', e);
  }
  if (!written) {
    onFailed?.();
    return;
  }
  onAppended?.(
    new vscode.Location(docUri, written.start),
    new vscode.Location(docUri, written.end)
  );
  const editors = visibleReplWindowEditors();
  editors.forEach((editor) => {
    util.scrollToBottom(editor);
    highlightExtension.highlight(editor);
  });
}

export type ResultsBuffer = ResultsBufferEntry[];

export type ResultsBufferEntry = {
  text: string;
  onAppended?: OnAppendedCallback;
  /** Called instead of `onAppended` when the text could not be written. */
  onFailed?: () => void;
};

export interface OnAppendedCallback {
  (insertLocation: vscode.Location, newPosition?: vscode.Location): any;
}

let resultsBuffer: ResultsBuffer = [];

async function writeNextOutputBatch() {
  if (!resultsBuffer[0]) {
    return;
  }
  // Any entries that contain onAppended are not batched with other pending
  // entries to simplify providing the correct insert position to the callback.
  if (resultsBuffer[0].onAppended) {
    return await writeToReplWindowDoc(resultsBuffer.shift());
  }
  // Batch all remaining entries up until another onAppended callback.
  const [nextText, remaining] = resultsOutputUtil.splitEditQueueForTextBatching(resultsBuffer);
  resultsBuffer = remaining;
  await writeToReplWindowDoc({ text: nextText.join('') });
}

// Ensures that writeNextOutputBatch is called on buffer sequentially.
let outputPending = false;
async function flushOutput() {
  if (outputPending) {
    return;
  }
  outputPending = true;
  try {
    while (resultsBuffer.length > 0) {
      await writeNextOutputBatch();
    }
  } catch (err) {
    console.error('Error writing to REPL window doc:', err);
  } finally {
    outputPending = false;
  }
}

let lastAppended = '';

/* If something must be done after a particular edit, use the onAppended callback. */
export function append(text: string, onAppended?: OnAppendedCallback, onFailed?: () => void): void {
  lastAppended = text;
  resultsBuffer.push({ text, onAppended, onFailed });
  void flushOutput();
}

export function appendLine(
  text = '',
  onAppended?: OnAppendedCallback,
  onFailed?: () => void
): void {
  append(`${text}\n`, onAppended, onFailed);
}

export function discardPendingPrints(): void {
  resultsBuffer = [];
  void output.replWindowAppendPrompt();
}

export type OutputStacktraceEntry = { uri: vscode.Uri; line: number };

let _lastStacktrace: any[] = [];
let _lastStackTraceRange: vscode.Range | undefined;
const _stacktraceEntries = {} as OutputStacktraceEntry;

export function getStacktraceEntryForKey(key: string): OutputStacktraceEntry {
  return _stacktraceEntries[key];
}

export function saveStacktrace(stacktrace: any[]): void {
  if (stacktrace === undefined || stacktrace.length === 0) {
    return;
  }
  _lastStacktrace = [];
  stacktrace
    .filter((entry) => {
      return (
        !entry.flags.includes('dup') &&
        !['clojure.lang.RestFn', 'clojure.lang.AFn'].includes(entry.class)
      );
    })
    .forEach((entry) => {
      entry.string = cider.frameLine(entry);
      _lastStacktrace.push(entry);
      const fileUrl = entry['file-url'];
      if (typeof fileUrl === 'string') {
        _stacktraceEntries[entry.string] = {
          uri: vscode.Uri.parse(fileUrl),
          line: entry.line,
        };
      }
    });
}

export function markLastStacktraceRange(location: vscode.Location): void {
  _lastStackTraceRange = location.range; //new vscode.Range(newPosition, newPosition);
}

export function getLastStackTraceRange(): vscode.Range | undefined {
  return _lastStackTraceRange;
}

export function printLastStacktrace(): void {
  const text = _lastStacktrace.map((entry) => entry.string).join('\n');
  appendLine(text, (_location) => {
    _lastStackTraceRange = undefined;
  });
}

export async function appendPrompt() {
  const prompt = getPrompt();
  if (!lastAppended.trimEnd().endsWith(prompt.trimEnd())) {
    return new Promise<void>((resolve) => {
      appendLine(getPrompt(), () => resolve(), resolve);
    });
  }
}

// eslint-disable-next-line @typescript-eslint/require-await
export async function forceAppendPrompt() {
  appendLine(getPrompt());
}

function getUriForCurrentNamespace(): Promise<vscode.Uri> {
  return namespace.getUriForNamespace(getSession(), getNs());
}
