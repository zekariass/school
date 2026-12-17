import { describe, expect, it } from "vitest";

import { areaName, isDirty, parentFor, toAddressForm, toAddressRequest, withLevel, type AddressData } from "./address";

const stored: AddressData = {
  levels: [
    { level: 1, label: "Level one", required: true, areaId: "area-1" },
    { level: 2, label: "Level two", required: false, name: "Typed two" },
    { level: 3, label: "Level three", required: false },
  ],
  poBox: "12",
};

describe("the school address form", () => {
  it("sends only what is filled, trimmed, an area rather than text", () => {
    const form = toAddressForm(stored);
    expect(toAddressRequest({ ...form, fax: "  ", phone: " 011 " })).toEqual({
      levels: [
        { level: 1, areaId: "area-1" },
        { level: 2, name: "Typed two" },
      ],
      phone: "011",
      poBox: "12",
      fax: undefined,
    });
    expect(isDirty(form, stored)).toBe(false);
    expect(isDirty({ ...form, poBox: "13" }, stored)).toBe(true);
  });

  it("clears the levels below when the area above changes, and keeps them otherwise", () => {
    const changed = withLevel(toAddressForm(stored), 1, { areaId: "area-2", name: "" });
    expect(changed.levels[2]).toEqual({ areaId: null, name: "" });
    const typed = withLevel(toAddressForm(stored), 2, { areaId: null, name: "Other" });
    expect(typed.levels[1]).toEqual({ areaId: "area-1", name: "" });
    expect(typed.levels[2]?.name).toBe("Other");
  });

  it("looks for areas below only once the level above is chosen", () => {
    const form = toAddressForm(stored);
    expect(parentFor(form, 1)).toEqual({ enabled: true, parent: undefined });
    expect(parentFor(form, 2)).toEqual({ enabled: true, parent: "area-1" });
    expect(parentFor(form, 3).enabled).toBe(false);
  });

  it("names an area in the page's language, else English", () => {
    expect(areaName({ en: "North", am: "ሰሜን" }, "am")).toBe("ሰሜን");
    expect(areaName({ en: "North" }, "am")).toBe("North");
  });
});
