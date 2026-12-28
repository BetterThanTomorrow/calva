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

const selectCurrentForm: Command = (doc) => {
  const offset = doc.selections[0].active;
  const range = doc.getTokenCursor(offset).rangeForCurrentForm(offset);
  doc.selections = [new model.ModelEditSelection(...range)];
};

const moveForward = moveTo(paredit.forwardSexpRange, 1);
const moveBackward = moveTo(paredit.backwardSexpRange, 0);
const moveForwardDown = moveTo(paredit.rangeToForwardDownList, 1);
const moveBackwardDown = moveTo(paredit.rangeToBackwardDownList, 0);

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

  describeCommand('Forward Down Sexp', moveForwardDown, [['|a ^{:m 1} (b)', 'a ^{:m 1} (|b)']]);

  describeCommand('Backward Down Sexp', moveBackwardDown, [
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

  describeCommand('Slurp Sexp Backward', paredit.backwardSlurpSexp, [
    ['(defn f ^String [|])', '(defn ^String [f|])'],
    ['a ^{:m 1} (|b)', '^{:m 1} (a |b)'],
    ['(a (^:m (|b)))', '((a ^:m (|b)))'],
    ['a #foo (|)', '#foo (a|)'],
    ['a #foo (|b)', '#foo (a |b)'],
  ]);

  describeCommand('Barf Sexp Backward', paredit.backwardBarfSexp, [
    ['^{:m 1} (a |b)', 'a ^{:m 1} (|b)'],
    ['#foo (a |b)', 'a #foo (|b)'],
    ['^:m (a|)', 'a ^:m (|)'],
    ['#foo (a|)', 'a #foo (|)'],
    ['(a|)', 'a(|)'],
    ['(f #foo (|))', '(f #foo (|))'],
  ]);

  describeCommand('Drag Sexp Backward Up', paredit.dragSexprBackwardUp, [
    ['(a ^{:m 1} (b c|))', '(a c| ^{:m 1} (b))'],
    ['(a #foo (b c|))', '(a c| #foo (b))'],
  ]);

  describeCommand(
    'Toggle Ignore of the enclosing form',
    (doc) => paredit.toggleIgnoreForm(doc, true),
    [
      ['[a ^{:m 1} (|b) c]', '[a #_^{:m 1} (|b) c]'],
      ['[a #_^{:m 1} (|b) c]', '[a ^{:m 1} (|b) c]'],
      ['[a #foo ^:m (|b) c]', '[a #_#foo ^:m (|b) c]'],
    ]
  );

  describeCommand('Typing a semicolon', (doc) => paredit.insertSemiColon(doc), [
    ['|^{:m 1}•(b)', ';|^{:m 1}•(b)'],
    ['|^:m ^{:n "s"} ;; c•(b)', ';|^:m ^{:n "s"} ;; c•(b)'],
    ['|a ^String (b•c)', ';|a •^String (b•c)'],
    ['|a ^{:m "s"} (b•c)', ';|a •^{:m "s"} (b•c)'],
    ['|a ^{:m•1}•(b)', ';|a •^{:m•1}•(b)'],
  ]);

  /**
   * A quote mark always stays with its form, since it is part of the form's first token. Metadata
   * should do the same, so a command gives the same result with metadata in the place of the quote.
   * Splice, split and convolute are not here. They take the brackets away, and the quote with them.
   */
  describe('metadata stays with its form, as a quote mark does', () => {
    const metadatas = ['^:m', '^{:m "s"}', '#^{:m 1}', '^{:m [1]} ^M'];
    const codeWithSymbol = [
      "[a 'b c]",
      "(p [a 'b] c d)",
      "(p ['b x] c d)",
      "{a b 'c d e f}",
      "{a b #_z 'c d e f}",
      "(let [a 1 'b (x y) c 3] w)",
      "(p (q u) 'b (r x))",
      "(p #foo 'b c)",
      "[a #_z 'b #_y c]",
      "[a #_'b c]",
      "[a\n ;; about b\n 'b ; beside b\n c]",
    ];
    const codeWithList = [
      "[a '(b x) c]",
      "a\n'(b x)\n(c z)",
      "(p (q '(r x) s) t)",
      "{a b c '(d x) e f}",
      "(p #foo '(b x) c)",
      "(p #_'(b x) (c))",
      "[a '() c]",
      "[a\n\n ;; alone\n\n '(b x)\n c]",
    ];
    const code = [...codeWithSymbol, ...codeWithList];
    const unbalancedCode = ["(a '(b x) (c", "a) '(b x) c)"];

    const resultOf = async (command: Command, text: string, offset: number) => {
      const doc = new model.StringDocument(text);
      doc.selections = [new model.ModelEditSelection(offset)];
      await command(doc);
      return textNotation.textNotationFromDoc(doc);
    };

    const expectSameAsQuote = async (command: Command, quoted: string, offset: number) => {
      const withQuote = await resultOf(command, quoted, offset);
      const isInForm = offset > quoted.indexOf("'");
      const at = `${quoted.slice(0, offset)}|${quoted.slice(offset)}`;
      for (const metadata of metadatas) {
        const withMetadata = (text: string) => text.replace("'", `${metadata} `);
        const metadataOffset = offset + (isInForm ? metadata.length : 0);
        const actual = await resultOf(command, withMetadata(quoted), metadataOffset);
        expect([at, metadata, actual]).toEqual([at, metadata, withMetadata(withQuote)]);
      }
    };

    // Which end of the form Raise Sexp moves the cursor to depends on the length of the metadata
    const raiseAndForgetCursor: Command = async (doc) => {
      await paredit.raiseSexp(doc);
      doc.selections = [new model.ModelEditSelection(0)];
    };

    const commands: [string, Command, string[]][] = [
      ['Forward Sexp', moveForward, [...code, ...unbalancedCode]],
      ['Backward Sexp', moveBackward, [...code, ...unbalancedCode]],
      ['Forward Down Sexp', moveForwardDown, [...code, ...unbalancedCode]],
      ['Backward Down Sexp', moveBackwardDown, [...code, ...unbalancedCode]],
      ['Select Current Form', selectCurrentForm, code],
      ['Kill Sexp Forward', killForward, [...code, ...unbalancedCode]],
      ['Kill Sexp Backward', killBackward, [...code, ...unbalancedCode]],
      ['Drag Sexp Backward', paredit.dragSexprBackward, code],
      ['Drag Sexp Forward', paredit.dragSexprForward, code],
      ['Drag Sexp Backward Up', paredit.dragSexprBackwardUp, code],
      ['Drag Sexp Forward Up', paredit.dragSexprForwardUp, code],
      ['Drag Sexp Backward Down', paredit.dragSexprBackwardDown, code],
      ['Drag Sexp Forward Down', paredit.dragSexprForwardDown, code],
      ['Slurp Sexp Backward', paredit.backwardSlurpSexp, code],
      ['Slurp Sexp Forward', paredit.forwardSlurpSexp, code],
      ['Barf Sexp Backward', paredit.backwardBarfSexp, code],
      ['Barf Sexp Forward', paredit.forwardBarfSexp, code],
      ['Transpose', paredit.transpose, code],
      ['Raise Sexp', raiseAndForgetCursor, codeWithSymbol],
      ['Wrap', (doc) => paredit.wrapSexpr(doc, '(', ')'), code],
      ['Toggle Ignore', (doc) => paredit.toggleIgnoreForm(doc, false), code],
      ['Toggle Ignore of the enclosing form', (doc) => paredit.toggleIgnoreForm(doc, true), code],
    ];
    for (const [name, command, texts] of commands) {
      it(`with ${name}`, async () => {
        for (const text of texts) {
          for (let offset = 0; offset <= text.length; offset++) {
            await expectSameAsQuote(command, text, offset);
          }
        }
      });
    }
  });
});
