import { EditableDocument, ModelEditRange, StringDocument, TextLine } from './model';
import type { Token } from './lexer';
import type { LispTokenCursor } from './token-cursor';

type Offset = number;
type Row = number;

/**
 * Which line comments belong to which form:
 * - The comment lines directly above a form belong to it, and so does a comment right after the
 *   opening bracket on the line above, as in `(let [;; the a`.
 * - A comment at the end of the form's line belongs to the form, with the lines that continue it.
 * - Result comments, like `;=> 3`, belong to the form above them.
 * - Other comment lines directly below a form, and aligned with it, belong to it when no form
 *   follows directly below them.
 */

const isComment = (token?: Token) => token?.type === 'comment';

const resultMarker = /^;+\s*(=+>|-+>(?=\s)|⇒|→)/;

const isResultComment = (token?: Token) => isComment(token) && resultMarker.test(token.raw);

const linesOf = (doc: EditableDocument): TextLine[] => doc.getTokenCursor(0).doc.lines;

export const rowCol = (doc: EditableDocument, offset: Offset) =>
  doc.getTokenCursor(offset).doc.getRowCol(offset);

const offsetOf = (doc: EditableDocument, row: Row, token: Token) =>
  doc.model.getOffsetForLine(row) + token.offset;

const endOfLine = (doc: EditableDocument, row: Row) =>
  doc.model.getOffsetForLine(row) + doc.model.getLineText(row).length;

/** Returns the commas right after a form or a bracket that ends at `offset`. */
export function commasAt(doc: EditableDocument, offset: Offset): string {
  const [row, col] = rowCol(doc, offset);
  return /^,*/.exec(doc.model.getLineText(row).slice(col))[0];
}

/** Returns the tokens on the line that are code or comments, from the column `col`. */
const tokensOn = (line?: TextLine, col = 0): Token[] =>
  (line?.tokens ?? []).filter(
    ({ type, offset }) => type !== 'ws' && type !== 'eol' && offset >= col
  );

const isCommentLine = (line?: TextLine) => isComment(tokensOn(line)[0]);

/** Returns true when the line is blank, starts with a closing bracket, or isn't there. */
function hasNoForm(line?: TextLine): boolean {
  const [token] = tokensOn(line);
  return !token || token.type === 'close';
}

/** Returns the comment at the end of a line that has code, and the token before the comment. */
function commentAfterCode(line?: TextLine): { before?: Token; comment?: Token } {
  const [before, comment] = tokensOn(line).slice(-2);
  return isComment(comment) ? { before, comment } : {};
}

/** Returns the comment at the end of a line with code, unless it follows an opening bracket. */
function trailingComment(line?: TextLine): Token | undefined {
  const { before, comment } = commentAfterCode(line);
  return before?.type === 'open' ? undefined : comment;
}

function openingBracketComment(line?: TextLine): Token | undefined {
  const { before, comment } = commentAfterCode(line);
  return before?.type === 'open' ? comment : undefined;
}

/**
 * Comment lines with no other lines between them, from the row `first` up to the row `end`.
 * The ones before the row `results` continue the comment at the end of the line above. The ones
 * from there up to the row `others` are result comments. Both belong to the form above.
 */
type CommentLines = { first: Row; results: Row; others: Row; end: Row };

/** Lines continue a comment when they align with it, and not with a form right below them. */
function endOfContinuation(lines: TextLine[], first: Row, end: Row): Row {
  const column = trailingComment(lines[first - 1])?.offset;
  if (column === undefined || tokensOn(lines[end])[0]?.offset === column) {
    return first;
  }
  let row = first;
  while (row < end && tokensOn(lines[row])[0].offset === column) {
    row++;
  }
  return row;
}

/**
 * Returns the row after the result's value, which can start and end on the lines below. A value
 * that isn't complete before the row `end` ends on the result's own line.
 */
function endOfResultValue(lines: TextLine[], row: Row, end: Row): Row {
  const [result, ...below] = lines.slice(row, end).map((line) => tokensOn(line)[0].raw);
  const text = [result.replace(resultMarker, ''), ...below.map((raw) => raw.replace(/^;+/, ''))];
  const cursor = new StringDocument(text.join('\n')).getTokenCursor(0);
  return row + 1 + (cursor.forwardSexp() ? cursor.line : 0);
}

/**
 * Returns the row after the result comments. A result goes on until its value is complete, and for
 * as long as the text is indented, the way Calva writes long results.
 */
function endOfResults(lines: TextLine[], first: Row, end: Row): Row {
  let row = first;
  while (row < end && isResultComment(tokensOn(lines[row])[0])) {
    const indented = `${/^;+/.exec(tokensOn(lines[row])[0].raw)[0]}   `;
    row = endOfResultValue(lines, row, end);
    while (row < end && tokensOn(lines[row])[0].raw.startsWith(indented)) {
      row++;
    }
  }
  return row;
}

