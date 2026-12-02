import { describe, expect, it } from "vitest";
import type { Version } from "./queries";
import { groupVersions, isDraft } from "./versions";

const v = (id: string, yearId: string, versionNo: number, status: Version["status"] = "DRAFT"): Version => ({
  id,
  academicYearId: yearId,
  bellScheduleId: "b",
  entryCount: 0,
  name: id,
  status,
  versionNo,
});

describe("grouping versions by academic year", () => {
  const years = [
    { id: "y25", name: "2025", startsOn: "2025-09-01" },
    { id: "y26", name: "2026", startsOn: "2026-09-01", current: true },
    { id: "y27", name: "2027", startsOn: "2027-09-01" },
  ];

  it("puts the current year first, then the newer years, and the newest version of each year first", () => {
    const groups = groupVersions([v("a", "y25", 1), v("b", "y26", 1), v("c", "y26", 2), v("d", "y27", 1)], years);
    expect(groups.map((g) => g.yearId)).toEqual(["y26", "y27", "y25"]);
    expect(groups[0]?.versions.map((x) => x.id)).toEqual(["c", "b"]);
    expect(groups[0]?.yearName).toBe("2026");
  });

  it("keeps a group whose year is not in the list", () => {
    const groups = groupVersions([v("a", "gone", 1)], years);
    expect(groups).toHaveLength(1);
    expect(groups[0]?.yearName).toBeUndefined();
  });

  it("knows a draft", () => {
    expect(isDraft(v("a", "y", 1))).toBe(true);
    expect(isDraft(v("a", "y", 1, "PUBLISHED"))).toBe(false);
  });
});
