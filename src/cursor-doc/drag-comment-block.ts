import { EditableDocument, ModelEdit, ModelEditRange, ModelEditSelection } from './model';
import {
  commasAt,
  commentLinesWithNoFormBelow,
  endsWithComments,
  isAtFunction,
  restOfLine,
  rowCol,
  startWithComments,
} from './attached-comments';
import { copy, Piece, textOf, withTrailing } from './swap-forms';

type Direction = 'backward' | 'forward';

/** Returns the form next to a range, or the pair in a list of pairs. */
export type SiblingOf = (direction: Direction, range: ModelEditRange) => ModelEditRange | undefined;

/** A comment block, or the forms on a line with the comments that belong to them. */
type Item = {
  range: ModelEditRange;
  isBlock: boolean;
  /** True when one of the forms is the function of a call. A comment block stays below it. */
  hasFunction: boolean;
  /** The column where a comment right below would belong to the last form. */
  commentColumn?: number;
  /** True when the item's last comment would belong to a form right below it. */
  endsWithCommentBelow: boolean;
};

const blockItem = (range: ModelEditRange): Item => ({
  range,
  isBlock: true,
  hasFunction: false,
  endsWithCommentBelow: false,
});

/** Stands in for code that isn't understood, like some forms with metadata. */
const unknownItem: Item = {
  range: [0, 0],
  isBlock: false,
  hasFunction: false,
  endsWithCommentBelow: true,
};

const columnOf = (doc: EditableDocument, offset: number) => rowCol(doc, offset)[1];

const isFunction = (doc: EditableDocument, [start]: ModelEditRange) =>
  isAtFunction(doc.getTokenCursor(start));

/** Returns the range of the comment lines at `offset`, when they belong to no form. */
export function commentBlockAt(
  doc: EditableDocument,
  offset: number,
  siblingOf: SiblingOf
): ModelEditRange | undefined {
  const block = commentLinesWithNoFormBelow(doc, offset);
  const above = block && siblingOf('backward', block);
  if (!above || isFunction(doc, above)) {
    return block;
  }
  return endsWithComments(doc, above).below < block[1] ? block : undefined;
}

/** Returns the end of the form at `end`, or of the form after it when metadata ends at `end`. */
function endAfterMetadata(doc: EditableDocument, end: number): number {
  const before = doc.getTokenCursor(end);
  before.backwardSexp();
  const after = doc.getTokenCursor(end);
  return before.tokenBeginsMetadata() && after.forwardSexp()
    ? endAfterMetadata(doc, after.offsetStart)
    : end;
}

/**
 * Returns a `siblingOf` that has metadata together with the form it belongs to. In a list of pairs,
 * the metadata counts as a form, and there is no sibling when that cuts a pair short.
 */
const withMetadata =
  (doc: EditableDocument, siblingOf: SiblingOf): SiblingOf =>
  (direction, range) => {
    const sibling = siblingOf(direction, range);
    if (!sibling) {
      return undefined;
    }
    const [start, siblingEnd] = sibling;
    const end = endAfterMetadata(doc, siblingEnd);
    const isWhole = end === siblingEnd || doc.getTokenCursor(start).tokenBeginsMetadata();
    return isWhole ? [start, end] : undefined;
  };

/** Returns the forms on the line of `range`, on one side of it, with the nearest one first. */
function othersOnLine(
  doc: EditableDocument,
  direction: Direction,
  range: ModelEditRange,
  siblingOf: SiblingOf
): ModelEditRange[] {
  const next = siblingOf(direction, range);
  if (!next) {
    return [];
  }
  const [left, right] = direction === 'forward' ? [range, next] : [next, range];
  const isOnLine = rowCol(doc, left[1])[0] === rowCol(doc, right[0])[0];
  return isOnLine ? [next, ...othersOnLine(doc, direction, next, siblingOf)] : [];
}

