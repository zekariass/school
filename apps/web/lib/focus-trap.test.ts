import { describe, expect, it } from "vitest";
import { wrapTarget } from "./focus-trap";

describe("wrapTarget (Tab inside a modal)", () => {
  it("wraps from the last element to the first and from the first to the last", () => {
    expect(wrapTarget({ current: 3, count: 4, backwards: false })).toBe(0);
    expect(wrapTarget({ current: 0, count: 4, backwards: true })).toBe(3);
  });

  it("lets the browser move focus inside the list", () => {
    expect(wrapTarget({ current: 1, count: 4, backwards: false })).toBeNull();
    expect(wrapTarget({ current: 2, count: 4, backwards: true })).toBeNull();
  });

  it("brings focus from the container or from outside to an end", () => {
    expect(wrapTarget({ current: -1, count: 4, backwards: false })).toBe(0);
    expect(wrapTarget({ current: -1, count: 4, backwards: true })).toBe(3);
  });

  it("does nothing when nothing inside can take focus", () => {
    expect(wrapTarget({ current: -1, count: 0, backwards: false })).toBeNull();
    expect(wrapTarget({ current: 0, count: 0, backwards: true })).toBeNull();
  });

  it("keeps focus on a single element", () => {
    expect(wrapTarget({ current: 0, count: 1, backwards: false })).toBe(0);
    expect(wrapTarget({ current: 0, count: 1, backwards: true })).toBe(0);
  });
});
