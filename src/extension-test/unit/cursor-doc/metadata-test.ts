import * as expectLib from 'expect';
import * as model from '../../../cursor-doc/model';
import * as tokenCursor from '../../../cursor-doc/token-cursor';
import * as textNotation from '../common/text-notation';

model.initScanner(20000);

const expect = expectLib.expect;

type Move = (cursor: tokenCursor.LispTokenCursor) => void;

/** Returns `text` with the cursor where `move` takes it. */
function afterMove(text: string, move: Move): string {
  const doc = textNotation.docFromTextNotation(text);
  const cursor = doc.getTokenCursor(doc.selections[0].active);
  move(cursor);
  doc.selections = [new model.ModelEditSelection(cursor.offsetStart)];
  return textNotation.textNotationFromDoc(doc);
}

const forwardForm: Move = (cursor) => cursor.forwardForm();
const backwardForm: Move = (cursor) => cursor.backwardForm();

function textOfCurrentForm(text: string): string {
  const doc = textNotation.docFromTextNotation(text);
  const offset = doc.selections[0].active;
  return doc.model.getText(...doc.getTokenCursor(offset).rangeForCurrentForm(offset));
}

function textsInList(text: string): string[] {
  const doc = textNotation.docFromTextNotation(text);
  const ranges = doc.getTokenCursor(doc.selections[0].active).rangesForSexpsInList();
  return ranges.map((range) => doc.model.getText(...range));
}