/** Returns the forms on the line next to `range`. */
function formsBeside(
  doc: EditableDocument,
  direction: Direction,
  range: ModelEditRange,
  siblingOf: SiblingOf
): Item | undefined {
  const nearest = siblingOf(direction, range);
  if (!nearest) {
    return undefined;
  }
  const others = othersOnLine(doc, direction, nearest, siblingOf);
  const forms = direction === 'forward' ? [nearest, ...others] : [...others.reverse(), nearest];
  const first = forms[0];
  const last = forms[forms.length - 1];
  const { below, results } = endsWithComments(doc, last);
  const isLastFunction = isFunction(doc, last);
  return {
    range: [startWithComments(doc, first[0]), below + commasAt(doc, below).length],
    isBlock: false,
    hasFunction: isFunction(doc, first),
    commentColumn: isLastFunction ? undefined : columnOf(doc, last[0]),
    endsWithCommentBelow: below > results && !isLastFunction,
  };
}

/** Returns the offset in the comment next to `range`, when a comment is what is next to it. */
function commentBeside(
  doc: EditableDocument,
  direction: Direction,
  [start, end]: ModelEditRange
): number | undefined {
  const cursor = doc.getTokenCursor(direction === 'backward' ? start : end);
  if (direction === 'backward') {
    cursor.backwardWhitespace(false);
    cursor.previous();
  } else {
    cursor.forwardWhitespace(false);
  }
  const isBeside = cursor.offsetStart < start || end <= cursor.offsetStart;
  return isBeside && cursor.getToken().type === 'comment' ? cursor.offsetStart + 1 : undefined;
}

/** Returns the comment block next to `range`, or else the forms on the line next to it. */
function itemBeside(
  doc: EditableDocument,
  direction: Direction,
  range: ModelEditRange,
  siblingOf: SiblingOf
): Item | undefined {
  const comment = commentBeside(doc, direction, range);
  const block = comment !== undefined && commentBlockAt(doc, comment, siblingOf);
  return block ? blockItem(block) : formsBeside(doc, direction, range, siblingOf);
}

const isAtStart = (doc: EditableDocument, offset: number) =>
  offset === 0 || doc.getTokenCursor(offset).getPrevToken().type === 'open';

function isAtEnd(doc: EditableDocument, offset: number): boolean {
  const cursor = doc.getTokenCursor(offset);
  return cursor.atEnd() || cursor.getToken().type === 'close';
}

/** Returns the items above and below two items. At that end of a list there is none. */
function itemsAround(
  doc: EditableDocument,
  [first, second]: Item[],
  [start, end]: ModelEditRange,
  siblingOf: SiblingOf
): Item[] {
  return [
    isAtStart(doc, start)
      ? undefined
      : itemBeside(doc, 'backward', first.range, siblingOf) ?? unknownItem,
    isAtEnd(doc, end)
      ? undefined
      : itemBeside(doc, 'forward', second.range, siblingOf) ?? unknownItem,
  ];
}

/** Returns the gaps before, between, and after two items. Commas stay with the form before them. */
function gapsAround(
  doc: EditableDocument,
  [firstStart, firstEnd]: ModelEditRange,
  [secondStart, secondEnd]: ModelEditRange
): ModelEditRange[] {
  const before = doc.getTokenCursor(firstStart);
  before.backwardWhitespace(false);
  const after = doc.getTokenCursor(secondEnd);
  after.forwardWhitespace(false);
  return [
    [before.offsetStart + commasAt(doc, before.offsetStart).length, firstStart],
    [firstEnd, secondStart],
    [secondEnd, after.offsetStart],
  ];
}

/**
 * Returns true when nothing but whitespace is in the gaps, and `above` and `below`, if any, are on
 * other lines than the two items. The `#!` line of a script is always first.
 */
function canChangePlaces(
  doc: EditableDocument,
  gaps: ModelEditRange[],
  above: Item | undefined,
  below: Item | undefined
): boolean {
  const [before, between, after] = gaps.map((gap) => doc.model.getText(...gap));
  const isScriptStart = gaps[0][0] === 0 && doc.model.getText(0, 2) === '#!';
  return (
    !isScriptStart &&
    !/\S/.test(before + between + after) &&
    (!above || before.includes('\n')) &&
    (!below || after.includes('\n'))
  );
}

/** Returns true when it takes a blank line to keep a comment block from belonging to a form. */
function needsBlankLine(doc: EditableDocument, above: Item, below: Item): boolean {
  return above.hasFunction && below.isBlock
    ? above.commentColumn === columnOf(doc, below.range[0])
    : above.isBlock || above.endsWithCommentBelow || below.isBlock;
}

