import { describe, expect, it } from "vitest";
import type { PlatformVersion } from "./types";
import {
  activationBlock,
  bySequence,
  contentCodeValid,
  hasChanges,
  isIsoDate,
  nextSequence,
  systemCodeValid,
  validateVersionForm,
  versionPatch,
  versionRules,
  type VersionFormValues,
} from "./versions";

const version = (over: Partial<PlatformVersion> = {}): PlatformVersion => ({
  id: "v1",
  name: "Syllabus 2026",
  versionLabel: "2026",
  status: "DRAFT",
  effectiveFrom: "2026-09-01",
  rowVersion: 3,
  levelCount: 1,
  subjectCount: 1,
  topicCount: 2,
  objectiveCount: 4,
  educationSystem: { id: "s1", code: "SYS", name: "System" },
  ...over,
});

const values = (over: Partial<VersionFormValues> = {}): VersionFormValues => ({
  name: "Syllabus 2026",
  versionLabel: "2026",
  effectiveFrom: "2026-09-01",
  effectiveTo: "",
  source: "",
  owner: "",
  license: "",
  ...over,
});

describe("versionRules", () => {
  it("lets a draft be edited, imported into, activated and deleted, and nothing else about its content", () => {
    const rules = versionRules("DRAFT");
    expect(rules).toMatchObject({ editContent: true, import: true, activate: true, retire: false, remove: true, clone: true, readOnlyReason: null });
    expect(rules.detailFields).toContain("versionLabel");
    expect(rules.detailFields).toContain("effectiveFrom");
  });

  it("keeps an active version's content read-only and says why, leaving only the name, provenance and end date", () => {
    const rules = versionRules("ACTIVE");
    expect(rules).toMatchObject({ editContent: false, import: false, activate: false, retire: true, remove: false, clone: true, readOnlyReason: "ACTIVE" });
    expect([...rules.detailFields].sort()).toEqual(["effectiveTo", "license", "name", "owner", "source"]);
  });

  it("allows nothing but a copy of a retired version", () => {
    const rules = versionRules("RETIRED");
    expect(rules).toMatchObject({ editContent: false, import: false, activate: false, retire: false, remove: false, clone: true, readOnlyReason: "RETIRED" });
    expect(rules.detailFields).toEqual([]);
  });

  it("treats an unknown status like a locked one", () => {
    const rules = versionRules("SOMETHING_NEW");
    expect(rules.editContent).toBe(false);
    expect(rules.remove).toBe(false);
    expect(rules.detailFields).toEqual([]);
  });
});

describe("activationBlock", () => {
  it("needs a level, a subject and an objective", () => {
    expect(activationBlock(version())).toBeNull();
    expect(activationBlock(version({ levelCount: 0 }))).toBe("empty");
    expect(activationBlock(version({ subjectCount: 0 }))).toBe("empty");
    expect(activationBlock(version({ objectiveCount: 0 }))).toBe("empty");
  });

  it("only concerns a draft", () => {
    expect(activationBlock(version({ status: "ACTIVE", levelCount: 0 }))).toBeNull();
  });
});

describe("validateVersionForm", () => {
  it("accepts a complete form", () => {
    expect(validateVersionForm(values())).toEqual({});
  });

  it("asks for a name, a label and a start date", () => {
    expect(validateVersionForm(values({ name: " ", versionLabel: "", effectiveFrom: "" }))).toEqual({ name: "required", versionLabel: "required", effectiveFrom: "required" });
  });

  it("checks lengths, real dates and that the end is not before the start", () => {
    expect(validateVersionForm(values({ versionLabel: "x".repeat(61) })).versionLabel).toBe("tooLong");
    expect(validateVersionForm(values({ effectiveFrom: "2026-02-30" })).effectiveFrom).toBe("invalidDate");
    expect(validateVersionForm(values({ effectiveTo: "2026-08-31" })).effectiveTo).toBe("endBeforeStart");
    expect(validateVersionForm(values({ effectiveTo: "2026-09-01" })).effectiveTo).toBeUndefined();
    expect(validateVersionForm(values({ source: "s".repeat(501) })).source).toBe("tooLong");
  });

  it("checks only the fields it is given", () => {
    expect(validateVersionForm(values({ name: "", versionLabel: "" }), ["effectiveTo"])).toEqual({});
  });
});

describe("versionPatch", () => {
  it("carries the row version and only what changed", () => {
    const patch = versionPatch(version(), values({ name: "New name" }), ["name", "versionLabel", "effectiveFrom", "effectiveTo", "source", "owner", "license"]);
    expect(patch).toEqual({ expectedVersion: 3, name: "New name" });
    expect(hasChanges(patch)).toBe(true);
  });

  it("is empty when nothing changed", () => {
    expect(hasChanges(versionPatch(version(), values(), ["name", "effectiveTo"]))).toBe(false);
  });

  it("never sends a field the status forbids", () => {
    const patch = versionPatch(version({ status: "ACTIVE" }), values({ versionLabel: "2027", effectiveFrom: "2027-01-01", name: "Renamed" }), ["name", "effectiveTo", "source", "owner", "license"]);
    expect(patch).toEqual({ expectedVersion: 3, name: "Renamed" });
  });

  it("sets and clears the end date", () => {
    expect(versionPatch(version(), values({ effectiveTo: "2027-06-30" }), ["effectiveTo"])).toEqual({ expectedVersion: 3, effectiveTo: "2027-06-30" });
    expect(versionPatch(version({ effectiveTo: "2027-06-30" }), values({ effectiveTo: "" }), ["effectiveTo"])).toEqual({ expectedVersion: 3, openEnded: true });
  });

  it("clears provenance by sending an empty text", () => {
    expect(versionPatch(version({ source: "Ministry" }), values({ source: "" }), ["source"])).toEqual({ expectedVersion: 3, source: "" });
  });
});

describe("codes, dates and order", () => {
  it("validates the code of a system and of content rows", () => {
    expect(systemCodeValid("ETH_NATIONAL")).toBe(true);
    expect(systemCodeValid("eth")).toBe(false);
    expect(systemCodeValid("A")).toBe(false);
    expect(contentCodeValid("4.2.1-a_b", 60)).toBe(true);
    expect(contentCodeValid("has space", 60)).toBe(false);
    expect(contentCodeValid("x".repeat(41), 40)).toBe(false);
    expect(contentCodeValid("", 40)).toBe(false);
  });

  it("knows a real calendar date", () => {
    expect(isIsoDate("2028-02-29")).toBe(true);
    expect(isIsoDate("2027-02-29")).toBe(false);
    expect(isIsoDate("2027-2-9")).toBe(false);
  });

  it("suggests the next sequence and sorts by sequence then code", () => {
    expect(nextSequence([])).toBe(1);
    expect(nextSequence([{ sequence: 3 }, { sequence: 7 }])).toBe(8);
    expect(bySequence([{ sequence: 2, code: "b" }, { sequence: 1, code: "z" }, { sequence: 2, code: "a" }]).map((r) => r.code)).toEqual(["z", "a", "b"]);
  });
});
