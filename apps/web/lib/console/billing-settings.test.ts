import { describe, expect, it } from "vitest";
import { billingSettings, isChanged, parseSettingText, specOf, valueToText } from "./billing-settings";

const DAYS = { type: "integer", minimum: 0, maximum: 90 };
const LIST = { type: "array", minItems: 0, maxItems: 5, items: { type: "integer", minimum: 1, maximum: 60 } };

describe("specOf", () => {
  it("reads the floor and ceiling from the definition's value schema, never from code", () => {
    expect(specOf(DAYS)).toEqual({ kind: "integer", min: 0, max: 90 });
    expect(specOf(LIST)).toEqual({ kind: "integerList", min: 1, max: 60, minItems: 0, maxItems: 5 });
    expect(specOf({ type: "integer" })).toEqual({ kind: "integer", min: undefined, max: undefined });
  });

  it("leaves anything else to the generic settings page", () => {
    expect(specOf({ type: "boolean" })).toBeNull();
    expect(specOf({ type: "string" })).toBeNull();
    expect(specOf({ type: "array", items: { type: "string" } })).toBeNull();
    expect(specOf(null)).toBeNull();
  });
});

describe("parseSettingText", () => {
  const days = specOf(DAYS)!;
  const list = specOf(LIST)!;

  it("accepts a whole number inside the range, edges included", () => {
    expect(parseSettingText(days, "14")).toEqual({ ok: true, value: 14 });
    expect(parseSettingText(days, " 0 ")).toEqual({ ok: true, value: 0 });
    expect(parseSettingText(days, "90")).toEqual({ ok: true, value: 90 });
  });

  it("refuses text, decimals, and numbers outside the floor or ceiling", () => {
    expect(parseSettingText(days, "")).toEqual({ ok: false, problem: "notNumber" });
    expect(parseSettingText(days, "1.5")).toEqual({ ok: false, problem: "notNumber" });
    expect(parseSettingText(days, "ten")).toEqual({ ok: false, problem: "notNumber" });
    expect(parseSettingText(days, "91")).toEqual({ ok: false, problem: "range" });
    expect(parseSettingText(days, "-1")).toEqual({ ok: false, problem: "range" });
  });

  it("reads a list separated by commas or spaces, in the order typed", () => {
    expect(parseSettingText(list, "7, 1")).toEqual({ ok: true, value: [7, 1] });
    expect(parseSettingText(list, "7 1;3")).toEqual({ ok: true, value: [7, 1, 3] });
    expect(parseSettingText(list, "")).toEqual({ ok: true, value: [] });
  });

  it("checks the number of values, each value's range and repeats", () => {
    expect(parseSettingText(list, "1,2,3,4,5,6")).toEqual({ ok: false, problem: "count" });
    expect(parseSettingText(list, "0")).toEqual({ ok: false, problem: "range" });
    expect(parseSettingText(list, "61")).toEqual({ ok: false, problem: "range" });
    expect(parseSettingText(list, "7,7")).toEqual({ ok: false, problem: "duplicate" });
    expect(parseSettingText(list, "7,x")).toEqual({ ok: false, problem: "notNumber" });
    expect(parseSettingText(specOf({ ...LIST, minItems: 1 })!, "")).toEqual({ ok: false, problem: "count" });
  });
});

describe("what is shown and what counts as a change", () => {
  const days = specOf(DAYS)!;
  const list = specOf(LIST)!;

  it("shows stored values as text", () => {
    expect(valueToText(days, 14)).toBe("14");
    expect(valueToText(list, [7, 1])).toBe("7, 1");
    expect(valueToText(list, [])).toBe("");
  });

  it("offers Save only when the value differs from the stored one", () => {
    expect(isChanged(days, "14", 14)).toBe(false);
    expect(isChanged(days, " 14 ", 14)).toBe(false);
    expect(isChanged(days, "15", 14)).toBe(true);
    expect(isChanged(list, "7,1", [7, 1])).toBe(false);
    expect(isChanged(list, "1, 7", [7, 1])).toBe(true);
    // A value that cannot be saved still counts as an edit, so the person sees why.
    expect(isChanged(days, "abc", 14)).toBe(true);
  });
});

describe("billingSettings", () => {
  const def = (key: string, valueSchema: unknown, allowedScopes = ["PLATFORM", "COUNTRY"]) => ({ key, valueSchema, allowedScopes, module: "tutors", defaultValue: 1 });

  it("keeps the numeric tutor listing and directory settings, the lifecycle first then the limits, unknown ones last", () => {
    const rows = billingSettings([
      def("tutor_directory.enabled", { type: "boolean" }),
      def("tutor_listing.trial_days", DAYS),
      def("school.something", DAYS),
      def("tutor_listing.renewal_reminder_days", LIST),
      def("tutor_directory.search_per_hour", { type: "integer", minimum: 5, maximum: 600 }),
      def("tutor_listing.future_limit", DAYS),
      def("tutor_listing.school_only", DAYS, ["SCHOOL"]),
    ] as never);
    expect(rows.map((r) => r.definition.key)).toEqual([
      "tutor_listing.trial_days",
      "tutor_listing.renewal_reminder_days",
      "tutor_directory.search_per_hour",
      "tutor_listing.future_limit",
    ]);
  });
});
