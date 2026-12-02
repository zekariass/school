import { describe, expect, it } from "vitest";
import type { ClassView, StaffView, Subject } from "@/lib/school/queries";
import { nameIndex, readAllPages, subjectsOfClass, teacherOptions } from "./lookups";

describe("reading every page", () => {
  it("follows the cursor to the last page", async () => {
    const pages: Record<string, { items: number[]; nextCursor?: string }> = {
      start: { items: [1, 2], nextCursor: "b" },
      b: { items: [3], nextCursor: "c" },
      c: { items: [4] },
    };
    const seen: (string | undefined)[] = [];
    const all = await readAllPages(async (cursor) => {
      seen.push(cursor);
      return pages[cursor ?? "start"]!;
    });
    expect(all).toEqual([1, 2, 3, 4]);
    expect(seen).toEqual([undefined, "b", "c"]);
  });

  it("stops after the page limit and when a cursor repeats", async () => {
    let calls = 0;
    const endless = await readAllPages(async (cursor) => {
      calls++;
      return { items: [calls], nextCursor: `${(cursor ?? "") }x` };
    }, 3);
    expect(endless).toEqual([1, 2, 3]);
    const stuck = await readAllPages(async () => ({ items: [1], nextCursor: "same" }), 10);
    expect(stuck).toEqual([1, 1]);
  });
});

describe("names", () => {
  const staff = (id: string, name: string, over: Partial<StaffView> = {}): StaffView => ({ id: `staff-${id}`, userId: id, displayName: name, staffType: "TEACHER", status: "ACTIVE", ...over });

  it("offers active teachers by user id, in name order", () => {
    const options = teacherOptions([
      staff("u2", "Zed"),
      staff("u1", "Abebe"),
      staff("u3", "Former", { status: "FORMER" }),
      staff("u4", "Office", { staffType: "ADMINISTRATOR" }),
    ]);
    expect(options).toEqual([
      { id: "u1", name: "Abebe" },
      { id: "u2", name: "Zed" },
    ]);
  });

  it("looks names up and answers undefined for an unknown id", () => {
    const names = nameIndex({
      classes: [{ id: "c1", name: "5A" } as ClassView],
      subjects: [{ id: "s1", name: "Maths" } as Subject],
      teachers: [{ id: "t1", name: "Abebe" }],
      rooms: [{ id: "r1", name: "Lab" } as never],
    });
    expect([names.className("c1"), names.subjectName("s1"), names.teacherName("t1"), names.roomName("r1")]).toEqual(["5A", "Maths", "Abebe", "Lab"]);
    expect(names.className("nope")).toBeUndefined();
    expect(names.teacherName(undefined)).toBeUndefined();
  });

  it("picks the subjects of a class", () => {
    const subjects = [{ id: "s2", name: "Science" }, { id: "s1", name: "Art" }, { id: "s3", name: "Music" }] as Subject[];
    expect(subjectsOfClass({ subjectIds: ["s2", "s1"] }, subjects).map((s) => s.name)).toEqual(["Art", "Science"]);
    expect(subjectsOfClass(undefined, subjects)).toEqual([]);
  });
});
