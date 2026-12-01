import { describe, expect, it } from "vitest";
import { filterGroups, groupSettings, matchesSetting, moduleAnchor, ownCount, type SchoolSetting } from "./settings";

const def = (key: string, module: string, description?: string) => ({ key, module, description, valueSchema: { type: "boolean" }, defaultValue: false, allowedScopes: ["SCHOOL"] });

const groups = groupSettings(
  [
    def("announcements.channel.sms.enabled", "announcements", "Allow SMS as a channel"),
    def("attendance.notify_guardians", "attendance", "Tell guardians"),
    def("attendance.lock_days", "attendance"),
    { ...def("platform.only", "platform"), allowedScopes: ["PLATFORM"] },
  ],
  [{ key: "attendance.lock_days", value: 3, source: "SCHOOL" }],
);
const texts = (s: SchoolSetting) => ({ title: s.key === "attendance.notify_guardians" ? "Notify guardians" : null, description: null });

describe("the school settings page logic", () => {
  it("groups only what a school may set, by module", () => {
    expect(groups.map((g) => g.module)).toEqual(["announcements", "attendance"]);
  });

  it("searches the key, the localized title and the description, ignoring case", () => {
    const all = groups.flatMap((g) => g.settings);
    const hit = (query: string) => all.filter((s) => matchesSetting(s, texts(s), { query, ownOnly: false })).map((s) => s.key);
    expect(hit("SMS")).toEqual(["announcements.channel.sms.enabled"]);
    expect(hit("notify guardians")).toEqual(["attendance.notify_guardians"]);
    expect(hit("lock_days")).toEqual(["attendance.lock_days"]);
    expect(hit("  ")).toHaveLength(3);
    expect(hit("nothing like this")).toEqual([]);
  });

  it("can show only the settings the school set itself, and drops empty groups", () => {
    const own = filterGroups(groups, { query: "", ownOnly: true }, texts);
    expect(own.map((g) => [g.module, g.settings.map((s) => s.key)])).toEqual([["attendance", ["attendance.lock_days"]]]);
    expect(filterGroups(groups, { query: "sms", ownOnly: false }, texts).map((g) => g.module)).toEqual(["announcements"]);
    expect(filterGroups(groups, { query: "zzz", ownOnly: false }, texts)).toEqual([]);
  });

  it("counts a group's own settings and makes a safe anchor id", () => {
    expect(ownCount(groups[1]!)).toBe(1);
    expect(ownCount(groups[0]!)).toBe(0);
    expect(moduleAnchor("attendance")).toBe("settings-attendance");
    expect(moduleAnchor("a b/c")).toBe("settings-a-b-c");
  });
});

const pageDef = (key: string, module: string, description?: string) => ({ key, module, description, valueSchema: { type: "boolean" }, defaultValue: false, allowedScopes: ["SCHOOL"] });

const pageGroups = groupSettings(
  [
    pageDef("announcements.channel.sms.enabled", "announcements", "Allow SMS as a channel"),
    pageDef("attendance.notify_guardians", "attendance", "Tell guardians"),
    pageDef("attendance.lock_days", "attendance"),
    { ...pageDef("platform.only", "platform"), allowedScopes: ["PLATFORM"] },
  ],
  [{ key: "attendance.lock_days", value: 3, source: "SCHOOL" }],
);
const texts = (s: SchoolSetting) => ({ title: s.key === "attendance.notify_guardians" ? "Notify guardians" : null, description: null });

describe("the school settings page logic", () => {
  it("groups only what a school may set, by module", () => {
    expect(pageGroups.map((g) => g.module)).toEqual(["announcements", "attendance"]);
  });

  it("searches the key, the localized title and the description, ignoring case", () => {
    const all = pageGroups.flatMap((g) => g.settings);
    const hit = (query: string) => all.filter((s) => matchesSetting(s, texts(s), { query, ownOnly: false })).map((s) => s.key);
    expect(hit("SMS")).toEqual(["announcements.channel.sms.enabled"]);
    expect(hit("notify guardians")).toEqual(["attendance.notify_guardians"]);
    expect(hit("lock_days")).toEqual(["attendance.lock_days"]);
    expect(hit("  ")).toHaveLength(3);
    expect(hit("nothing like this")).toEqual([]);
  });

  it("can show only the settings the school set itself, and drops empty groups", () => {
    const own = filterGroups(pageGroups, { query: "", ownOnly: true }, texts);
    expect(own.map((g) => [g.module, g.settings.map((s) => s.key)])).toEqual([["attendance", ["attendance.lock_days"]]]);
    expect(filterGroups(pageGroups, { query: "sms", ownOnly: false }, texts).map((g) => g.module)).toEqual(["announcements"]);
    expect(filterGroups(pageGroups, { query: "zzz", ownOnly: false }, texts)).toEqual([]);
  });

  it("counts a group's own settings and makes a safe anchor id", () => {
    expect(ownCount(pageGroups[1]!)).toBe(1);
    expect(ownCount(pageGroups[0]!)).toBe(0);
    expect(moduleAnchor("attendance")).toBe("settings-attendance");
    expect(moduleAnchor("a b/c")).toBe("settings-a-b-c");
  });
});
