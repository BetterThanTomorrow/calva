import * as _ from 'lodash';
import type * as replWindowDoc from '../repl-window/repl-window-doc';

function addToHistory(history: string[], content?: string): string[] {
  if (content) {
    const entry = content.trim();
    if (entry !== '') {
      if (history.length === 0 || entry !== history[history.length - 1]) {
        return [...history, entry];
      }
    }
  }
  return history;
}

function formatAsLineComments(str: string): string {
  return `; ${str}`.replace(/\r?\n$/, '').replace(/\r?\n/g, '\n; ');
}

function splitEditQueueForTextBatching(
  editQueue: replWindowDoc.ResultsBuffer,
  maxBatchSize: number = 1000
): [string[], replWindowDoc.ResultsBuffer] {
  const nextBatch = _.takeWhile(editQueue, (value, index) => {
    return index < maxBatchSize && !value.onAppended;
  }).map((x) => x.text);
  const remainingEditQueue = [...editQueue].slice(nextBatch.length);
  return [nextBatch, remainingEditQueue];
}

/** Makes all line endings `\n`. VS Code ends a line at a lone `\r` too. */
function normalizeLineEndings(text: string): string {
  return text.replace(/\r\n?/g, '\n');
}

/** Returns the zero-based line and character after the last character in `text`. */
function endOfText(text: string): { line: number; character: number } {
  const normalized = normalizeLineEndings(text);
  const lastLineStart = normalized.lastIndexOf('\n') + 1;
  return {
    line: normalized.split('\n').length - 1,
    character: normalized.length - lastLineStart,
  };
}

export {
  addToHistory,
  formatAsLineComments,
  splitEditQueueForTextBatching,
  normalizeLineEndings,
  endOfText,
};