/** Returns the comment lines that `row` is one of, or that end right before `row`. */
function commentLinesAt(lines: TextLine[], row: Row): CommentLines {
  let first = row;
  while (isCommentLine(lines[first - 1])) {
    first--;
  }
  let end = row;
  while (isCommentLine(lines[end])) {
    end++;
  }
  if (openingBracketComment(lines[first - 1])) {
    return { first, results: first, others: first, end };
  }
  const results = endOfContinuation(lines, first, end);
  return { first, results, others: endOfResults(lines, results, end), end };
}

/** Returns where the form that starts at `start` starts with its comments. */
export function startWithComments(doc: EditableDocument, start: Offset): Offset {
  const lines = linesOf(doc);
  const [row, col] = rowCol(doc, start);
  if (tokensOn(lines[row])[0].offset < col) {
    return start;
  }
  const { first, others } = commentLinesAt(lines, row);
  const bracketComment = openingBracketComment(lines[first - 1]);
  if (bracketComment) {
    return offsetOf(doc, first - 1, bracketComment);
  }
  return others < row ? offsetOf(doc, others, tokensOn(lines[others])[0]) : start;
}

/** Where a form ends with its comments. Each end includes the ones before it. */
export type EndsWithComments = {
  /** With the comment at the end of the form's line. */
  trailing: Offset;
  /** With the result comments below the form. */
  results: Offset;
  /** With the other comment lines below the form. */
  below: Offset;
  isTrailingResult: boolean;
};

/** Returns the row after the comments in `rows` that belong to a form above, in `column`. */
function endOfCommentsBelow(lines: TextLine[], rows: CommentLines, column: number): Row {
  const [firstOther] = tokensOn(lines[rows.others]);
  return firstOther?.offset === column && hasNoForm(lines[rows.end]) ? rows.end : rows.others;
}

export function endsWithComments(
  doc: EditableDocument,
  [start, end]: ModelEditRange
): EndsWithComments {
  const lines = linesOf(doc);
  const [row, col] = rowCol(doc, end);
  const [next] = tokensOn(lines[row], col);
  if (next && !isComment(next)) {
    return { trailing: end, results: end, below: end, isTrailingResult: false };
  }
  const rows = commentLinesAt(lines, row + 1);
  const trailing = next ? endOfLine(doc, rows.results - 1) : end;
  const results = rows.others > rows.results ? endOfLine(doc, rows.others - 1) : trailing;
  const belowRow = endOfCommentsBelow(lines, rows, rowCol(doc, start)[1]);
  return {
    trailing,
    results,
    below: belowRow > rows.others ? endOfLine(doc, belowRow - 1) : results,
    isTrailingResult: isResultComment(next),
  };
}

/** Returns true when no form is on the line below `offset`. */
export const hasNoFormBelow = (doc: EditableDocument, offset: Offset) =>
  hasNoForm(linesOf(doc)[rowCol(doc, offset)[0] + 1]);

/** What follows a form on its line. */
export type RestOfLine = {
  hasCode: boolean;
  /** The closing brackets, and commas right after them, when no other code follows the form. */
  brackets: string;
  /** Where the brackets end, or else where the code starts. */
  end: Offset;
  /** The end of a comment after the brackets that belongs to the form. */
  commentEnd?: Offset;
  /** True when the comment after the brackets belongs to the list they close. */
  isListComment: boolean;
};

export function restOfLine(doc: EditableDocument, formEnd: Offset): RestOfLine {
  const lines = linesOf(doc);
  const [row, col] = rowCol(doc, formEnd);
  const tokens = tokensOn(lines[row], col);
  const code = tokens.filter((token) => !isComment(token));
  const rest = { hasCode: code.length > 0, brackets: '', isListComment: false };
  if (!rest.hasCode) {
    return { ...rest, end: formEnd };
  }
  const start = offsetOf(doc, row, code[0]);
  if (code.some(({ type }) => type !== 'close')) {
    return { ...rest, end: start };
  }
  const bracketsEnd = offsetOf(doc, row, code[code.length - 1]) + 1;
  const end = bracketsEnd + commasAt(doc, bracketsEnd).length;
  const comment = tokens.find(isComment);
  const isListComment = isResultComment(comment);
  return {
    ...rest,
    brackets: doc.model.getText(start, end),
    end,
    commentEnd:
      comment && !isListComment
        ? endOfLine(doc, commentLinesAt(lines, row + 1).results - 1)
        : undefined,
    isListComment,
  };
}

/**
 * Returns where the code before `offset` on its line ends, if a comment at `offset` would be a
 * trailing comment.
 */
export function endOfCodeBefore(doc: EditableDocument, offset: Offset): Offset | undefined {
  const cursor = doc.getTokenCursor(offset);
  const { line } = cursor;
  cursor.backwardWhitespace(false);
  const isAfterCode = cursor.line === line && !['open', 'eol'].includes(cursor.getPrevToken().type);
  return isAfterCode ? cursor.offsetStart : undefined;
}

