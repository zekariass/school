import { describe, expect, it } from "vitest";
import { childLabel } from "./child-label";

const abel1 = { studentId: "1", displayName: "Abel Tesfaye", givenName: "Abel" };
const abel2 = { studentId: "2", displayName: "Abel Haile", givenName: "Abel" };

describe("the label of a child in a picker", () => {
  it("uses the display name, so two children with the same given name read differently", () => {
    expect(childLabel(abel1, [abel1, abel2])).toBe("Abel Tesfaye");
    expect(childLabel(abel2, [abel1, abel2])).toBe("Abel Haile");
  });

  it("numbers the later one when two children have the very same display name", () => {
    const twin = { studentId: "3", displayName: "Abel Tesfaye", givenName: "Abel" };
    expect(childLabel(abel1, [abel1, twin])).toBe("Abel Tesfaye");
    expect(childLabel(twin, [abel1, twin])).toBe("Abel Tesfaye (2)");
  });

  it("falls back to the given name when the display name is empty", () => {
    expect(childLabel({ studentId: "4", displayName: " ", givenName: "Sara" }, [])).toBe("Sara");
  });
});
