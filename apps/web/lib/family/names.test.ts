import { describe, expect, it } from "vitest";
import { childShortName } from "./names";

const abelT = { studentId: "1", givenName: "Abel", displayName: "Abel Tesfaye" };
const abelH = { studentId: "2", givenName: "Abel", displayName: "Abel Haile" };
const beza = { studentId: "3", givenName: "Beza", displayName: "Beza Bekele" };

describe("childShortName", () => {
  it("uses the given name when it tells the children apart", () => {
    expect(childShortName(abelT, [abelT, beza])).toBe("Abel");
    expect(childShortName(beza, [abelT, abelH, beza])).toBe("Beza");
  });

  it("uses the full name when two children share a given name", () => {
    expect([abelT, abelH].map((child) => childShortName(child, [abelT, abelH]))).toEqual(["Abel Tesfaye", "Abel Haile"]);
  });

  it("falls back to the full name without a given name", () => {
    expect(childShortName({ studentId: "4", displayName: "Hana" }, [])).toBe("Hana");
  });
});
