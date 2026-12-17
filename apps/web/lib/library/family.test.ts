import { describe, expect, it } from "vitest";
import { familyLibraryBase, familyResourcePath, schoolsOfChildren } from "./family";

const child = (canViewAcademics: boolean, schools: { schoolId: string; schoolName: string; status?: string }[]) => ({ permissions: { canViewAcademics }, schools });

describe("the library of a student and a guardian", () => {
  it("has one address each, with only ids in a resource's path", () => {
    expect(familyLibraryBase("student")).toBe("/library");
    expect(familyLibraryBase("guardian")).toBe("/family/library");
    expect(familyResourcePath("student", "s1", "r1")).toBe("/library/s1/r1");
    expect(familyResourcePath("guardian", "s1", "r1")).toBe("/family/library/s1/r1");
  });

  it("asks about each school once, only for children whose link allows academics and that the child has not left", () => {
    const schools = schoolsOfChildren([
      child(true, [{ schoolId: "a", schoolName: "A" }, { schoolId: "old", schoolName: "Old", status: "TRANSFERRED" }]),
      child(true, [{ schoolId: "a", schoolName: "A" }, { schoolId: "b", schoolName: "B" }]),
      child(false, [{ schoolId: "c", schoolName: "C" }]),
    ]);
    expect(schools).toEqual([
      { schoolId: "a", schoolName: "A" },
      { schoolId: "b", schoolName: "B" },
    ]);
  });
});