/** Returns true at the function position of a call, such as at `do` and `:require`. */
export const isAtFunction = (cursor: LispTokenCursor) =>
  ['id', 'kw'].includes(cursor.getToken().type) && /^#?\($/.test(cursor.getPrevToken().raw);

/** Returns the start of the form before the cursor, unless it is the function of a call. */
function moveToFormBefore(cursor: LispTokenCursor): Offset | null {
  return cursor.backwardSexp() && !isAtFunction(cursor) ? cursor.offsetStart : null;
}

function firstFormOn(doc: EditableDocument, row: Row): Offset | null {
  const line = linesOf(doc)[row];
  return hasNoForm(line) ? null : offsetOf(doc, row, tokensOn(line)[0]);
}

/** Moves the cursor from after a list to after the last form in it, if that is on the same line. */
function moveIntoList(cursor: LispTokenCursor): boolean {
  const inside = cursor.clone();
  const isAfterList = /^[)\]}]$/.test(cursor.getPrevToken().raw);
  if (!isAfterList || !inside.backwardDownList()) {
    return false;
  }
  inside.backwardWhitespace();
  if (inside.line < cursor.line || inside.getPrevToken().type === 'open') {
    return false;
  }
  cursor.set(inside);
  return true;
}

/**
 * A comment after closing brackets belongs to the last form that starts on the comment's line,
 * unless it is a result comment, which belongs to the list that the last bracket closes.
 */
function ownerOfTrailingComment(doc: EditableDocument, row: Row, comment: Token): Offset | null {
  const formEnd = doc.getTokenCursor(offsetOf(doc, row, comment));
  formEnd.backwardWhitespace();
  const form = formEnd.clone();
  let owner = moveToFormBefore(form);
  if (isResultComment(comment)) {
    return owner;
  }
  while (form.line < row && moveIntoList(formEnd)) {
    form.set(formEnd);
    owner = moveToFormBefore(form);
  }
  return owner;
}

function ownerOfCommentAfterCode(doc: EditableDocument, row: Row): Offset | null {
  const lines = linesOf(doc);
  const comment = trailingComment(lines[row]);
  return comment
    ? ownerOfTrailingComment(doc, row, comment)
    : firstFormOn(doc, commentLinesAt(lines, row + 1).end);
}

function ownerOfCommentLine(doc: EditableDocument, row: Row): Offset | null {
  const lines = linesOf(doc);
  const { first, results, others, end } = commentLinesAt(lines, row);
  if (row < results) {
    return ownerOfCommentAfterCode(doc, first - 1);
  }
  return row < others || hasNoForm(lines[end])
    ? moveToFormBefore(doc.getTokenCursor(doc.model.getOffsetForLine(first)))
    : firstFormOn(doc, end);
}

/** Returns the start of the comment that `offset` is in the indentation of, or else `offset`. */
export function skipIndentationOfComment(doc: EditableDocument, offset: Offset): Offset {
  const [row, col] = rowCol(doc, offset);
  const [token] = tokensOn(linesOf(doc)[row]);
  return isComment(token) && col < token.offset ? offsetOf(doc, row, token) : offset;
}

/**
 * Returns the start of the only form that the comment at `offset` can belong to, `null` when there
 * is no such form, and `undefined` when there is no comment at `offset`.
 */
export function ownerOfCommentAt(doc: EditableDocument, offset: Offset): Offset | null | undefined {
  const [row, col] = rowCol(doc, offset);
  const tokens = tokensOn(linesOf(doc)[row]);
  if (isComment(tokens[0])) {
    return ownerOfCommentLine(doc, row);
  }
  return tokens.some((token) => isComment(token) && token.offset < col)
    ? ownerOfCommentAfterCode(doc, row)
    : undefined;
}

/**
 * Returns the row of the comment line at `offset`. For a comment after an opening bracket it is the
 * row below.
 */
function rowOfCommentLines(doc: EditableDocument, offset: Offset): Row | undefined {
  const [row, col] = rowCol(doc, offset);
  const line = linesOf(doc)[row];
  if (isCommentLine(line)) {
    return row;
  }
  return openingBracketComment(line)?.offset < col ? row + 1 : undefined;
}

/**
 * Returns the comment lines at `offset`, when no form is right below them, and they don't continue
 * a comment or a result above them. A comment after an opening bracket is one of the lines.
 */
export function commentLinesWithNoFormBelow(
  doc: EditableDocument,
  offset: Offset
): ModelEditRange | undefined {
  const lines = linesOf(doc);
  const row = rowOfCommentLines(doc, offset);
  if (row === undefined) {
    return undefined;
  }
  const { first, others, end } = commentLinesAt(lines, row);
  if (row < others || !hasNoForm(lines[end])) {
    return undefined;
  }
  const bracketComment = openingBracketComment(lines[first - 1]);
  const start = bracketComment
    ? offsetOf(doc, first - 1, bracketComment)
    : offsetOf(doc, others, tokensOn(lines[others])[0]);
  return [start, endOfLine(doc, end - 1)];
}
