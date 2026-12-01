import { describe, expect, it } from "vitest";
import { filterGroups, groupSettings, matchesSetting, moduleAnchor, ownCount, type SchoolSetting } from "./settings";

const def = (key: string, module: string, allowedScopes: string[], defaultValue: unknown = false) => ({
  key,
  module,
  description: null,
  valueSchema: { type: "boolean" },
  defaultValue,
  allowedScopes,
});

describe("groupSettings", () => {
  const definitions = [
    def("students.password_login.enabled", "students", ["PLATFORM", "COUNTRY", "ORGANIZATION", "SCHOOL"]),
    def("classes.teachers_can_create", "classes", ["SCHOOL"], true),
    def("platform.only", "platform", ["PLATFORM"]),
    def("students.login_code.ttl_days", "students", ["SCHOOL"], 365),
  ];

  it("keeps only settings a school may change", () => {
    const keys = groupSettings(definitions, []).flatMap((g) => g.settings.map((s) => s.key));
    expect(keys).not.toContain("platform.only");
    expect(keys).toHaveLength(3);
  });

  it("groups by module, sorted", () => {
    const groups = groupSettings(definitions, []);
    expect(groups.map((g) => g.module)).toEqual(["classes", "students"]);
    expect(groups[1]?.settings.map((s) => s.key)).toEqual(["students.login_code.ttl_days", "students.password_login.enabled"]);
  });

  it("shows the effective value and its source, else the default", () => {
    const groups = groupSettings(definitions, [
      { key: "classes.teachers_can_create", value: false, source: "SCHOOL" },
      { key: "students.login_code.ttl_days", value: 90, source: "ORGANIZATION" },
    ]);
    const all = groups.flatMap((g) => g.settings);
    expect(all.find((s) => s.key === "classes.teachers_can_create")).toMatchObject({ value: false, source: "SCHOOL" });
    expect(all.find((s) => s.key === "students.login_code.ttl_days")).toMatchObject({ value: 90, source: "ORGANIZATION" });
    expect(all.find((s) => s.key === "students.password_login.enabled")).toMatchObject({ value: false, source: "DEFAULT" });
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
