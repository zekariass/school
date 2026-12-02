import { describe, expect, it } from "vitest";
import { activeFilterCount, EMPTY_FILTERS, isUnfiltered, searchTextOf, SEARCH_MAX, toQuery } from "./filters";

describe("the title search", () => {
  it("is sent only from two characters, trimmed and with single spaces", () => {
    expect(searchTextOf("")).toBeUndefined();
    expect(searchTextOf(" a ")).toBeUndefined();
    expect(searchTextOf("  frac   tions ")).toBe("frac tions");
    expect(searchTextOf("ሀሁ")).toBe("ሀሁ");
  });

  it("is cut at the 100 characters the API takes", () => {
    expect([...(searchTextOf("x".repeat(150)) ?? "")]).toHaveLength(SEARCH_MAX);
  });
});

describe("the list query", () => {
  it("is empty for the empty filters, so the API's defaults apply", () => {
    expect(toQuery(EMPTY_FILTERS)).toEqual({});
    expect(isUnfiltered(EMPTY_FILTERS)).toBe(true);
  });

  it("carries only what is set, and never the default status", () => {
    expect(toQuery({ ...EMPTY_FILTERS, q: "maths", gradeLevelId: "g1", objectiveId: "o1", mine: true, status: "DRAFT" })).toEqual({
      q: "maths",
      gradeLevelId: "g1",
      objectiveId: "o1",
      mine: true,
      status: "DRAFT",
    });
    expect(toQuery({ ...EMPTY_FILTERS, status: "PUBLISHED" })).toEqual({});
  });

  it("counts the filters but not the search text", () => {
    expect(activeFilterCount({ ...EMPTY_FILTERS, q: "maths", subjectId: "s", languageCode: "am", mine: true })).toBe(3);
    expect(isUnfiltered({ ...EMPTY_FILTERS, q: "maths" })).toBe(false);
    expect(isUnfiltered({ ...EMPTY_FILTERS, q: "m" })).toBe(true);
  });
});
