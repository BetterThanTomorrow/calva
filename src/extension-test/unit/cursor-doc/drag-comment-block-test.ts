import * as expectLib from 'expect';
import * as fc from 'fast-check';
import * as model from '../../../cursor-doc/model';
import * as paredit from '../../../cursor-doc/paredit';

model.initScanner(20000);

type List = { open: string; close: string; indentation: string; isPairs?: boolean };

/** What is in a list, with a comment block at `position` that belongs to no form. */
type Content = {
  list: List;
  lines: string[];
  position: number;
  isSpaced: boolean;
  lineEnding: string;
};

const block = ';; block 1\n;; block 2';

const lists: List[] = [
  { open: '', close: '', indentation: '' },
  { open: '(comment\n  ', close: '\n  )', indentation: '  ' },
  { open: '(defn foo [x]\n  ', close: ')', indentation: '  ' },
  { open: '(-> x\n\n    ', close: ')', indentation: '    ' },
  { open: '(str\n ', close: ')', indentation: ' ' },
  { open: '[', close: ']', indentation: ' ' },
  { open: '{', close: '}', indentation: ' ', isPairs: true },
  { open: '(let [', close: ']\n  x)', indentation: '      ', isPairs: true },
];

const forms = [':a', '(a\n1)', '"a\n; text"', '(a \\;)', '^:m a', '^{:m 1}\na', '#_(a)', '#(a %)'];

const pairs = [':a 1', ':a\n1', '(a) "; text"'];

const withComments = [
  (code: string) => code,
  (code: string) => `${code}, ${code}`,
  (code: string) => `;; above\n${code}`,
  (code: string) => `${code} ; beside`,
  (code: string) => `${code}\n;; => result`,
  (code: string) => `${code}\n;; below`,
  () => ';; other block',
];

const isFollowedByBlankLine = (text: string) => /;; (below|other block|block 2)$/.test(text);

const isBlock = (text: string) => /^;; (other )?block/.test(text);

function separatorBetween(above: string, below: string, isSpaced: boolean): string {
  return isSpaced || isFollowedByBlankLine(above) || isBlock(below) ? '\n\n' : '\n';
}

function textOf({ list, lines, position, isSpaced, lineEnding }: Content): string {
  const items = [...lines.slice(0, position), block, ...lines.slice(position)];
  const text = items.reduce((above, below) => {
    const [last] = /[^\n]*$/.exec(above);
    return above + separatorBetween(last, below, isSpaced) + below;
  });
  const needsLineBreak = /;[^\n"]*$/.test(items[items.length - 1]) && /^[^\n]/.test(list.close);
  const indented = text.replace(/\n(?!\n)/g, `\n${list.indentation}`);
  const content = list.open + indented + (needsLineBreak ? '\n' : '') + list.close;
  return content.replace(/\n/g, lineEnding);
}

const contentArbitrary: fc.Arbitrary<Content> = fc
  .record({
    list: fc.constantFrom(...lists),
    lines: fc.array(
      fc.record({ code: fc.nat(), withComment: fc.constantFrom(...withComments) }),
      1,
      4
    ),
    position: fc.nat(4),
    isSpaced: fc.boolean(),
    lineEnding: fc.constantFrom('\n', '\r\n'),
  })
  .map(({ list, lines, position, ...rest }) => {
    const codes = list.isPairs ? pairs : forms;
    return {
      list,
      lines: lines.map(({ code, withComment }) => withComment(codes[code % codes.length])),
      position: position % (lines.length + 1),
      ...rest,
    };
  });

const tokensOf = (doc: model.StringDocument) =>
  doc.model.lines
    .flatMap(({ tokens }) => tokens)
    .filter(({ type }) => type !== 'ws' && type !== 'eol')
    .map(({ type, raw }) => ({ type, raw: raw.trim() }));

const codeIn = (doc: model.StringDocument) =>
  tokensOf(doc)
    .filter(({ type }) => type !== 'comment')
    .map(({ raw }) => raw);

/** The closing brackets are left out, since they can be on either side of the last comment. */
const codeAndCommentsIn = (doc: model.StringDocument) =>
  tokensOf(doc)
    .filter(({ type, raw }) => type !== 'close' || raw === '"')
    .map(({ raw }) => raw);

const withoutBlock = (texts: string[]) => texts.filter((text) => !/^;; block/.test(text));

const textIn = (doc: model.StringDocument) => doc.model.getText(0, doc.model.maxOffset);

type Drag = (doc: model.EditableDocument) => Promise<unknown>;

/** Drags the block `count` times, and expects that only the block moves. */
async function expectMoves(doc: model.StringDocument, drag: Drag, count: number) {
  for (let i = 0; i < count; i++) {
    const before = textIn(doc);
    const [code, all] = [codeIn(doc), codeAndCommentsIn(doc)];
    await drag(doc);
    expectLib.expect(textIn(doc)).not.toEqual(before);
    expectLib.expect(codeIn(doc)).toEqual(code);
    expectLib.expect(withoutBlock(codeAndCommentsIn(doc))).toEqual(withoutBlock(all));
    expectLib.expect(doc.selections[0].active).toEqual(textIn(doc).indexOf('block 1'));
  }
}

async function expectThereAndBack(content: Content, there: Drag, back: Drag, count: number) {
  const doc = new model.StringDocument(textOf(content));
  const original = codeAndCommentsIn(doc);
  doc.selections = [new model.ModelEditSelection(textIn(doc).indexOf('block 1'))];
  await expectMoves(doc, there, count);
  const atTheEnd = textIn(doc);
  await there(doc);
  expectLib.expect(textIn(doc)).toEqual(atTheEnd);
  await expectMoves(doc, back, count);
  expectLib.expect(codeAndCommentsIn(doc)).toEqual(original);
}

describe('dragging a comment block that belongs to no form', () => {
  it('moves it past one line of forms at a time, to both ends and back', async () => {
    await fc.assert(
      fc.asyncProperty(contentArbitrary, async (content) => {
        const { dragSexprBackward, dragSexprForward } = paredit;
        const countBelow = content.lines.length - content.position;
        await expectThereAndBack(content, dragSexprForward, dragSexprBackward, countBelow);
        await expectThereAndBack(content, dragSexprBackward, dragSexprForward, content.position);
      }),
      { numRuns: 300 }
    );
  }).timeout(20000);
});
