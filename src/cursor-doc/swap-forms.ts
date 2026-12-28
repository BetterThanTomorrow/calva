import { EditableDocument, ModelEdit, ModelEditRange } from './model';
import {
  commasAt,
  endOfCodeBefore,
  endsWithComments,
  EndsWithComments,
  hasNoFormBelow,
  restOfLine,
  RestOfLine,
  rowCol,
  startWithComments,
} from './attached-comments';

/** Text for an edit. `from` is the offset it is copied from, when it is in the document. */
export type Piece = { text: string; from?: number };

/** Two ranges of the document, and the text they are replaced with. */
type Swap = {
  left: ModelEditRange;
  right: ModelEditRange;
  newLeft: Piece[];
  newRight: Piece[];
};

export const copy = (doc: EditableDocument, start: number, end: number): Piece => ({
  text: doc.model.getText(start, end),
  from: start,
});

export const textOf = (pieces: Piece[]) => pieces.map(({ text }) => text).join('');

/** Returns the column after `pieces`, when they start in the column `start`. */
function columnAfter(pieces: Piece[], start: number): number {
  const text = textOf(pieces);
  const lineStart = text.lastIndexOf('\n') + 1;
  return text.length - lineStart + (lineStart ? 0 : start);
}

/**
 * Copies the comment at the end of a line, from the end of the code before it, to `column`. The
 * lines that continue the comment move sideways with it, and so stay aligned with it.
 */
function copyTrailing(
  doc: EditableDocument,
  [start, end]: ModelEditRange,
  column: number
): Piece[] {
  const [row, col] = rowCol(doc, start);
  const [endRow] = rowCol(doc, end);
  const added = { text: ' '.repeat(Math.max(0, column - col)) };
  const removed = Math.max(0, col - column);
  const pieces: Piece[] = [];
  let lineStart = start;
  for (let next = row + 1; next <= endRow; next++) {
    const nextStart = doc.model.getOffsetForLine(next);
    pieces.push(copy(doc, lineStart, nextStart), added);
    lineStart = nextStart + removed;
  }
  return [...pieces, copy(doc, lineStart, end)];
}

/**
 * Returns where the two forms end with the comments that move with them. The comment lines below a
 * form stay where they are if they would end up directly above another form, and so belong to that.
 */
function endsOfSwap(
  doc: EditableDocument,
  leftEnds: EndsWithComments,
  rightEnds: EndsWithComments
): [leftEnd: number, rightEnd: number] {
  const rightEnd = hasNoFormBelow(doc, leftEnds.below) ? rightEnds.below : rightEnds.results;
  const { brackets, hasCode } = restOfLine(doc, rightEnd);
  const hasNoFormAfter = hasCode ? brackets !== '' : hasNoFormBelow(doc, rightEnd);
  return [hasNoFormAfter ? leftEnds.below : leftEnds.results, rightEnd];
}

/** A form that is swapped, with the comments that move with it. */
type MovingForm = {
  /** From the start of the comments before the form to the end of the form. */
  form: ModelEditRange;
  /** Where the form itself starts on its line. */
  column: number;
  /** Commas right after the form. They stay in their place, like other whitespace. */
  commas: string;
  /** The comment at the end of the form's line. An empty range when there is none. */
  trailing: ModelEditRange;
  /** The comment lines below the form. An empty range when there are none. */
  below: ModelEditRange;
  startsWithComment: boolean;
  /** True when the only comment after the form can as well be after closing brackets. */
  canFollowBrackets: boolean;
};

function movingForm(
  doc: EditableDocument,
  [start, end]: ModelEditRange,
  ends: EndsWithComments,
  commentsEnd: number
): MovingForm {
  const commas = commasAt(doc, end);
  const trailingStart = end + commas.length;
  const trailingEnd = Math.max(trailingStart, ends.trailing);
  const startWithComment = startWithComments(doc, start);
  return {
    form: [startWithComment, end],
    column: rowCol(doc, start)[1],
    commas,
    trailing: [trailingStart, trailingEnd],
    below: [trailingEnd, Math.max(trailingEnd, commentsEnd)],
    startsWithComment: startWithComment < start,
    canFollowBrackets: commentsEnd === ends.trailing && !ends.isTrailingResult,
  };
}

function movingForms(
  doc: EditableDocument,
  leftForm: ModelEditRange,
  rightForm: ModelEditRange
): [left: MovingForm, right: MovingForm] {
  const leftEnds = endsWithComments(doc, leftForm);
  const rightEnds = endsWithComments(doc, rightForm);
  const [leftEnd, rightEnd] = endsOfSwap(doc, leftEnds, rightEnds);
  return [
    movingForm(doc, leftForm, leftEnds, leftEnd),
    movingForm(doc, rightForm, rightEnds, rightEnd),
  ];
}

