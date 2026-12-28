import * as expectLib from 'expect';
import * as fc from 'fast-check';
import * as model from '../../../cursor-doc/model';
import * as paredit from '../../../cursor-doc/paredit';

model.initScanner(20000);

/** A form with comments, and what separates it from the form before it. */
type Item = {
  form: (name: string) => string;
  comma: string;
  hasAbove: boolean;
  hasTrailing: boolean;
  result?: string;
  separator: string;
};

type List = { open: string; close: string; form?: Item['form'] };

type Drag = { list: List; items: Item[]; dragged: number; cursorAt: string };

const lists: List[] = [
  { open: '', close: '' },
  { open: '', close: '\n' },
  { open: '(comment\n', close: '\n)' },
  { open: '[', close: ']' },
  { open: '(foo [', close: '] :z)' },
  { open: '(let [', close: ']\nx)', form: (name) => `${name} 1` },
  { open: '{', close: '}', form: (name) => `:${name} [1\n2]` },
];

const forms: Item['form'][] = [
  (name) => `:${name}`,
  (name) => `(${name} 1)`,
  (name) => `(${name}\n[2 3])`,
  (name) => `"${name}\n; text"`,
  (name) => `(${name} \\;)`,
  (name) => `^:m ${name}`,
];

const nameOf = (index: number) => `form${index}`;

/** The item's text in the order the comments and the form come, one per line but the trailing. */
function partsOf(list: List, item: Item, index: number) {
  const name = nameOf(index);
  return {
    above: item.hasAbove ? `;; above ${name}` : '',
    form: (list.form ?? item.form)(name),
    trailing: item.hasTrailing ? `; beside ${name}` : '',
    result: item.result ? `${item.result} result ${name}` : '',
  };
}

function textOf({ list, items }: Drag): string {
  const text = items
    .map((item, index) => {
      const { above, form, trailing, result } = partsOf(list, item, index);
      const formAndComma = form + item.comma;
      const lines = [above, trailing ? `${formAndComma} ${trailing}` : formAndComma, result];
      return (index ? item.separator : '') + lines.filter((line) => line).join('\n');
    })
    .join('');
  const endsInComment = items[items.length - 1].hasTrailing || items[items.length - 1].result;
  return `${list.open}${text}${endsInComment ? '\n' : ''}${list.close}`;
}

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

const docOf = (drag: Drag) => new model.StringDocument(textOf(drag));

function withSwapped(drag: Drag, sibling: number): model.StringDocument {
  const order = drag.items.map((_, index) => index);
  [order[drag.dragged], order[sibling]] = [order[sibling], order[drag.dragged]];
  const { open, close, form } = drag.list;
  const text = order
    .map((index) => Object.values(partsOf({ open, close, form }, drag.items[index], index)))
    .map((parts) => parts.filter((part) => part).join('\n'))
    .join('\n');
  return new model.StringDocument(`${open}${text}\n${close}`);
}

const itemArbitrary: fc.Arbitrary<Item> = fc.record({
  form: fc.constantFrom(...forms),
  comma: fc.constantFrom('', '', ','),
  hasAbove: fc.boolean(),
  hasTrailing: fc.boolean(),
  result: fc.constantFrom(undefined, undefined, ';=>', ';; =>', '; ->'),
  separator: fc.constantFrom('\n', '\n', '\n\n'),
});

const dragArbitrary: fc.Arbitrary<Drag> = fc
  .record({
    list: fc.constantFrom(...lists),
    items: fc.array(itemArbitrary, 2, 4),
    dragged: fc.nat(3),
    cursorAt: fc.constantFrom('form', 'above', 'beside', 'result'),
  })
  .map((drag) => ({ ...drag, dragged: drag.dragged % drag.items.length }));

/**
 * Returns where to drag from, which is at the start of the form when it has no such comment. A
 * comment beside the end of a list of several lines is also beside the last form in the list, and
 * a drag from there moves that form, so then it is at the start of the form too.
 */
function cursorOffset(drag: Drag): number {
  const text = textOf(drag);
  const { form } = partsOf(drag.list, drag.items[drag.dragged], drag.dragged);
  const isBesideListEnd = drag.cursorAt === 'beside' && /\n.*[)\]]$/.test(form);
  const comment = text.indexOf(`${drag.cursorAt} ${nameOf(drag.dragged)}`);
  return comment < 0 || isBesideListEnd ? text.indexOf(form) : comment;
}

async function expectSwap(drag: Drag, sibling: number) {
  const doc = docOf(drag);
  const original = docOf(drag);
  const expected = withSwapped(drag, sibling);
  const [there, back] =
    sibling > drag.dragged
      ? [paredit.dragSexprForward, paredit.dragSexprBackward]
      : [paredit.dragSexprBackward, paredit.dragSexprForward];
  doc.selections = [new model.ModelEditSelection(cursorOffset(drag))];
  await there(doc);
  expectLib.expect(codeIn(doc)).toEqual(codeIn(expected));
  expectLib.expect(codeAndCommentsIn(doc)).toEqual(codeAndCommentsIn(expected));
  await back(doc);
  expectLib.expect(codeIn(doc)).toEqual(codeIn(original));
  expectLib.expect(codeAndCommentsIn(doc)).toEqual(codeAndCommentsIn(original));
}

describe('dragging forms with comments', () => {
  it('moves each form with its own comments, there and back', async () => {
    await fc.assert(
      fc.asyncProperty(dragArbitrary, async (drag) => {
        if (drag.dragged < drag.items.length - 1) {
          await expectSwap(drag, drag.dragged + 1);
        }
        if (drag.dragged > 0) {
          await expectSwap(drag, drag.dragged - 1);
        }
      }),
      { numRuns: 1000 }
    );
  });
});
