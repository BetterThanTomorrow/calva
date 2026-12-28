import { EditableDocument, ModelEdit, ModelEditRange } from './model';
import {
  endOfCodeBefore,
  endsWithComments,
  EndsWithComments,
  hasNoFormBelow,
  restOfLine,
  RestOfLine,
  startWithComments,
} from './attached-comments';

/** Text for an edit. `from` is the offset it is copied from, when it is in the document. */
type Piece = { text: string; from?: number };

/** Two ranges of the document, and the text they are replaced with. */
type Swap = {
  left: ModelEditRange;
  right: ModelEditRange;
  newLeft: Piece[];
  newRight: Piece[];
};

const copy = (doc: EditableDocument, start: number, end: number): Piece => ({
  text: doc.model.getText(start, end),
  from: start,
});

const textOf = (pieces: Piece[]) => pieces.map(({ text }) => text).join('');

const rowCol = (doc: EditableDocument, offset: number) =>
  doc.getTokenCursor(offset).doc.getRowCol(offset);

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

const hasRange = ([start, end]: ModelEditRange) => start < end;

/** A form that is swapped, with the comments that move with it. */
type MovingForm = {
  /** From the start of the comments before the form to the end of the form. */
  form: ModelEditRange;
  /** Commas right after the form. They stay in their place, like other whitespace. */
  commas: string;
  /** The comments after the form. An empty range when there are none. */
  comments: ModelEditRange;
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
  const [row, col] = rowCol(doc, end);
  const [commas] = /^,*/.exec(doc.model.getLineText(row).slice(col));
  const commentsStart = end + commas.length;
  const startWithComment = startWithComments(doc, start);
  return {
    form: [startWithComment, end],
    commas,
    comments: [commentsStart, Math.max(commentsStart, commentsEnd)],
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

/**
 * Returns the comments after the left form, and the closing brackets, for the right form's place.
 * Code and closing brackets don't end up in a comment.
 */
function commentsAndBrackets(
  doc: EditableDocument,
  { comments, canFollowBrackets }: MovingForm,
  { hasCode, brackets, isListComment }: RestOfLine,
  lineBreak: Piece
): Piece[] {
  if (!hasRange(comments) || !hasCode) {
    return [copy(doc, ...comments), { text: brackets }];
  }
  return brackets && canFollowBrackets && !isListComment
    ? [{ text: brackets }, copy(doc, ...comments)]
    : [copy(doc, ...comments), lineBreak, { text: brackets }];
}

function swapWithComments(
  doc: EditableDocument,
  leftForm: ModelEditRange,
  rightForm: ModelEditRange
): Swap {
  const [left, right] = movingForms(doc, leftForm, rightForm);
  const lineBreak = { text: doc.model.lineEnding + ' '.repeat(rowCol(doc, rightForm[0])[1]) };
  const codeEnd = right.startsWithComment ? endOfCodeBefore(doc, left.form[0]) : undefined;
  const rest = restOfLine(doc, right.comments[1]);
  const restComment = rest.commentEnd ? [copy(doc, rest.end, rest.commentEnd)] : [];
  const changesRest = hasRange(left.comments) || restComment.length > 0;
  return {
    left: [codeEnd ?? left.form[0], left.comments[1]],
    right: [right.form[0], changesRest ? rest.commentEnd ?? rest.end : right.comments[1]],
    newLeft: [
      ...(codeEnd === undefined ? [] : [lineBreak]),
      copy(doc, ...right.form),
      { text: left.commas },
      copy(doc, ...right.comments),
      ...restComment,
    ],
    newRight: [
      copy(doc, ...left.form),
      { text: right.commas },
      ...(changesRest ? commentsAndBrackets(doc, left, rest, lineBreak) : []),
    ],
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
