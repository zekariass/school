import { describe, expect, it } from "vitest";
import {
  activeRequirements,
  canMove,
  draftProblems,
  emptyDraft,
  inListingOrder,
  minorsSwitchDisabled,
  normalizeRequirement,
  parseValidity,
  planMove,
  retiredRequirements,
  suggestCode,
  summarizeRequirements,
  toCreateBody,
  validityPatch,
  type Requirement,
  type RequirementDraft,
} from "./tutor-requirements";

const req = (code: string, sortOrder: number, over: Partial<Requirement> = {}): Requirement => ({
  code,
  name: code,
  mandatory: false,
  requiresDocument: true,
  requiredForMinors: false,
  sortOrder,
  validityMonths: null,
  active: true,
  retiredAt: null,
  names: {},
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
      validityMonths: null,
      active: true,
      retiredAt: null,
      names: {},
    });
  });

  it("keeps the validity period, the names and a retirement", () => {
    expect(normalizeRequirement({ code: "P", validityMonths: 12, active: false, retiredAt: "2026-12-01T10:00:00Z", names: { en: "Police" } })).toMatchObject({
      validityMonths: 12,
      active: false,
      retiredAt: "2026-12-01T10:00:00Z",
      names: { en: "Police" },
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

describe("retired requirements", () => {
  const rows = [req("OLD", 5, { active: false, retiredAt: "2026-12-01T10:00:00Z" }), req("B", 20), req("A", 10)];

  it("lists the active ones first and the retired ones apart", () => {
    expect(inListingOrder(rows).map((r) => r.code)).toEqual(["A", "B", "OLD"]);
    expect(activeRequirements(rows).map((r) => r.code)).toEqual(["A", "B"]);
    expect(retiredRequirements(rows).map((r) => r.code)).toEqual(["OLD"]);
  });

  it("never moves a retired requirement nor counts it", () => {
    expect(planMove(rows, "OLD", "down")).toEqual([]);
    expect(planMove(rows, "B", "up")).toEqual([
      { code: "B", body: { sortOrder: 10 } },
      { code: "A", body: { sortOrder: 20 } },
    ]);
    expect(summarizeRequirements([req("A", 1, { mandatory: true }), req("OLD", 2, { mandatory: true, requiredForMinors: true, active: false })])).toEqual({
      total: 1,
      mandatory: 1,
      requiredForMinors: 0,
      mandatoryDocuments: 1,
    });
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

describe("parseValidity", () => {
  it("reads whole months from 1 to 120, empty as none and anything else as invalid", () => {
    expect(parseValidity("")).toBeNull();
    expect(parseValidity("  ")).toBeNull();
    expect(parseValidity("12")).toBe(12);
    expect(parseValidity(" 120 ")).toBe(120);
    for (const bad of ["0", "121", "-1", "1.5", "twelve", "12 months", "1000"]) expect(parseValidity(bad)).toBe("invalid");
  });
});

describe("suggestCode", () => {
  it("makes a code of capitals, digits and underscores that starts with a letter", () => {
    expect(suggestCode("Police clearance certificate")).toBe("POLICE_CLEARANCE_CERTIFICATE");
    expect(suggestCode("  Vetting letter (2026)! ")).toBe("VETTING_LETTER_2026");
    expect(suggestCode("1st reference")).toBe("ST_REFERENCE");
    expect(suggestCode("Cr\u00e8me br\u00fbl\u00e9e")).toBe("CREME_BRULEE");
    expect(suggestCode("")).toBe("");
    expect(suggestCode("\u12a0\u121b\u122d\u129b")).toBe("");
    expect(suggestCode("x".repeat(60)).length).toBe(40);
  });
});

describe("a draft of a new requirement", () => {
  const ok = (over: Partial<RequirementDraft> = {}): RequirementDraft => ({ ...emptyDraft(), code: "VETTING", names: { en: "Vetting letter" }, ...over });

  it("is valid with a code and the default-language name", () => {
    expect(draftProblems(ok(), [])).toEqual({});
  });

  it("needs a well-formed code that is not taken", () => {
    expect(draftProblems(ok({ code: "" }), []).code).toBe("codeInvalid");
    expect(draftProblems(ok({ code: "vetting" }), []).code).toBe("codeInvalid");
    expect(draftProblems(ok({ code: "A" }), []).code).toBe("codeInvalid");
    expect(draftProblems(ok({ code: "1ABC" }), []).code).toBe("codeInvalid");
    expect(draftProblems(ok(), ["VETTING"]).code).toBe("codeTaken");
  });

  it("needs the name in the default language, and names that fit", () => {
    expect(draftProblems(ok({ names: {} }), []).name).toBe("nameRequired");
    expect(draftProblems(ok({ names: { am: "x" } }), []).name).toBe("nameRequired");
    expect(draftProblems(ok({ names: { en: "x".repeat(121) } }), []).name).toBe("nameTooLong");
    expect(draftProblems(ok({ names: { en: "Fine", am: "x".repeat(121) } }), []).name).toBe("nameTooLong");
  });

  it("checks the validity and that a document-less requirement carries neither a validity nor the minors rule", () => {
    expect(draftProblems(ok({ validity: "0" }), []).validity).toBe("validityInvalid");
    expect(draftProblems(ok({ validity: "12" }), [])).toEqual({});
    expect(draftProblems(ok({ requiresDocument: false, validity: "12" }), []).validity).toBe("needsDocument");
    expect(draftProblems(ok({ requiresDocument: false, requiredForMinors: true }), []).minors).toBe("needsDocument");
    expect(draftProblems(ok({ requiresDocument: false }), [])).toEqual({});
  });

  it("becomes the request with only what was filled in", () => {
    expect(toCreateBody(ok({ names: { en: " Vetting letter ", am: "  " }, mandatory: true, requiredForMinors: true, validity: "24" }))).toEqual({
      code: "VETTING",
      names: { en: "Vetting letter" },
      requiresDocument: true,
      mandatory: true,
      requiredForMinors: true,
      validityMonths: 24,
    });
    expect(toCreateBody(ok())).not.toHaveProperty("validityMonths");
  });
});

describe("validityPatch", () => {
  it("is the edit that sets, changes or clears the period, and nothing when nothing changed", () => {
    const row = req("POLICE", 1, { validityMonths: 12 });
    expect(validityPatch(row, "12")).toBeNull();
    expect(validityPatch(row, "6")).toEqual({ code: "POLICE", body: { validityMonths: 6 } });
    expect(validityPatch(row, "")).toEqual({ code: "POLICE", body: { clearValidity: true } });
    expect(validityPatch(row, "abc")).toBeNull();
    expect(validityPatch(req("ID", 1), "")).toBeNull();
    expect(validityPatch(req("ID", 1), "24")).toEqual({ code: "ID", body: { validityMonths: 24 } });
  });
});
