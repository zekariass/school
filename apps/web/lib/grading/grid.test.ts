import { describe, expect, it } from "vitest";
import { caretAllowsLeave, editableColumns, moveForKey, moveFrom, parsePaste, pasteTargets } from "./grid";

describe("which move a key asks for", () => {
  it("maps arrows, Enter and Tab", () => {
    expect(moveForKey("ArrowDown", false)).toBe("down");
    expect(moveForKey("ArrowUp", false)).toBe("up");
    expect(moveForKey("ArrowLeft", false)).toBe("left");
    expect(moveForKey("ArrowRight", false)).toBe("right");
    expect(moveForKey("Enter", false)).toBe("down");
    expect(moveForKey("Enter", true)).toBe("up");
    expect(moveForKey("Tab", false)).toBe("next");
    expect(moveForKey("Tab", true)).toBe("previous");
    expect(moveForKey("a", false)).toBeNull();
    expect(moveForKey("1", false)).toBeNull();
  });
});

describe("moving over the grid", () => {
  const all = [true, true, true];

  it("moves one cell and stays at the edge", () => {
    expect(moveFrom({ row: 1, col: 1 }, "down", 3, all)).toEqual({ row: 2, col: 1 });
    expect(moveFrom({ row: 2, col: 1 }, "down", 3, all)).toEqual({ row: 2, col: 1 });
    expect(moveFrom({ row: 0, col: 1 }, "up", 3, all)).toEqual({ row: 0, col: 1 });
    expect(moveFrom({ row: 1, col: 0 }, "left", 3, all)).toEqual({ row: 1, col: 0 });
    expect(moveFrom({ row: 1, col: 2 }, "right", 3, all)).toEqual({ row: 1, col: 2 });
    expect(moveFrom({ row: 1, col: 0 }, "right", 3, all)).toEqual({ row: 1, col: 1 });
  });

  it("skips columns the caller may not edit", () => {
    const writable = [true, false, true];
    expect(editableColumns(writable)).toEqual([0, 2]);
    expect(moveFrom({ row: 0, col: 0 }, "right", 2, writable)).toEqual({ row: 0, col: 2 });
    expect(moveFrom({ row: 0, col: 2 }, "left", 2, writable)).toEqual({ row: 0, col: 0 });
    expect(moveFrom({ row: 0, col: 0 }, "next", 2, writable)).toEqual({ row: 0, col: 2 });
  });

  it("goes on to the next row with Tab and back with shift-Tab, and lets the browser out at both ends", () => {
    expect(moveFrom({ row: 0, col: 2 }, "next", 3, all)).toEqual({ row: 1, col: 0 });
    expect(moveFrom({ row: 1, col: 0 }, "previous", 3, all)).toEqual({ row: 0, col: 2 });
    expect(moveFrom({ row: 2, col: 2 }, "next", 3, all)).toBeNull();
    expect(moveFrom({ row: 0, col: 0 }, "previous", 3, all)).toBeNull();
  });

  it("has nowhere to go without rows or editable columns", () => {
    expect(moveFrom({ row: 0, col: 0 }, "down", 0, all)).toBeNull();
    expect(moveFrom({ row: 0, col: 0 }, "down", 2, [false, false])).toBeNull();
  });

  it("lets the arrows leave a cell only at the edge of what is typed", () => {
    expect(caretAllowsLeave("left", { start: 0, end: 0, length: 3 })).toBe(true);
    expect(caretAllowsLeave("left", { start: 2, end: 2, length: 3 })).toBe(false);
    expect(caretAllowsLeave("right", { start: 3, end: 3, length: 3 })).toBe(true);
    expect(caretAllowsLeave("right", { start: 1, end: 1, length: 3 })).toBe(false);
    expect(caretAllowsLeave("down", { start: 1, end: 1, length: 3 })).toBe(true);
  });
});

describe("pasting from a spreadsheet", () => {
  it("reads rows and columns, dropping the trailing empty line", () => {
    expect(parsePaste("17\n18\n")).toEqual([["17"], ["18"]]);
    expect(parsePaste("17\t12\r\n18\t13")).toEqual([
      ["17", "12"],
      ["18", "13"],
    ]);
    expect(parsePaste("17")).toEqual([["17"]]);
  });

  it("lands from the cursor down the rows and across the editable columns, dropping what falls outside", () => {
    const block = parsePaste("1\t2\n3\t4\n5\t6");
    expect(pasteTargets({ row: 0, col: 0 }, block, 2, [true, true, true])).toEqual([
      { row: 0, col: 0, text: "1" },
      { row: 0, col: 1, text: "2" },
      { row: 1, col: 0, text: "3" },
      { row: 1, col: 1, text: "4" },
    ]);
    // a read-only column in between is skipped, not filled
    expect(pasteTargets({ row: 0, col: 0 }, parsePaste("1\t2"), 1, [true, false, true])).toEqual([
      { row: 0, col: 0, text: "1" },
      { row: 0, col: 2, text: "2" },
    ]);
    // pasting at the last column drops the cells that would fall off the right edge
    expect(pasteTargets({ row: 0, col: 2 }, parsePaste("1\t2"), 1, [true, true, true])).toEqual([{ row: 0, col: 2, text: "1" }]);
  });
});
