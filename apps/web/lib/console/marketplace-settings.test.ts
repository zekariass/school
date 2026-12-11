import type { components } from "@school/api-client";
import { describe, expect, it } from "vitest";
import { durationsOf, effectiveValue, fxCurrencyOf, groupSettings, isChanged, marketSpecOf, nameKeyOf, parseSettingText, valueToText } from "./marketplace-settings";

type Definition = components["schemas"]["SettingDefinitionResponse"];

const def = (key: string, valueSchema: unknown, defaultValue: unknown, allowedScopes: Definition["allowedScopes"] = ["PLATFORM", "COUNTRY"]): Definition =>
  ({ key, module: "tutoring", valueSchema, defaultValue, allowedScopes, description: `about ${key}` }) as Definition;

const BOOL = { type: "boolean" };
const BPS = { type: "integer", minimum: 0, maximum: 5000 };
const FX = { type: ["number", "null"], minimum: 0.000001, maximum: 1000000000 };
const MODE = { type: "string", enum: ["FREE", "PAID"] };
const CUR = { type: "string", pattern: "^[A-Z]{3}$" };
const DURATIONS = { type: "array", minItems: 1, maxItems: 8, items: { type: "integer", minimum: 5, maximum: 480 } };

describe("the editor of a setting", () => {
  it("is read from the definition's value schema, floors and ceilings included", () => {
    expect(marketSpecOf(BOOL)).toEqual({ kind: "boolean" });
    expect(marketSpecOf(BPS)).toEqual({ kind: "integer", min: 0, max: 5000 });
    expect(marketSpecOf(DURATIONS)).toEqual({ kind: "integerList", min: 5, max: 480, minItems: 1, maxItems: 8 });
    expect(marketSpecOf(FX)).toEqual({ kind: "decimal", min: 0.000001, max: 1000000000, nullable: true });
    expect(marketSpecOf({ type: "number", minimum: 1 })).toEqual({ kind: "decimal", min: 1, max: undefined, nullable: false });
    expect(marketSpecOf(MODE)).toEqual({ kind: "choice", options: ["FREE", "PAID"] });
    expect(marketSpecOf(CUR)).toEqual({ kind: "code", pattern: "^[A-Z]{3}$" });
  });

  it("has none for an object or a list of text", () => {
    expect(marketSpecOf({ type: "object" })).toBeNull();
    expect(marketSpecOf({ type: "array", items: { type: "string" } })).toBeNull();
    expect(marketSpecOf(null)).toBeNull();
  });
});

describe("the sections", () => {
  const definitions = [
    def("tutoring.enabled", BOOL, false),
    def("tutoring.commission_bps", BPS, 1500),
    def("tutoring.commission_enabled", BOOL, true),
    def("classroom.cost.fx.KES", FX, null, ["PLATFORM"]),
    def("classroom.cost.fx.ETB", FX, null, ["PLATFORM"]),
    def("classroom.cost.currency", CUR, "USD", ["PLATFORM"]),
    def("tutor_listing.mode", MODE, "PAID"),
    def("tutoring.durations", DURATIONS, [30, 60]),
    def("tutoring.something_else", BPS, 1),
  ];

  it("puts each known key in its section, in the fixed order, with the exchange rates after them by currency", () => {
    const groups = groupSettings(definitions, "PLATFORM");
    expect(groups.map((g) => g.id)).toEqual(["commission", "listing", "money", "lessons", "switches"]);
    const keys = (id: string) => groups.find((g) => g.id === id)!.rows.map((r) => r.definition.key);
    expect(keys("commission")).toEqual(["tutoring.commission_enabled", "tutoring.commission_bps", "classroom.cost.currency", "classroom.cost.fx.ETB", "classroom.cost.fx.KES"]);
    expect(keys("listing")).toEqual(["tutor_listing.mode"]);
    expect(keys("money")).toEqual([]);
    expect(keys("lessons")).toEqual(["tutoring.durations"]);
    expect(keys("switches")).toEqual(["tutoring.enabled"]);
    // A key the screen does not know is not shown here (it stays on the generic settings page).
    expect(groups.flatMap((g) => g.rows).some((r) => r.definition.key === "tutoring.something_else")).toBe(false);
  });

  it("shows only what the chosen scope allows", () => {
    const groups = groupSettings(definitions, "COUNTRY");
    const keys = groups.flatMap((g) => g.rows.map((r) => r.definition.key));
    expect(keys).not.toContain("classroom.cost.fx.ETB");
    expect(keys).not.toContain("classroom.cost.currency");
    expect(keys).toContain("tutoring.commission_bps");
  });

  it("names exchange rates by their currency and the others by a catalog key", () => {
    expect(fxCurrencyOf("classroom.cost.fx.ETB")).toBe("ETB");
    expect(fxCurrencyOf("classroom.cost.currency")).toBeNull();
    expect(nameKeyOf("classroom.cost.video_per_minute_micro_usd")).toBe("classroom__cost__video_per_minute_micro_usd");
  });
});

