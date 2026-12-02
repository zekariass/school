import { describe, expect, it } from "vitest";
import { adoptableVersions, currentAdoptions, gradeMapped, levelOptions, mappingProgress, pastAdoptions, staleMapping, subjectMapped, subjectOptions } from "./school";
import type { Adoption, GradeMapping, Level, SchoolVersion, Subject, SubjectMapping } from "./types";

const system = { id: "sys", code: "SYS", name: "System" };
const version = (id: string, over: Partial<SchoolVersion> = {}): SchoolVersion => ({
  id,
  name: `Version ${id}`,
  versionLabel: id,
  status: "ACTIVE",
  effectiveFrom: "2026-01-01",
  effectiveToday: true,
  educationSystem: system,
  ...over,
});
const adoption = (id: string, v: SchoolVersion, over: Partial<Adoption> = {}): Adoption => ({ id, version: v, adoptedFrom: "2026-01-01", current: true, ...over });

describe("adoptions", () => {
  it("splits what the school follows today from its history, newest first", () => {
    const a = adoption("1", version("v1"));
    const b = adoption("2", version("v2"), { current: false, adoptedFrom: "2024-01-01", adoptedTo: "2024-12-31" });
    const c = adoption("3", version("v3"), { current: false, adoptedFrom: "2025-01-01", adoptedTo: "2025-12-31" });
    expect(currentAdoptions([a, b, c]).map((x) => x.id)).toEqual(["1"]);
    expect(pastAdoptions([a, b, c]).map((x) => x.id)).toEqual(["3", "2"]);
  });

  it("offers active versions in force that the school does not follow already", () => {
    const followed = version("v1");
    const open = version("v2");
    const draftLike = version("v3", { status: "RETIRED" });
    const notYet = version("v4", { effectiveToday: false });
    const all = [followed, open, draftLike, notYet];
    expect(adoptableVersions(all, [adoption("1", followed)]).map((v) => v.id)).toEqual(["v2"]);
    // a version whose adoption ended can be followed again
    expect(adoptableVersions(all, [adoption("1", followed, { current: false })]).map((v) => v.id)).toEqual(["v1", "v2"]);
  });
});

describe("options for the mapping selects", () => {
  const levels: Record<string, Level[]> = {
    v1: [
      { id: "l2", code: "2", name: { en: "Grade 2" }, sequence: 2 },
      { id: "l1", code: "1", name: { en: "Grade 1" }, sequence: 1 },
    ],
    v2: [{ id: "l9", code: "9", name: { en: "Stage 9" }, sequence: 1 }],
  };
  const subjects: Record<string, Subject[]> = { v1: [{ id: "s1", code: "MATH", name: { en: "Mathematics", am: "ሂሳብ" } }], v2: [] };

  it("lists levels in order and names the version only when two are followed", () => {
    expect(levelOptions([{ id: "v1", versionLabel: "2026" }], (id) => levels[id], "en").map((o) => o.label)).toEqual(["Grade 1", "Grade 2"]);
    expect(levelOptions([{ id: "v1", versionLabel: "2026" }, { id: "v2", versionLabel: "2020" }], (id) => levels[id], "en").map((o) => o.label)).toEqual(["2026: Grade 1", "2026: Grade 2", "2020: Stage 9"]);
  });

  it("names subjects in the viewer's language, else English", () => {
    expect(subjectOptions([{ id: "v1", versionLabel: "2026" }], (id) => subjects[id], "am")[0]?.label).toBe("ሂሳብ");
    expect(subjectOptions([{ id: "v1", versionLabel: "2026" }], (id) => subjects[id], "fr")[0]?.label).toBe("Mathematics");
  });

  it("copes with a version whose lists are not loaded yet", () => {
    expect(levelOptions([{ id: "vx", versionLabel: "x" }], () => undefined, "en")).toEqual([]);
  });
});

describe("mapping progress", () => {
  const grades: GradeMapping[] = [
    { id: "g1", name: "Grade 1", sequence: 1, academicLevelId: "l1", versionId: "v1" },
    { id: "g2", name: "Grade 2", sequence: 2 },
  ];
  const subjects: SubjectMapping[] = [{ id: "s1", name: "Maths", curriculumSubjectId: "cs1", versionId: "v1" }];

  it("counts what is matched", () => {
    expect(mappingProgress(grades, subjects)).toEqual({ grades: { mapped: 1, total: 2 }, subjects: { mapped: 1, total: 1 } });
    expect(gradeMapped(grades[0]!)).toBe(true);
    expect(gradeMapped(grades[1]!)).toBe(false);
    expect(subjectMapped(subjects[0]!)).toBe(true);
  });

  it("knows a mapping to a version the school no longer follows", () => {
    expect(staleMapping("v1", [{ id: "v1" }])).toBe(false);
    expect(staleMapping("v0", [{ id: "v1" }])).toBe(true);
    expect(staleMapping(undefined, [{ id: "v1" }])).toBe(false);
  });
});