function lineBreaksBetween(
  doc: EditableDocument,
  above: Item | undefined,
  count: number,
  below: Item | undefined
): number {
  return above && below && needsBlankLine(doc, above, below) ? Math.max(2, count) : count;
}

/**
 * Returns the numbers of line breaks around and between `first` and `second` when they have changed
 * places. The blank lines around the comment block move with it, except at the ends of a list and
 * below the function of a call.
 */
function lineBreaksAfterDrag(
  doc: EditableDocument,
  direction: Direction,
  [above, first, second, below]: Item[],
  counts: number[]
): number[] {
  const [before, between, after] = counts;
  const moved = direction === 'forward' ? [after, before, between] : [between, after, before];
  const isInside = above && !above.hasFunction && below;
  const [newBefore, newBetween, newAfter] = isInside ? moved : counts;
  return [
    lineBreaksBetween(doc, above, newBefore, second),
    lineBreaksBetween(doc, second, newBetween, first),
    lineBreaksBetween(doc, first, newAfter, below),
  ];
}

/**
 * Returns the text of `item` after the drag, the closing brackets that go last in the edit, and
 * where the edit ends. A comment after the closing brackets that belongs to the last form goes with
 * the form.
 */
function movedItem(doc: EditableDocument, item: Item, end: number) {
  const text = [copy(doc, ...item.range)];
  const rest = restOfLine(doc, item.range[1]);
  if (rest.commentEnd === undefined) {
    return { text, brackets: '', end };
  }
  const comment: ModelEditRange = [rest.end, rest.commentEnd];
  return {
    text: withTrailing(doc, text, comment, columnOf(doc, item.range[0])),
    brackets: rest.brackets,
    end: rest.commentEnd,
  };
}

/** Returns `count` line breaks, and then the indentation to the column of `offset`. */
function lineBreaks(doc: EditableDocument, count: number, offset: number): Piece {
  const [row, column] = rowCol(doc, offset);
  const indentation = doc.model.getLineText(row).slice(0, column).replace(/\S/g, ' ');
  return {
    text: count ? doc.model.lineEnding.repeat(count) + indentation : '',
  };
}

/**
 * Drags the comment block past the comment block next to it, or past the forms on the line next to
 * it. The code stays as it is, and the blank lines around the block move with it.
 */
export function dragCommentBlock(
  doc: EditableDocument,
  direction: Direction,
  { range, offset }: { range: ModelEditRange; offset: number },
  siblingOf: SiblingOf
) {
  const formOf = withMetadata(doc, siblingOf);
  const item = itemBeside(doc, direction, range, formOf);
  if (!item || item.hasFunction) {
    return;
  }
  const isForward = direction === 'forward';
  const [first, second] = isForward ? [blockItem(range), item] : [item, blockItem(range)];
  const gaps = gapsAround(doc, first.range, second.range);
  const [[start], , [, end]] = gaps;
  const [above, below] = itemsAround(doc, [first, second], [start, end], formOf);
  if (!canChangePlaces(doc, gaps, above, below)) {
    return;
  }
  const [before, between, after] = lineBreaksAfterDrag(
    doc,
    direction,
    [above, first, second, below],
    gaps.map(([start, end]) => rowCol(doc, end)[0] - rowCol(doc, start)[0])
  );
  const moved = movedItem(doc, item, end);
  const block = copy(doc, ...range);
  const [newFirst, newSecond] = isForward ? [moved.text, [block]] : [[block], moved.text];
  const isBeforeBracket = after === 0 && !doc.getTokenCursor(end).atEnd();
  const pieces = [
    lineBreaks(doc, before, second.range[0]),
    ...newFirst,
    lineBreaks(doc, between, first.range[0]),
    ...newSecond,
    isBeforeBracket ? lineBreaks(doc, 1, item.range[0]) : lineBreaks(doc, after, end),
    { text: moved.brackets },
  ];
  const blockStart = start + textOf(pieces.slice(0, pieces.indexOf(block))).length;
  return doc.model.edit([new ModelEdit('changeRange', [start, moved.end, textOf(pieces)])], {
    selections: [new ModelEditSelection(blockStart + offset - range[0])],
  });
}