describe('A form and its metadata', () => {
  describe('stepping over the form', () => {
    const steps = [
      ['|^:a foo bar', '^:a foo| bar'],
      ['|^String foo bar', '^String foo| bar'],
      ['|^{:a 1} foo bar', '^{:a 1} foo| bar'],
      ['|^{:a "b"} foo bar', '^{:a "b"} foo| bar'],
      ['|^{:a [1]} foo bar', '^{:a [1]} foo| bar'],
      ['|^{:a {:b 1}} (foo) bar', '^{:a {:b 1}} (foo)| bar'],
      ['|^"[B" foo bar', '^"[B" foo| bar'],
      ['|#^{:a 1} foo bar', '#^{:a 1} foo| bar'],
      ["|'^{:a 1} foo bar", "'^{:a 1} foo| bar"],
      ['|^:a ^{:b "c"} ^D foo bar', '^:a ^{:b "c"} ^D foo| bar'],
      ['|#foo ^{:a 1} #bar foo bar', '#foo ^{:a 1} #bar foo| bar'],
      ['|^{:a 1}•;; c•foo bar', '^{:a 1}•;; c•foo| bar'],
    ];
    for (const [start, end] of steps) {
      it(`goes from ${start} to its end and back`, () => {
        expect(afterMove(start, forwardForm)).toEqual(end);
        expect(afterMove(end, backwardForm)).toEqual(start);
      });
    }

    it('stops at the end of a form that has metadata inside it', () => {
      expect(afterMove('|(defn f [^"[B" b]) (def y 2)', forwardForm)).toEqual(
        '(defn f [^"[B" b])| (def y 2)'
      );
      expect(afterMove('|[a ^{:b 1} c] d', forwardForm)).toEqual('[a ^{:b 1} c]| d');
      expect(afterMove('|[^{:b 1} [c]] d', forwardForm)).toEqual('[^{:b 1} [c]]| d');
    });

    it('stops after metadata that has no form', () => {
      expect(afterMove('(|^:a) b', forwardForm)).toEqual('(^:a|) b');
      expect(afterMove('(|^{:a "b"}) b', forwardForm)).toEqual('(^{:a "b"}|) b');
      expect(afterMove('|^:a•;; b', forwardForm)).toEqual('^:a|•;; b');
      expect(afterMove('|^{:a 1}•;; b', forwardForm)).toEqual('^{:a 1}|•;; b');
    });

    it('stops after metadata when the form after it is not closed', () => {
      expect(afterMove('|^{:a 1} (b•(c)', forwardForm)).toEqual('^{:a 1}| (b•(c)');
      expect(afterMove('|^:a (b•(c)', forwardForm)).toEqual('^:a| (b•(c)');
    });

    it('takes an ignored form between metadata and its form along', () => {
      expect(afterMove('|^{:a 1} #_b foo bar', forwardForm)).toEqual('^{:a 1} #_b foo| bar');
    });

    it('takes the metadata of an ignored form along', () => {
      const stepsForward: Move[] = [forwardForm, (cursor) => cursor.forwardSexp()];
      for (const stepForward of stepsForward) {
        expect(afterMove('|#_^{:a 1} foo bar', stepForward)).toEqual('#_^{:a 1} foo| bar');
      }
    });

    it('stops before an ignored form after the form', () => {
      expect(
        afterMove('|^{:a 1} foo #_b bar', (cursor) => cursor.forwardSexp(true, true, true))
      ).toEqual('^{:a 1} foo| #_b bar');
    });

    it('does not take a caret in a string or a character for metadata', () => {
      expect(afterMove('"|^a b"', forwardForm)).toEqual('"^a| b"');
      expect(afterMove('|\\^ a', forwardForm)).toEqual('\\^| a');
    });
  });

  describe('stepping over the metadata alone', () => {
    it('is what forwardSexp does by default', () => {
      expect(afterMove('|^{:a "b"} foo', (cursor) => cursor.forwardSexp())).toEqual(
        '^{:a "b"}| foo'
      );
      expect(afterMove('|^:a foo', (cursor) => cursor.forwardSexp())).toEqual('^:a| foo');
    });
  });

  describe('where a form begins', () => {
    const toFormStart: Move = (cursor) => cursor.backwardToFormStart();

    it('is before its metadata and reader tags', () => {
      expect(afterMove('a ^{:b 1} |(c)', toFormStart)).toEqual('a |^{:b 1} (c)');
      expect(afterMove('a #foo ^:b ^C #bar |(c)', toFormStart)).toEqual('a |#foo ^:b ^C #bar (c)');
    });

    it('is at the form when nothing belongs to it', () => {
      expect(afterMove('^:a b |(c)', toFormStart)).toEqual('^:a b |(c)');
      expect(afterMove('(|(c))', toFormStart)).toEqual('(|(c))');
    });
  });

  describe('going down into the list before', () => {
    const downBackward: Move = (cursor) => cursor.backwardDownListSkippingMeta();

    it('passes metadata', () => {
      expect(afterMove('(a) ^{:b 1} c|', downBackward)).toEqual('(a|) ^{:b 1} c');
      expect(afterMove('(a) ^{:b 1} |c', downBackward)).toEqual('(a|) ^{:b 1} c');
      expect(afterMove('(a) #foo ^{:b 1}| c', downBackward)).toEqual('(a|) #foo ^{:b 1} c');
    });

    it('goes into a list with metadata', () => {
      expect(afterMove('^{:b 1} (a) c|', downBackward)).toEqual('^{:b 1} (a|) c');
    });

    it('stays when there is no list', () => {
      expect(afterMove('((a) [^{:b 1} c|])', downBackward)).toEqual('((a) [^{:b 1} c|])');
    });
  });

  describe('the forms in a list', () => {
    it('have their metadata', () => {
      expect(textsInList('{:a 1 ^{:b "c"} d| 2 ^:e f ^G h}')).toEqual([
        ':a',
        '1',
        '^{:b "c"} d',
        '2',
        '^:e f',
        '^G h',
      ]);
    });

    it('do not include ignored forms', () => {
      expect(textsInList('{:a 1 #_z b| 2}')).toEqual([':a', '1', 'b', '2']);
      expect(textsInList('{:a 1 #_ #_ x y b| 2}')).toEqual([':a', '1', 'b', '2']);
      expect(textsInList('{:a 1 #_z ^:m b| 2}')).toEqual([':a', '1', '^:m b', '2']);
      expect(textsInList('{:a 1 #_ ^{:m 1} z b| 2}')).toEqual([':a', '1', 'b', '2']);
    });
  });

  describe('the current form', () => {
    it('is the whole form from everywhere outside the metadata', () => {
      for (const metadata of ['^:a', '^B', '^{:a 1}', '^{:a "b"}', '#^{:a 1}', '#foo ^{:a 1}']) {
        const form = `${metadata} foo`;
        for (const text of [`|${form}`, `${metadata}| foo`, `${metadata} |foo`, `${form}|`]) {
          expect([text, textOfCurrentForm(`[x ${text} y]`)]).toEqual([text, form]);
        }
      }
    });

    it('has its ignore marker', () => {
      for (const form of ['#_|^:a b', '#_^:a| b', '#_^{:a 1}| b', '#_^:a |b', '#_#foo ^:a (b)|']) {
        expect(textOfCurrentForm(`[x ${form} y]`)).toEqual(form.replace('|', ''));
      }
    });

    it('is the metadata when it has no whole form after it', () => {
      expect(textOfCurrentForm('|^{:a 1} (b•(c)')).toEqual('^{:a 1}');
      expect(textOfCurrentForm('[^{:a 1}|]')).toEqual('^{:a 1}');
    });

    it('can be a form inside the metadata', () => {
      expect(textOfCurrentForm('^{:a [1|]} b')).toEqual('1');
      expect(textOfCurrentForm('^{:a [1]|} b')).toEqual('[1]');
    });
  });

  it('are both in the top level form', () => {
    const doc = textNotation.docFromTextNotation('a•^{:a 1}•(def b (c| 1))•d');
    const offset = doc.selections[0].active;
    const range = doc.getTokenCursor(offset).rangeForDefun(offset);
    expect(doc.model.getText(...range)).toEqual('^{:a 1}\n(def b (c 1))');
  });
});
