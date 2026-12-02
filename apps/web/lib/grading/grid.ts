/**
 * Keyboard movement over the gradebook grid: rows are students, columns are assessments. Only columns the caller may write
 * (`canWrite`, from the API) can hold the cursor, so movement skips the others. Pure functions, no DOM.
 */

export interface Position {
  row: number;
  col: number;
}

export type Move = "up" | "down" | "left" | "right" | "next" | "previous";

/** The move a key asks for (`Enter` goes down, shift-`Enter` up, `Tab` along the row and on to the next, shift-`Tab` back), or null for any other key. */
export function moveForKey(key: string, shift: boolean): Move | null {
  switch (key) {
    case "ArrowUp":
      return "up";
    case "ArrowDown":
      return "down";
    case "ArrowLeft":
      return "left";
    case "ArrowRight":
      return "right";
    case "Enter":
      return shift ? "up" : "down";
    case "Tab":
      return shift ? "previous" : "next";
    default:
      return null;
  }
}

/** The columns that can hold the cursor, in order. */
export const editableColumns = (writable: readonly boolean[]): number[] => writable.flatMap((w, i) => (w ? [i] : []));

/**
 * Where the cursor goes. At an edge it stays (a plain arrow never wraps), except Tab and shift-Tab, which move on to the next
 * and the previous row so the focus order stays natural; at the very first or last cell they return null so the browser may
 * leave the grid.
 */
export function moveFrom(position: Position, move: Move, rows: number, writable: readonly boolean[]): Position | null {
  const cols = editableColumns(writable);
  if (rows <= 0 || cols.length === 0) return null;
  const at = cols.indexOf(position.col);
  const here = at < 0 ? 0 : at;
  switch (move) {
    case "up":
      return position.row > 0 ? { row: position.row - 1, col: position.col } : position;
    case "down":
      return position.row < rows - 1 ? { row: position.row + 1, col: position.col } : position;
    case "left":
      return here > 0 ? { row: position.row, col: cols[here - 1]! } : position;
    case "right":
      return here < cols.length - 1 ? { row: position.row, col: cols[here + 1]! } : position;
    case "next":
      if (here < cols.length - 1) return { row: position.row, col: cols[here + 1]! };
      return position.row < rows - 1 ? { row: position.row + 1, col: cols[0]! } : null;
    case "previous":
      if (here > 0) return { row: position.row, col: cols[here - 1]! };
      return position.row > 0 ? { row: position.row - 1, col: cols[cols.length - 1]! } : null;
  }
}

/** True when the input's caret is at the start (left arrow may leave) or the end (right arrow may leave) of what is typed. */
export function caretAllowsLeave(move: Move, caret: { start: number; end: number; length: number }): boolean {
  if (move === "left") return caret.start === 0 && caret.end === 0;
  if (move === "right") return caret.start === caret.length && caret.end === caret.length;
  return true;
}

/** Pasted text (a column or a block copied from a spreadsheet) as rows of cells. A trailing empty line is dropped. */
export function parsePaste(text: string): string[][] {
  const lines = text.replace(/\r\n?/g, "\n").split("\n");
  if (lines.length > 1 && lines[lines.length - 1] === "") lines.pop();
  return lines.map((line) => line.split("\t").map((cell) => cell.trim()));
}

/**
 * Where each pasted cell lands: from the cursor, down the rows and across the writable columns. Cells that fall outside the
 * grid are dropped, not wrapped.
 */
export function pasteTargets(start: Position, block: readonly (readonly string[])[], rows: number, writable: readonly boolean[]): { row: number; col: number; text: string }[] {
  const cols = editableColumns(writable);
  const first = Math.max(0, cols.indexOf(start.col));
  const out: { row: number; col: number; text: string }[] = [];
  block.forEach((line, dy) => {
    line.forEach((text, dx) => {
      const row = start.row + dy;
      const col = cols[first + dx];
      if (row < rows && col !== undefined) out.push({ row, col, text });
    });
  });
  return out;
}
