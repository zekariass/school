import { describe, expect, it } from "vitest";
import {
  PROVIDER_ID,
  SECRET_NAME,
  changedLimits,
  configTemplate,
  limitProblem,
  parseConfigText,
  parseDenyPrefixes,
  smsNeedsAttention,
  splitProblem,
  summarizeDelivery,
  type SmsLimit,
  type SmsOverview,
} from "./sms";

const limit = (over: Partial<SmsLimit> = {}): SmsLimit => ({ key: "sms.budget.hourly", value: 300, min: 1, max: 5000, defaultValue: 300, perCountry: true, ...over });

describe("limits and their safe bounds", () => {
  it("accepts the bounds and refuses a value outside them or not a whole number", () => {
    expect(limitProblem(limit(), "1")).toBeNull();
    expect(limitProblem(limit(), "5000")).toBeNull();
    expect(limitProblem(limit(), "0")).toBe("tooLow");
    expect(limitProblem(limit(), "5001")).toBe("tooHigh");
    expect(limitProblem(limit(), "")).toBe("empty");
    expect(limitProblem(limit(), "12.5")).toBe("notWhole");
    expect(limitProblem(limit(), "-3")).toBe("notWhole");
    expect(limitProblem(limit(), "1e3")).toBe("notWhole");
    expect(limitProblem(limit({ min: 20, max: 600 }), "19")).toBe("tooLow");
  });

  it("sends only the valid values that differ from the stored ones", () => {
    const limits = [limit(), limit({ key: "sms.budget.daily", value: 2000, max: 50000 }), limit({ key: "sms.per_country_per_minute", value: 60, max: 300 })];
    expect(changedLimits(limits, { "sms.budget.hourly": "400", "sms.budget.daily": "2000", "sms.per_country_per_minute": "9999" })).toEqual({ "sms.budget.hourly": 400 });
    expect(changedLimits(limits, {})).toEqual({});
  });
});

describe("the deny list", () => {
  const baseline = ["+979", "+882"];
  it("reads prefixes separated by lines, commas or spaces and keeps each once", () => {
    expect(parseDenyPrefixes("+979\n+882, +25399 +25399", baseline)).toEqual({ ok: true, prefixes: ["+979", "+882", "+25399"] });
  });
  it("refuses a malformed prefix, a list without the baseline and too many prefixes", () => {
    expect(parseDenyPrefixes("+979\n+882\n0979", baseline)).toEqual({ ok: false, problem: "invalid" });
    expect(parseDenyPrefixes("+979", baseline)).toEqual({ ok: false, problem: "baseline" });
    expect(parseDenyPrefixes("", baseline)).toEqual({ ok: false, problem: "baseline" });
    const many = Array.from({ length: 201 }, (_, i) => `+${1000 + i}`).join("\n");
    expect(parseDenyPrefixes(`${many}\n+979\n+882`, baseline)).toEqual({ ok: false, problem: "tooMany" });
  });
});

describe("provider configuration", () => {
  it("parses a JSON object and nothing else", () => {
    expect(parseConfigText('{"a": 1}')).toEqual({ ok: true, value: { a: 1 } });
    expect(parseConfigText("[1]")).toEqual({ ok: false });
    expect(parseConfigText("nope")).toEqual({ ok: false });
    expect(parseConfigText("null")).toEqual({ ok: false });
  });
  it("starts from templates that hold only names of environment variables and placeholders", () => {
    for (const kind of ["HTTP_GATEWAY", "AFRICASTALKING"] as const) {
      const text = configTemplate(kind);
      expect(parseConfigText(text).ok).toBe(true);
      for (const name of text.match(/SCHOOL_SMS_SECRET_[A-Z0-9_]+/g) ?? []) expect(SECRET_NAME.test(name)).toBe(true);
    }
  });
  it("checks provider ids and secret names the way the API does", () => {
    expect(PROVIDER_ID.test("my-gateway")).toBe(true);
    expect(PROVIDER_ID.test("My_Gateway")).toBe(false);
    expect(PROVIDER_ID.test("a")).toBe(false);
    expect(SECRET_NAME.test("SCHOOL_SMS_SECRET_AT_KEY")).toBe(true);
    expect(SECRET_NAME.test("DB_PASSWORD")).toBe(false);
  });
  it("splits a problem into its code and the provider it names", () => {
    expect(splitProblem("provider_not_ready:gw")).toEqual({ code: "provider_not_ready", subject: "gw" });
    expect(splitProblem("no_provider")).toEqual({ code: "no_provider" });
  });
});

describe("the delivery summary", () => {
  it("folds counts per provider and country and computes the delivery rate from final receipts only", () => {
    const totals = summarizeDelivery([
      { providerId: "a", countryCode: "AA", eventType: "SEND", status: "ACCEPTED", count: 8 },
      { providerId: "a", countryCode: "AA", eventType: "SEND", status: "FAILED_TRANSIENT", count: 3 },
      { providerId: "a", countryCode: "AA", eventType: "SEND", status: "FAILED_PROVIDER", count: 1 },
      { providerId: "a", countryCode: "AA", eventType: "RECEIPT", status: "DELIVERED", count: 6 },
      { providerId: "a", countryCode: "AA", eventType: "RECEIPT", status: "UNDELIVERED", count: 2 },
      { providerId: "b", countryCode: "AA", eventType: "SEND", status: "REJECTED", count: 2 },
      { providerId: "", countryCode: "AA", eventType: "SEND", status: "THROTTLED", count: 5 },
      { providerId: "", countryCode: "AA", eventType: "SEND", status: "SKIPPED", count: 1 },
    ]);
    expect(totals).toMatchObject({ accepted: 8, failed: 4, delivered: 6, undelivered: 2, rejected: 2, refused: 6 });
    expect(totals.deliveryRate).toBe(0.75);
    expect(totals.rows.map((r) => r.providerId)).toEqual(["", "a", "b"]);
    expect(totals.rows[1]).toMatchObject({ accepted: 8, failed: 4, delivered: 6 });
  });
  it("has no rate without receipts", () => {
    expect(summarizeDelivery([]).deliveryRate).toBeNull();
    expect(summarizeDelivery([{ providerId: "a", countryCode: "AA", eventType: "SEND", status: "ACCEPTED", count: 1 }]).deliveryRate).toBeNull();
  });
});

describe("what needs a look", () => {
  const overview = (countries: Partial<SmsOverview["countries"][number]>[]): SmsOverview =>
    ({
      providers: [],
      limits: [],
      denyPrefixes: [],
      baselineDenyPrefixes: [],
      countries: countries.map((c) => ({ countryCode: "AA", name: "Aland", countryEnabled: true, signinEnabled: false, providerIds: [], ready: false, problems: [], limits: [], ...c })),
    }) as SmsOverview;
  it("flags an open alert or a country that is on but not ready", () => {
    expect(smsNeedsAttention(overview([{ signinEnabled: true, ready: false }]), [])).toBe(true);
    expect(smsNeedsAttention(overview([{ signinEnabled: true, ready: true }]), [])).toBe(false);
    expect(smsNeedsAttention(overview([{ signinEnabled: false }]), [])).toBe(false);
    expect(smsNeedsAttention(overview([]), [{ id: "x", kind: "BUDGET_DAILY", firstSeenAt: "", lastSeenAt: "", occurrences: 1 }])).toBe(true);
  });
});