const hasCommentsAfter = ({ trailing, below }: MovingForm) => trailing[0] < below[1];

/** Returns `pieces` for a place that starts in the column `start`, with the comment after them. */
export const withTrailing = (
  doc: EditableDocument,
  pieces: Piece[],
  trailing: ModelEditRange,
  start: number
): Piece[] => [...pieces, ...copyTrailing(doc, trailing, columnAfter(pieces, start))];

const lineBreak = (doc: EditableDocument, column: number): Piece => ({
  text: doc.model.lineEnding + ' '.repeat(column),
});

/**
 * Returns the text that replaces the right form and the closing brackets after it. Code and closing
 * brackets don't end up in a comment.
 */
function leftFormInRightPlace(
  doc: EditableDocument,
  left: MovingForm,
  right: MovingForm,
  { hasCode, brackets, isListComment }: RestOfLine
): Piece[] {
  const start = rowCol(doc, right.form[0])[1];
  const form = [copy(doc, ...left.form), { text: right.commas }];
  const withComments = [...withTrailing(doc, form, left.trailing, start), copy(doc, ...left.below)];
  if (!hasCode || !hasCommentsAfter(left)) {
    return [...withComments, { text: brackets }];
  }
  return brackets && left.canFollowBrackets && !isListComment
    ? withTrailing(doc, [...form, { text: brackets }], left.trailing, start)
    : [...withComments, lineBreak(doc, right.column), { text: brackets }];
}

function swapWithComments(
  doc: EditableDocument,
  leftForm: ModelEditRange,
  rightForm: ModelEditRange
): Swap {
  const [left, right] = movingForms(doc, leftForm, rightForm);
  const codeEnd = right.startsWithComment ? endOfCodeBefore(doc, left.form[0]) : undefined;
  const leftStart = codeEnd ?? left.form[0];
  const rightEnd = right.below[1];
  const rest = restOfLine(doc, rightEnd);
  const trailing: ModelEditRange = rest.commentEnd ? [rest.end, rest.commentEnd] : right.trailing;
  const changesRest = hasCommentsAfter(left) || rest.commentEnd !== undefined;
  const newLeft = [
    ...(codeEnd === undefined ? [] : [lineBreak(doc, right.column)]),
    copy(doc, ...right.form),
    { text: left.commas },
  ];
  return {
    left: [leftStart, left.below[1]],
    right: [right.form[0], changesRest ? rest.commentEnd ?? rest.end : rightEnd],
    newLeft: [
      ...withTrailing(doc, newLeft, trailing, rowCol(doc, leftStart)[1]),
      copy(doc, ...right.below),
    ],
    newRight: changesRest
      ? leftFormInRightPlace(doc, left, right, rest)
      : [copy(doc, ...left.form), { text: right.commas }],
  };
}

const swapWithoutComments = (
  doc: EditableDocument,
  left: ModelEditRange,
  right: ModelEditRange
): Swap => ({
  left,
  right,
  newLeft: [copy(doc, ...right)],
  newRight: [copy(doc, ...left)],
});

/** Returns where in the text of `pieces` the document's `offset` is, if it is there. */
function positionIn(pieces: Piece[], offset: number): number | undefined {
  const index = pieces.findIndex(
    ({ text, from }) => from <= offset && offset <= from + text.length
  );
  return index < 0
    ? undefined
    : textOf(pieces.slice(0, index)).length + offset - pieces[index].from;
}

/**
 * Returns the edits that swap a form with its sibling, each with the comments that belong to it.
 * Forms on the same line swap without the line's comments. `formStart` is where the form ends up.
 * `position` is where `offset` ends up, and `undefined` when `offset` doesn't move with the form.
 */
export function swapForms(
  doc: EditableDocument,
  form: ModelEditRange,
  sibling: ModelEditRange,
  offset: number
): { edits: ModelEdit<'changeRange'>[]; formStart: number; position?: number } {
  const movesLeft = sibling[0] < form[0];
  const [leftForm, rightForm] = movesLeft ? [sibling, form] : [form, sibling];
  const isOnOneLine = rowCol(doc, leftForm[1])[0] === rowCol(doc, rightForm[0])[0];
  const { left, right, newLeft, newRight } = isOnOneLine
    ? swapWithoutComments(doc, leftForm, rightForm)
    : swapWithComments(doc, leftForm, rightForm);
  const newRightStart = right[0] + textOf(newLeft).length - (left[1] - left[0]);
  const [pieces, start] = movesLeft ? [newLeft, left[0]] : [newRight, newRightStart];
  const position = positionIn(pieces, offset);
  return {
    edits: [
      new ModelEdit('changeRange', [...right, textOf(newRight)]),
      new ModelEdit('changeRange', [...left, textOf(newLeft)]),
    ],
    formStart: start + positionIn(pieces, form[0]),
    position: position === undefined ? undefined : start + position,
  };
}
