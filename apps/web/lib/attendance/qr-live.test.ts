import { describe, expect, it } from "vitest";
import { activeEntries, arrivals, formatClockTime, isLate, liveCounts, mergeLive, newestFirst, type LiveEntry } from "./qr-live";

const entry = (id: string, at: string, over: Partial<LiveEntry> = {}): LiveEntry => ({
  checkinId: id,
  personId: `p-${id}`,
  displayName: `Student ${id}`,
  status: "PRESENT",
  checkedInAt: `2026-12-01T08:${at}Z`,
  removed: false,
  ...over,
});

describe("newestFirst", () => {
  it("orders by time, newest first, ties by id", () => {
    const sorted = newestFirst([entry("a", "00:10"), entry("c", "02:00"), entry("b", "02:00")]);
    expect(sorted.map((e) => e.checkinId)).toEqual(["b", "c", "a"]);
  });
  it("does not change its input", () => {
    const input = [entry("a", "00:10"), entry("b", "01:10")];
    newestFirst(input);
    expect(input.map((e) => e.checkinId)).toEqual(["a", "b"]);
  });
});

describe("mergeLive", () => {
  it("adds new check-ins and takes the answer's fields", () => {
    const held = [entry("a", "00:10")];
    const merged = mergeLive(held, [entry("a", "00:10", { status: "LATE", minutesLate: 6 }), entry("b", "01:00")]);
    expect(merged.map((e) => e.checkinId)).toEqual(["b", "a"]);
    expect(merged.find((e) => e.checkinId === "a")?.status).toBe("LATE");
  });
  it("never brings back an entry that was removed, even from an older answer", () => {
    const held = [entry("a", "00:10", { removed: true })];
    const merged = mergeLive(held, [entry("a", "00:10", { removed: false })]);
    expect(merged[0]?.removed).toBe(true);
    expect(activeEntries(merged)).toHaveLength(0);
  });
  it("marks an entry removed when the answer says so", () => {
    const merged = mergeLive([entry("a", "00:10")], [entry("a", "00:10", { removed: true })]);
    expect(merged[0]?.removed).toBe(true);
  });
  it("keeps entries the answer does not mention", () => {
    expect(mergeLive([entry("a", "00:10"), entry("b", "00:20")], [entry("b", "00:20")]).map((e) => e.checkinId)).toEqual(["b", "a"]);
  });
});

describe("formatClockTime", () => {
  it("shows the time in the school's zone", () => {
    expect(formatClockTime("2026-12-01T08:03:00Z", "Africa/Addis_Ababa", "en-GB")).toBe("11:03");
    expect(formatClockTime("2026-12-01T08:03:00Z", "UTC", "en-GB")).toBe("08:03");
  });
  it("copes with a broken instant and an unknown zone", () => {
    expect(formatClockTime("nope", "UTC", "en")).toBe("");
    expect(formatClockTime("2026-12-01T08:03:00Z", "Not/AZone", "en-GB")).toBe("08:03");
  });
});

describe("arrivals and counts", () => {
  it("lists only new, still-active entries", () => {
    const before = [entry("a", "00:10")];
    const after = [entry("a", "00:10"), entry("b", "00:20"), entry("c", "00:30", { removed: true })];
    expect(arrivals(before, after).map((e) => e.checkinId)).toEqual(["b"]);
    expect(arrivals(after, after)).toEqual([]);
  });
  it("counts present and late without the removed", () => {
    const list = [entry("a", "00:10"), entry("b", "00:20", { status: "LATE" }), entry("c", "00:30", { removed: true })];
    expect(liveCounts(list)).toEqual({ present: 1, late: 1, total: 2 });
    expect(isLate(list[1]!)).toBe(true);
    expect(isLate(list[0]!)).toBe(false);
  });
});
