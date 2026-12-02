import { describe, expect, it } from "vitest";
import { defaultTab, timetableTabs } from "./access";

describe("timetable tabs", () => {
  it("offers nothing while the timetable is off or unknown", () => {
    expect(timetableTabs(undefined)).toEqual([]);
    expect(timetableTabs({ enabled: false, canManage: true })).toEqual([]);
    expect(defaultTab({ enabled: false, canManage: true }, true)).toBeNull();
  });

  it("gives readers their lessons and a class's week", () => {
    expect(timetableTabs({ enabled: true, canManage: false })).toEqual(["my", "class"]);
  });

  it("gives managers the teacher and room weeks, the changes, the versions and the setup as well", () => {
    expect(timetableTabs({ enabled: true, canManage: true })).toEqual(["my", "class", "teachers", "rooms", "changes", "versions", "setup"]);
  });

  it("opens a manager who does not teach on the versions, everyone else on their own lessons", () => {
    expect(defaultTab({ enabled: true, canManage: true }, false)).toBe("versions");
    expect(defaultTab({ enabled: true, canManage: true }, true)).toBe("my");
    expect(defaultTab({ enabled: true, canManage: false }, false)).toBe("my");
  });
});
