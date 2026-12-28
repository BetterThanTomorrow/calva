import * as expectLib from 'expect';
import * as model from '../../../cursor-doc/model';
import * as paredit from '../../../cursor-doc/paredit';
import * as textNotation from '../common/text-notation';

model.initScanner(20000);

const expect = expectLib.expect;

type Command = (doc: model.EditableDocument) => unknown;

const moveTo =
  (rangeOf: (doc: model.EditableDocument) => model.ModelEditRange, edge: 0 | 1): Command =>
  (doc) => {
    doc.selections = [new model.ModelEditSelection(rangeOf(doc)[edge])];
  };

const killForward: Command = (doc) => paredit.killRange(doc, paredit.forwardSexpRange(doc));
const killBackward: Command = (doc) => paredit.killRange(doc, paredit.backwardSexpRange(doc));

/** Describes a command with a test for each example, a text before the command and the one after. */
function describeCommand(name: string, command: Command, examples: [string, string][]) {
  describe(name, () => {
    for (const [before, after] of examples) {
      it(`${before} becomes ${after}`, async () => {
        const doc = textNotation.docFromTextNotation(before);
        await command(doc);
        expect(textNotation.textNotationFromDoc(doc)).toEqual(after);
      });
    }
  });
}

describe('Structural editing with metadata', () => {
  describeCommand('Kill Sexp Forward', killForward, [
    ['|(defn f [^"[B" b])•(def y 2)', '|•(def y 2)'],
    ['a |[^{:m 1} b] c', 'a | c'],
    ['a |^{:m "s"} b c', 'a | c'],
    ['|^{:doc "x"} (f•(send!)', '| (f•(send!)'],
  ]);

  describeCommand('Kill Sexp Backward', killBackward, [['a ^{:m "s"} b| c', 'a | c']]);

  describeCommand('Drag Sexp Forward', paredit.dragSexprForward, [
    ['[a| ^{:m "s"} b c]', '[^{:m "s"} b a| c]'],
    ['[^{:m [1]} a| b]', '[b ^{:m [1]} a|]'],
    ['{:a| 1 ^{:m 1} b 2}', '{^{:m 1} b 2 :a| 1}'],
    ['{:a 1 #_z ^:m b| 2 :c 3}', '{:a 1 #_z :c 3 ^:m b| 2}'],
    ['{:a 1 #_z :b| 2 :c 3}', '{:a 1 #_z :c 3 :b| 2}'],
    ['(let [a| 1 ^String s 2] s)', '(let [^String s 2 a| 1] s)'],
    ['[a #_^{:m 1} (send!)| (log)]', '[a (log) #_^{:m 1} (send!)|]'],
    ['[a| #_^:m (send!) (log)]', '[#_^:m (send!) a| (log)]'],
    ['[a #_#foo b| c]', '[a c #_#foo b|]'],
  ]);

  describeCommand('Drag Sexp Backward', paredit.dragSexprBackward, [
    ['[^{:m "s"} a b|]', '[b| ^{:m "s"} a]'],
    ['[a ^{:m [1]} b|]', '[^{:m [1]} b| a]'],
    ['{^{:m 1} b 2 :a| 1}', '{:a| 1 ^{:m 1} b 2}'],
  ]);

  describeCommand('Transpose', paredit.transpose, [
    ['[^{:m "s"} a| b]', '[b| ^{:m "s"} a]'],
    ['[a| ^:m b]', '[^:m b| a]'],
    ['[a ^:m| b]', '[^:m b| a]'],
    ['[a |#foo b]', '[#foo b| a]'],
    ['[a #foo |b]', '[#foo b| a]'],
    ['(do (a)| #_(send!) (log!))', '(do (a) #_(send!)| (log!))'],
  ]);

  describeCommand('Raise Sexp', paredit.raiseSexp, [
    ['(a (b ^{:x 1} |c) d)', '(a ^{:x 1} c| d)'],
    ['(a (b |^{:x "s"} c) d)', '(a |^{:x "s"} c d)'],
    ['(a (b ^:x c|) d)', '(a ^:x c| d)'],
  ]);

  describeCommand('Forward Down Sexp', moveTo(paredit.rangeToForwardDownList, 1), [
    ['|a ^{:m 1} (b)', 'a ^{:m 1} (|b)'],
  ]);

  describeCommand('Backward Down Sexp', moveTo(paredit.rangeToBackwardDownList, 0), [
    ['(a) ^{:m 1} b|', '(a|) ^{:m 1} b'],
    ['^{:m 1} (a) b|', '^{:m 1} (a|) b'],
  ]);

  describeCommand('Drag Sexp Forward Down', paredit.dragSexprForwardDown, [
    ['a| ^{:m 1} (b)', '^{:m 1} (a| b)'],
    ['^{:m 1} a| (b)', '(^{:m 1} a| b)'],
    ['a| #foo [b]', '#foo [a| b]'],
    ['[a #_| (b c)]', '[a #_| (b c)]'],
  ]);

  describeCommand('Drag Sexp Backward Down', paredit.dragSexprBackwardDown, [
    ['(a) ^{:m 1} b|', '(a ^{:m 1} b|)'],
    ['^{:m 1} (a) b|', '^{:m 1} (a b|)'],
    ['(a) ^{:m 1} b c|', '(a c|) ^{:m 1} b'],
    ['[^{:m 1} b|]', '[^{:m 1} b|]'],
  ]);
});
