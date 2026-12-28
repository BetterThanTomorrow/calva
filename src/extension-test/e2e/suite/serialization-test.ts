import assert = require('assert');
import * as fsPromises from 'fs/promises';
import path = require('path');
import * as testUtil from './util';
import * as notebookProvider from '../../../NotebookProvider';
import * as mocha from 'mocha';
import * as v8 from 'v8';
import _ = require('lodash');

const tester = new notebookProvider.NotebookProvider();
const suiteName = 'notebook';
const decoder = new TextDecoder();
const encoder = new TextEncoder();

const ignoreList = ['highlight_test.clj'];

async function absoluteFileNamesIn(directoryName, results: string[] = []) {
  const files = await fsPromises.readdir(directoryName, { withFileTypes: true });
  for (const f of files) {
    const fullPath = path.join(directoryName, f.name);
    if (f.isDirectory()) {
      await absoluteFileNamesIn(fullPath, results);
    } else {
      results.push(fullPath);
    }
  }
  return results;
}

suite('serialization', () => {
  mocha.before(() => {
    testUtil.showMessage(suiteName, `suite starting!`);
  });

  mocha.after(() => {
    testUtil.showMessage(suiteName, `suite done!`);
  });

  test('input equals output', async () => {
    const testFilePath = path.join(testUtil.testDataDir, '..');

    const fileNames = await absoluteFileNamesIn(testFilePath);

    const contents = await Promise.all(
      fileNames
        .filter(
          (x) =>
            '.clj' === path.parse(x).ext && _.some(ignoreList, (toIgnore) => !x.endsWith(toIgnore))
        )
        .map((name) => fsPromises.readFile(name))
    );

    for (const fileBuffer of contents) {
      const notebook = await tester.deserializeNotebook(new Uint8Array(fileBuffer), null);
      const serializedNotebook = await tester.serializeNotebook(notebook, null);

      assert.equal(decoder.decode(serializedNotebook), decoder.decode(fileBuffer));
    }
  });

  test('input equals output for unbalanced code', async () => {
    for (const content of [
      '(ns a)\n1#foo )\n(def b 1)\n',
      '(ns a)\n\n(comment\n  [inc 1)\n  :rcf)\n\n(def b 1)\n',
      '(ns a)\n\n(comment\n  (inc 1)\n  [dec 2)\n  (inc 3)\n  :rcf)\n',
    ]) {
      const notebook = await tester.deserializeNotebook(encoder.encode(content), null);
      const serializedNotebook = await tester.serializeNotebook(notebook, null);

      assert.equal(decoder.decode(serializedNotebook), content);
    }
  });

  test('an unbalanced rich comment keeps its code out of Run All', async () => {
    const content = '(ns a)\n\n(comment\n  (inc 1)\n  [dec 2)\n  (inc 3)\n  :rcf)\n';
    const { cells } = await tester.deserializeNotebook(encoder.encode(content), null);

    const cellsToRun = cells.filter((cell) => !cell.metadata.richComment);
    assert.deepEqual(
      cellsToRun.map((cell) => cell.value),
      ['(ns a)']
    );
  });
});
