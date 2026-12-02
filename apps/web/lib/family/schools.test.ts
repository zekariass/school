import { describe, expect, it } from "vitest";
import { activeSchools, isTransferredSchool, transferredSchools, withActiveSchools } from "./schools";

const child = { name: "x", schools: [{ id: "a", status: "ACTIVE" }, { id: "b", status: "TRANSFERRED" }, { id: "c" }] };

describe("a transferred school of a child", () => {
  it("is told by its status only", () => {
    expect(isTransferredSchool({ status: "TRANSFERRED" })).toBe(true);
    expect(isTransferredSchool({ status: "ACTIVE" })).toBe(false);
    expect(isTransferredSchool({})).toBe(false);
  });
  it("is left out of the schools whose features are offered", () => {
    expect(activeSchools(child).map((s) => s.id)).toEqual(["a", "c"]);
    expect(transferredSchools(child).map((s) => s.id)).toEqual(["b"]);
  });
  it("is dropped from the child without touching anything else", () => {
    const only = withActiveSchools(child);
    expect(only.name).toBe("x");
    expect(only.schools.map((s) => s.id)).toEqual(["a", "c"]);
    expect(child.schools).toHaveLength(3);
  });
});
