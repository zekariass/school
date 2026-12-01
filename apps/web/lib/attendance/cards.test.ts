import { describe, expect, it } from "vitest";
import {
  CARDS_PER_PAGE,
  blankCells,
  earliestExpiry,
  isCardsPrintPath,
  paginateCards,
  printableSheet,
  sheetFromClassAnswer,
  sheetFromIssued,
  sheetRequest,
} from "./cards";

const item = (n: number, over: Record<string, unknown> = {}) => ({
  studentId: `s${n}`,
  displayName: `Student ${n}`,
  credentialId: `c${n}`,
  qrPayload: `token-${n}`,
  issuedAt: "2026-12-01T00:00:00Z",
  expiresAt: `2027-0${(n % 9) + 1}-01T00:00:00Z`,
  ...over,
});

describe("sheetFromClassAnswer", () => {
  it("keeps the names with their tokens and counts the skipped", () => {
    const sheet = sheetFromClassAnswer({ items: [item(1), item(2)], skipped: [{ studentId: "s9", reason: "ALREADY_ISSUED" }] }, { title: "Class 4A", backPath: "/s/x/classes/1" });
    expect(sheet.entries.map((e) => [e.displayName, e.qrPayload])).toEqual([
      ["Student 1", "token-1"],
      ["Student 2", "token-2"],
    ]);
    expect(sheet.skipped).toBe(1);
    expect(sheet.backPath).toBe("/s/x/classes/1");
  });
  it("leaves out a card without a token (it could not be scanned)", () => {
    const sheet = sheetFromClassAnswer({ items: [item(1), item(2, { qrPayload: "  " })], skipped: [] }, { title: "t", backPath: "/b" });
    expect(sheet.entries).toHaveLength(1);
  });
  it("prints nothing else about the student: an entry has only id, name, token and expiry", () => {
    const sheet = sheetFromClassAnswer({ items: [item(1)], skipped: [] }, { title: "t", backPath: "/b" });
    expect(Object.keys(sheet.entries[0]!).sort()).toEqual(["displayName", "expiresAt", "qrPayload", "studentId"]);
  });
});

describe("sheetFromIssued", () => {
  it("makes a sheet of one card", () => {
    const sheet = sheetFromIssued(
      { qrPayload: "tok", credential: { expiresAt: "2027-01-01T00:00:00Z" } as never },
      { studentId: "s1", displayName: "Abebe", backPath: "/s/x/students/s1" },
    );
    expect(sheet.entries).toEqual([{ studentId: "s1", displayName: "Abebe", qrPayload: "tok", expiresAt: "2027-01-01T00:00:00Z" }]);
  });
});

describe("paging", () => {
  it("puts ten ID-card sized cards on an A4 page", () => {
    expect(CARDS_PER_PAGE).toBe(10);
  });
  it("splits into pages in order", () => {
    const pages = paginateCards(Array.from({ length: 23 }, (_, i) => i));
    expect(pages.map((p) => p.length)).toEqual([10, 10, 3]);
    expect(pages[2]).toEqual([20, 21, 22]);
    expect(paginateCards([])).toEqual([]);
  });
  it("fills the last page with blank cells", () => {
    expect(blankCells(23)).toBe(7);
    expect(blankCells(20)).toBe(0);
    expect(blankCells(1)).toBe(9);
    expect(blankCells(0)).toBe(0);
  });
});

describe("the sheet's lifetime and request", () => {
  it("has nothing to print for an empty or missing sheet", () => {
    expect(printableSheet(null)).toBeNull();
    expect(printableSheet({ title: "t", backPath: "/b", entries: [], skipped: 3 })).toBeNull();
    expect(printableSheet(sheetFromClassAnswer({ items: [item(1)], skipped: [] }, { title: "t", backPath: "/b" }))).not.toBeNull();
  });
  it("finds the earliest expiry", () => {
    expect(earliestExpiry([{ expiresAt: "2027-05-01T00:00:00Z" }, { expiresAt: "2027-02-01T00:00:00Z" }])).toBe("2027-02-01T00:00:00Z");
    expect(earliestExpiry([])).toBeNull();
  });
  it("recognises the print page, so the sheet is dropped anywhere else", () => {
    expect(isCardsPrintPath("/en/s/oak/attendance-cards/print")).toBe(true);
    expect(isCardsPrintPath("/am/s/oak/attendance-cards/print/")).toBe(true);
    expect(isCardsPrintPath("/en/s/oak/classes/1")).toBe(false);
    expect(isCardsPrintPath("/en/s/oak/attendance-cards")).toBe(false);
  });
  it("sends the replace flag and the validity only when set", () => {
    expect(sheetRequest({ replaceExisting: false })).toEqual({});
    expect(sheetRequest({ replaceExisting: true, ttlDays: 90 })).toEqual({ replaceExisting: true, ttlDays: 90 });
  });
});
