import { describe, expect, it } from "vitest";
import { ApiRequestError } from "@/lib/api-error";
import type { DirectoryCapabilities } from "./types";
import {
  EMPTY_FILTERS,
  clockTime,
  dayName,
  directoryGate,
  filterProblems,
  knownFactors,
  levelsOf,
  localName,
  showsDirectoryEntry,
  toSearchParams,
} from "./view";

const caps = (over: Partial<DirectoryCapabilities> = {}): DirectoryCapabilities => ({ enabled: true, mayUse: true, countryCode: "KE", maxPageSize: 20, ...over });
const SUBJECT = "11111111-1111-4111-8111-111111111111";
const AREA = "22222222-2222-4222-8222-222222222222";

describe("who sees the directory follows the API's answer only", () => {
  it("shows nothing while loading, hides for a 404 or a country where it is off", () => {
    expect(directoryGate(undefined)).toBe("loading");
    expect(directoryGate(undefined, new ApiRequestError(404))).toBe("hidden");
    expect(directoryGate(caps({ enabled: false }))).toBe("hidden");
    // A 404 wins over an answer still in memory.
    expect(directoryGate(caps(), new ApiRequestError(404))).toBe("hidden");
  });

  it("tells an adult the API does not accept, and opens only for one it does", () => {
    expect(directoryGate(caps({ mayUse: false, reason: "NOT_VERIFIED_ADULT" }))).toBe("not-verified");
    expect(directoryGate(caps())).toBe("open");
  });

  it("keeps the last answer through a failed refresh and says so when there is none", () => {
    expect(directoryGate(caps(), new ApiRequestError(503))).toBe("open");
    expect(directoryGate(undefined, new ApiRequestError(503))).toBe("error");
  });

  it("offers a link only to somebody who may use it", () => {
    expect(showsDirectoryEntry(caps())).toBe(true);
    expect(showsDirectoryEntry(caps({ mayUse: false }))).toBe(false);
    expect(showsDirectoryEntry(caps({ enabled: false }))).toBe(false);
    expect(showsDirectoryEntry(undefined)).toBe(false);
  });
});

describe("the search sends only what was chosen", () => {
  it("sends nothing for an empty form", () => {
    expect(toSearchParams(EMPTY_FILTERS, "KES")).toEqual({});
  });

  it("sends the chosen filters, trimmed, with ids checked", () => {
    expect(
      toSearchParams(
        {
          ...EMPTY_FILTERS,
          q: "  maths ",
          subjectId: SUBJECT,
          levelId: "not-an-id",
          language: "sw",
          areaId: AREA,
          mode: "ONLINE",
          ageGroup: "ADULT",
          day: "3",
          acceptingOnly: true,
        },
        "KES",
      ),
    ).toEqual({ q: "maths", subjectId: SUBJECT, language: "sw", areaId: AREA, mode: "ONLINE", ageGroup: "ADULT", day: 3, acceptingOnly: true });
  });

  it("sends amounts in minor units with the currency the API named", () => {
    expect(toSearchParams({ ...EMPTY_FILTERS, minRate: "100", maxRate: "250.50" }, "KES")).toEqual({ minRate: 10000, maxRate: 25050, currencyCode: "KES" });
    expect(toSearchParams({ ...EMPTY_FILTERS, rateUnit: "HOUR" }, "KES")).toEqual({ rateUnit: "HOUR", currencyCode: "KES" });
  });

  it("sends no amount while the currency is unknown", () => {
    expect(toSearchParams({ ...EMPTY_FILTERS, minRate: "100" }, undefined)).toEqual({});
  });

  it("refuses a one-letter word, a long one, a bad amount and a reversed range", () => {
    expect(filterProblems({ ...EMPTY_FILTERS, q: "a" }, "KES")).toEqual({ q: "queryShort" });
    expect(filterProblems({ ...EMPTY_FILTERS, q: "a".repeat(81) }, "KES")).toEqual({ q: "queryLong" });
    expect(filterProblems({ ...EMPTY_FILTERS, minRate: "abc" }, "KES")).toEqual({ rate: "rateInvalid" });
    expect(filterProblems({ ...EMPTY_FILTERS, minRate: "20", maxRate: "10" }, "KES")).toEqual({ rate: "rateOrder" });
    expect(filterProblems({ ...EMPTY_FILTERS, q: "  " }, "KES")).toEqual({});
  });
});

describe("what the API sends is shown as it is", () => {
  it("names in the viewer's language, else English, else the first", () => {
    expect(localName({ en: "North", sw: "Kaskazini" }, "sw")).toBe("Kaskazini");
    expect(localName({ en: "North" }, "am")).toBe("North");
    expect(localName({ sw: "Kaskazini" }, "am")).toBe("Kaskazini");
    expect(localName(undefined, "en")).toBe("");
  });

  it("keeps the API's ordering factors in its order and drops unknown ones", () => {
    expect(knownFactors({ factors: ["RECENT_ACTIVITY", "SOMETHING" as never, "RELEVANCE"] })).toEqual(["RECENT_ACTIVITY", "RELEVANCE"]);
    expect(knownFactors(undefined)).toEqual([]);
  });

  it("takes the levels of one curriculum version in their order", () => {
    const levels = [
      { id: "b", versionId: "v1", sequence: 2 },
      { id: "x", versionId: "v2", sequence: 1 },
      { id: "a", versionId: "v1", sequence: 1 },
    ];
    expect(levelsOf(levels, "v1").map((l) => l.id)).toEqual(["a", "b"]);
    expect(levelsOf(levels, undefined)).toHaveLength(3);
  });

  it("shows hours and minutes and names ISO days from Monday", () => {
    expect(clockTime("09:05:00")).toBe("09:05");
    expect(dayName(1, "en")).toBe("Monday");
    expect(dayName(7, "en")).toBe("Sunday");
  });
});
