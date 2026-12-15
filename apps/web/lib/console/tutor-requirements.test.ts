import { describe, expect, it } from "vitest";
import {
  canMove,
  inListingOrder,
  minorsSwitchDisabled,
  normalizeRequirement,
  planMove,
  summarizeRequirements,
  type Requirement,
} from "./tutor-requirements";

const req = (code: string, sortOrder: number, over: Partial<Requirement> = {}): Requirement => ({
  code,
  name: code,
  mandatory: false,
  requiresDocument: true,
  requiredForMinors: false,
  sortOrder,
  ...over,
});

describe("normalizeRequirement", () => {
  it("fills what the API left out", () => {
    expect(normalizeRequirement({ code: "ID" })).toEqual({
      code: "ID",
      name: "ID",
      mandatory: false,
      requiresDocument: false,
      requiredForMinors: false,
      sortOrder: 0,
    });
  });
});

describe("inListingOrder", () => {
  it("sorts by sort order, then code, without touching the input", () => {
    const rows = [req("C", 20), req("B", 10), req("A", 20)];
    expect(inListingOrder(rows).map((r) => r.code)).toEqual(["B", "A", "C"]);
    expect(rows.map((r) => r.code)).toEqual(["C", "B", "A"]);
  });
});

describe("canMove", () => {
  it("stops at the ends", () => {
    expect(canMove(3, 0, "up")).toBe(false);
    expect(canMove(3, 0, "down")).toBe(true);
    expect(canMove(3, 2, "down")).toBe(false);
    expect(canMove(3, 1, "up")).toBe(true);
    expect(canMove(0, 0, "down")).toBe(false);
  });
});

describe("planMove", () => {
  const rows = [req("ID", 10), req("DEGREE", 20), req("POLICE", 30)];

  it("swaps the sort orders of two neighbours with different orders", () => {
    expect(planMove(rows, "DEGREE", "up")).toEqual([
      { code: "DEGREE", body: { sortOrder: 10 } },
      { code: "ID", body: { sortOrder: 20 } },
    ]);
    expect(planMove(rows, "DEGREE", "down")).toEqual([
      { code: "DEGREE", body: { sortOrder: 30 } },
      { code: "POLICE", body: { sortOrder: 20 } },
    ]);
  });

  it("does nothing at the ends or for an unknown code", () => {
    expect(planMove(rows, "ID", "up")).toEqual([]);
    expect(planMove(rows, "POLICE", "down")).toEqual([]);
    expect(planMove(rows, "NOPE", "up")).toEqual([]);
  });

  it("numbers the rows 1..n when neighbours tie, so the order is unambiguous", () => {
    const tied = [req("A", 0), req("B", 0), req("C", 0)];
    // listing order A, B, C; moving C up gives A, C, B
    expect(planMove(tied, "C", "up")).toEqual([
      { code: "A", body: { sortOrder: 1 } },
      { code: "C", body: { sortOrder: 2 } },
      { code: "B", body: { sortOrder: 3 } },
    ]);
  });

  it("leaves rows that already sit at their position alone when renumbering", () => {
    const tied = [req("A", 1), req("B", 2), req("C", 2)];
    expect(planMove(tied, "C", "up")).toEqual([{ code: "B", body: { sortOrder: 3 } }]);
  });
});

describe("summarizeRequirements", () => {
  it("counts mandatory, minors and mandatory documents", () => {
    const rows = [
      req("ID", 1, { mandatory: true }),
      req("POLICE", 2, { requiredForMinors: true }),
      req("BIO", 3, { mandatory: true, requiresDocument: false }),
    ];
    expect(summarizeRequirements(rows)).toEqual({ total: 3, mandatory: 2, requiredForMinors: 1, mandatoryDocuments: 1 });
    expect(summarizeRequirements([])).toEqual({ total: 0, mandatory: 0, requiredForMinors: 0, mandatoryDocuments: 0 });
  });
});

describe("minorsSwitchDisabled", () => {
  it("blocks turning a rule on for a requirement without a document, but never turning one off", () => {
    expect(minorsSwitchDisabled(req("BIO", 1, { requiresDocument: false }))).toBe(true);
    expect(minorsSwitchDisabled(req("BIO", 1, { requiresDocument: false, requiredForMinors: true }))).toBe(false);
    expect(minorsSwitchDisabled(req("ID", 1))).toBe(false);
  });
});
