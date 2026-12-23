import { describe, expect, it } from "vitest";

import { WALL_SEARCH_MIN_STUDENTS, filterByName, foldName, wallSearchShown } from "./index";

const students = [
  { id: "1", name: "Abebe Kebede" },
  { id: "2", name: "Zoë Tesfaye" },
  { id: "3", name: "Liya Abebe" },
  { id: "4", name: "ሔዋን ታደሰ" },
];
const byName = (s: { name: string }) => s.name;

describe("wall search", () => {
  it("shows the box only for classes larger than twelve", () => {
    expect(wallSearchShown(12)).toBe(false);
    expect(wallSearchShown(WALL_SEARCH_MIN_STUDENTS)).toBe(true);
    expect(wallSearchShown(40)).toBe(true);
  });

  it("keeps everybody, in order, for an empty or blank query", () => {
    expect(filterByName(students, "", byName)).toBe(students);
    expect(filterByName(students, "   ", byName)).toBe(students);
  });

  it("matches any part of the name, ignoring case and accents", () => {
    expect(filterByName(students, "abebe", byName).map((s) => s.id)).toEqual(["1", "3"]);
    expect(filterByName(students, "ZOE", byName).map((s) => s.id)).toEqual(["2"]);
    expect(filterByName(students, "tesf", byName).map((s) => s.id)).toEqual(["2"]);
  });

  it("needs every typed word, in any order", () => {
    expect(filterByName(students, "abebe liya", byName).map((s) => s.id)).toEqual(["3"]);
    expect(filterByName(students, "kebede liya", byName)).toEqual([]);
  });

  it("finds names written in Ethiopic", () => {
    expect(filterByName(students, "ሔዋን", byName).map((s) => s.id)).toEqual(["4"]);
    expect(foldName("ሔዋን")).toBe("ሔዋን");
  });
});