describe("the value a scope works with", () => {
  it("is its own, else the platform's, else the default", () => {
    const own = new Map<string, unknown>([["a", 1]]);
    const platform = new Map<string, unknown>([["a", 2], ["b", 3]]);
    expect(effectiveValue("a", own, platform, 9)).toEqual({ value: 1, from: "OWN" });
    expect(effectiveValue("b", own, platform, 9)).toEqual({ value: 3, from: "PLATFORM" });
    expect(effectiveValue("c", own, platform, 9)).toEqual({ value: 9, from: "DEFAULT" });
  });
});

describe("typed values", () => {
  const fx = marketSpecOf(FX)!;
  const bool = marketSpecOf(BOOL)!;
  const mode = marketSpecOf(MODE)!;
  const cur = marketSpecOf(CUR)!;
  const bps = marketSpecOf(BPS)!;

  it("takes a rate as a decimal within its bounds, and empty as no rate", () => {
    expect(parseSettingText(fx, "130.5")).toEqual({ ok: true, value: 130.5 });
    expect(parseSettingText(fx, "  ")).toEqual({ ok: true, value: null });
    expect(parseSettingText(fx, "0")).toEqual({ ok: false, problem: "range" });
    expect(parseSettingText(fx, "1,5")).toEqual({ ok: false, problem: "notNumber" });
    expect(valueToText(fx, null)).toBe("");
    expect(valueToText(fx, 130.5)).toBe("130.5");
  });

  it("takes a switch and a choice only from their options", () => {
    expect(parseSettingText(bool, "true")).toEqual({ ok: true, value: true });
    expect(parseSettingText(bool, "yes")).toEqual({ ok: false, problem: "choice" });
    expect(parseSettingText(mode, "FREE")).toEqual({ ok: true, value: "FREE" });
    expect(parseSettingText(mode, "MAYBE")).toEqual({ ok: false, problem: "choice" });
    expect(valueToText(bool, false)).toBe("false");
  });

  it("checks a code against the definition's pattern, upper-cased", () => {
    expect(parseSettingText(cur, "usd")).toEqual({ ok: true, value: "USD" });
    expect(parseSettingText(cur, "US")).toEqual({ ok: false, problem: "pattern" });
    expect(parseSettingText(cur, "")).toEqual({ ok: false, problem: "required" });
  });

  it("offers Save only for a different value", () => {
    expect(isChanged(bps, "1500", 1500)).toBe(false);
    expect(isChanged(bps, "1600", 1500)).toBe(true);
    expect(isChanged(fx, "", null)).toBe(false);
    expect(isChanged(fx, "", undefined)).toBe(false);
    expect(isChanged(fx, "2", null)).toBe(true);
    expect(isChanged(bool, "false", true)).toBe(true);
  });

  it("reads the lesson lengths for the price-floor sample", () => {
    expect(durationsOf([60, 30, 30, 0, "x", 45])).toEqual([30, 45, 60]);
    expect(durationsOf(undefined)).toEqual([]);
  });
});
