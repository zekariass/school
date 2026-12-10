import { describe, expect, it } from "vitest";
import {
  buildPriceRequest,
  canRetire,
  canVoid,
  cleanFilters,
  currencyDigitsOf,
  digitsFor,
  displayState,
  groupPrices,
  invoiceTone,
  isReversal,
  parseTutorId,
  retireInstant,
  tutorPlans,
  type PlanPrice,
} from "./billing";

const NOW = new Date("2026-12-09T10:00:00Z");

function price(over: Partial<PlanPrice> = {}): PlanPrice {
  return {
    id: "p-1",
    planCode: "TUTOR_PRO",
    countryCode: "AA",
    currencyCode: "XAA",
    amountMinor: 150000,
    kind: "STANDARD",
    effectiveFrom: "2026-12-01T00:00:00Z",
    state: "CURRENT",
    createdAt: "2026-11-30T00:00:00Z",
    ...over,
  } as PlanPrice;
}

const input = { kind: "STANDARD" as const, countryCode: "AA", currencyCode: "XAA", amount: "1500", effectiveFrom: "", effectiveUntil: "" };

describe("buildPriceRequest", () => {
  it("turns the typed amount into whole minor units with the currency's decimals, no floats", () => {
    const two = buildPriceRequest({ ...input, amount: "1,250.50" }, 2, "UTC", NOW);
    expect(two).toMatchObject({ ok: true, body: { amountMinor: 125050, countryCode: "AA", currencyCode: "XAA", kind: "STANDARD" } });
    // 0.29 * 100 is 28.999999999999996 in floating point: the parser works on the digits.
    expect(buildPriceRequest({ ...input, amount: "0.29" }, 2, "UTC", NOW)).toMatchObject({ ok: true, body: { amountMinor: 29 } });
    // Decimals come from the reference data, not from the code: none, and three.
    expect(buildPriceRequest({ ...input, amount: "1500" }, 0, "UTC", NOW)).toMatchObject({ ok: true, body: { amountMinor: 1500 } });
    expect(buildPriceRequest({ ...input, amount: "1.234" }, 3, "UTC", NOW)).toMatchObject({ ok: true, body: { amountMinor: 1234 } });
  });

  it("refuses an amount with too many decimals, text, nothing and zero", () => {
    expect(buildPriceRequest({ ...input, amount: "1.2345" }, 2, "UTC", NOW)).toEqual({ ok: false, problems: { amount: "amountInvalid" } });
    expect(buildPriceRequest({ ...input, amount: "12.5" }, 0, "UTC", NOW)).toEqual({ ok: false, problems: { amount: "amountInvalid" } });
    expect(buildPriceRequest({ ...input, amount: "abc" }, 2, "UTC", NOW)).toEqual({ ok: false, problems: { amount: "amountInvalid" } });
    expect(buildPriceRequest({ ...input, amount: "" }, 2, "UTC", NOW)).toEqual({ ok: false, problems: { amount: "amountInvalid" } });
    expect(buildPriceRequest({ ...input, amount: "0" }, 2, "UTC", NOW)).toEqual({ ok: false, problems: { amount: "amountZero" } });
  });

  it("reads the start as the wall clock of the given zone and leaves it out when empty (the API's default is now)", () => {
    const none = buildPriceRequest(input, 2, "UTC", NOW);
    expect(none.ok && "effectiveFrom" in none.body).toBe(false);
    const berlin = buildPriceRequest({ ...input, effectiveFrom: "2027-01-01T09:00" }, 2, "Europe/Berlin", NOW);
    expect(berlin).toMatchObject({ ok: true, body: { effectiveFrom: "2027-01-01T08:00:00.000Z" } });
    expect(buildPriceRequest({ ...input, effectiveFrom: "2026-12-01T09:00" }, 2, "UTC", NOW)).toEqual({ ok: false, problems: { effectiveFrom: "effectivePast" } });
    expect(buildPriceRequest({ ...input, effectiveFrom: "tomorrow" }, 2, "UTC", NOW)).toEqual({ ok: false, problems: { effectiveFrom: "effectiveInvalid" } });
  });

  it("needs an end after the start for a promotion and sends none for a standard price", () => {
    const promo = { ...input, kind: "PROMOTION" as const };
    expect(buildPriceRequest(promo, 2, "UTC", NOW)).toEqual({ ok: false, problems: { effectiveUntil: "untilRequired" } });
    expect(buildPriceRequest({ ...promo, effectiveFrom: "2027-01-01T00:00", effectiveUntil: "2026-12-31T00:00" }, 2, "UTC", NOW)).toEqual({
      ok: false,
      problems: { effectiveUntil: "untilBeforeStart" },
    });
    expect(buildPriceRequest({ ...promo, effectiveUntil: "2027-02-01T00:00" }, 2, "UTC", NOW)).toMatchObject({
      ok: true,
      body: { kind: "PROMOTION", effectiveUntil: "2027-02-01T00:00:00.000Z" },
    });
    // An end typed for a standard price is ignored, not sent.
    const standard = buildPriceRequest({ ...input, effectiveUntil: "2027-02-01T00:00" }, 2, "UTC", NOW);
    expect(standard.ok && "effectiveUntil" in standard.body).toBe(false);
  });
});

describe("retireInstant", () => {
  it("is now when empty, the zone's wall clock otherwise, and never in the past", () => {
    expect(retireInstant("", "UTC", NOW)).toEqual({ ok: true });
    expect(retireInstant("2027-03-01T12:00", "Africa/Nairobi", NOW)).toEqual({ ok: true, at: "2027-03-01T09:00:00.000Z" });
    expect(retireInstant("2026-01-01T12:00", "UTC", NOW)).toEqual({ ok: false, problem: "effectivePast" });
    expect(retireInstant("soon", "UTC", NOW)).toEqual({ ok: false, problem: "effectiveInvalid" });
  });
});

describe("groupPrices", () => {
  const prices = [
    price({ id: "a", amountMinor: 100000, state: "SUPERSEDED", effectiveFrom: "2026-01-01T00:00:00Z" }),
    price({ id: "b", amountMinor: 150000, state: "CURRENT", effectiveFrom: "2026-06-01T00:00:00Z" }),
    price({ id: "c", amountMinor: 120000, kind: "PROMOTION", state: "CURRENT", effectiveFrom: "2026-12-01T00:00:00Z", effectiveUntil: "2027-01-31T00:00:00Z" }),
    price({ id: "d", amountMinor: 180000, state: "SCHEDULED", effectiveFrom: "2027-06-01T00:00:00Z" }),
    price({ id: "e", amountMinor: 90000, kind: "PROMOTION", state: "EXPIRED", effectiveFrom: "2026-03-01T00:00:00Z", effectiveUntil: "2026-04-01T00:00:00Z" }),
    price({ id: "f", countryCode: "BB", currencyCode: "XBB", state: "RETIRED", retiredAt: "2026-05-01T00:00:00Z" }),
  ];

  it("splits a country into what is in force, what is scheduled and the history, nothing dropped", () => {
    const [aa] = groupPrices(prices, ["AA"]);
    expect(aa!.standard?.id).toBe("b");
    expect(aa!.promotion?.id).toBe("c");
    expect(aa!.scheduled.map((p) => p.id)).toEqual(["d"]);
    expect(aa!.history.map((p) => p.id)).toEqual(["e", "a"]);
    expect(aa!.canSubscribe).toBe(true);
    expect(1 + 1 + aa!.scheduled.length + aa!.history.length).toBe(5);
  });

  it("moves a scheduled price that was withdrawn at its start into the history, shown as retired", () => {
    const withdrawn = price({ id: "w", state: "SCHEDULED", effectiveFrom: "2027-06-01T00:00:00Z", retiredAt: "2027-06-01T00:00:00Z" });
    const [aa] = groupPrices([price({ id: "b" }), withdrawn], ["AA"]);
    expect(aa!.scheduled).toEqual([]);
    expect(aa!.history.map((p) => p.id)).toEqual(["w"]);
    expect(displayState(withdrawn)).toBe("RETIRED");
    // A scheduled price retired later than its start still starts, so it stays scheduled.
    const later = price({ id: "l", state: "SCHEDULED", effectiveFrom: "2027-06-01T00:00:00Z", retiredAt: "2027-09-01T00:00:00Z" });
    expect(groupPrices([price({ id: "b" }), later], ["AA"])[0]!.scheduled.map((p) => p.id)).toEqual(["l"]);
    expect(displayState(later)).toBe("SCHEDULED");
  });

  it("says a country cannot subscribe without a standard price in force, whatever its history or promotions", () => {
    const groups = groupPrices(prices, ["AA", "BB", "CC"]);
    const bb = groups.find((g) => g.countryCode === "BB")!;
    expect(bb.canSubscribe).toBe(false);
    expect(bb.standard).toBeUndefined();
    expect(bb.history.map((p) => p.id)).toEqual(["f"]);
    const cc = groups.find((g) => g.countryCode === "CC")!;
    expect(cc).toMatchObject({ canSubscribe: false, scheduled: [], history: [] });
    // A promotion alone is not a price a tutor can subscribe at.
    expect(groupPrices([prices[2]!], ["AA"])[0]!.canSubscribe).toBe(false);
    // A scheduled price is not yet in force.
    expect(groupPrices([prices[3]!], ["AA"])[0]!.canSubscribe).toBe(false);
  });

  it("lists the given countries first, then any other country that has prices", () => {
    expect(groupPrices(prices, ["CC", "AA"]).map((g) => g.countryCode)).toEqual(["CC", "AA", "BB"]);
  });

  it("offers a retirement only for a version in force or waiting that has none set", () => {
    expect(canRetire(price({ state: "CURRENT" }))).toBe(true);
    expect(canRetire(price({ state: "SCHEDULED" }))).toBe(true);
    expect(canRetire(price({ state: "CURRENT", retiredAt: "2027-01-01T00:00:00Z" }))).toBe(false);
    for (const state of ["SUPERSEDED", "EXPIRED", "RETIRED"] as const) expect(canRetire(price({ state }))).toBe(false);
  });
});

describe("currency decimals", () => {
  it("come from the reference data first", () => {
    const digits = currencyDigitsOf([{ currency: { code: "XAA", minorUnits: 3 } }, { currency: { code: "XBB", minorUnits: 0 } }] as never);
    expect(digitsFor(digits, "XAA")).toBe(3);
    expect(digitsFor(digits, "XBB")).toBe(0);
    expect(digitsFor(digits, "USD")).toBe(2);
  });
});

describe("invoices", () => {
  it("accepts only a UUID as the tutor filter", () => {
    expect(parseTutorId(" 0195F3A0-1B2C-7D3E-8F40-5A6B7C8D9E0F ")).toBe("0195f3a0-1b2c-7d3e-8f40-5a6b7c8d9e0f");
    expect(parseTutorId("Abebe Kebede")).toBeNull();
    expect(parseTutorId("0911223344")).toBeNull();
    expect(parseTutorId("")).toBeNull();
  });

  it("voids an open or paid invoice, reverses a paid one and does nothing for a void one", () => {
    expect(canVoid({ status: "ISSUED" })).toBe(true);
    expect(canVoid({ status: "PAID" })).toBe(true);
    expect(canVoid({ status: "OVERDUE" })).toBe(true);
    expect(canVoid({ status: "VOID" })).toBe(false);
    expect(isReversal({ status: "PAID" })).toBe(true);
    expect(isReversal({ status: "ISSUED" })).toBe(false);
  });

  it("tones statuses and sends only the filters that are set", () => {
    expect(invoiceTone("PAID")).toBe("good");
    expect(invoiceTone("VOID")).toBe("bad");
    expect(invoiceTone("ISSUED")).toBe("neutral");
    expect(cleanFilters({ status: undefined, countryCode: "", subscriberId: undefined })).toEqual({});
    expect(cleanFilters({ status: "PAID", countryCode: "AA" })).toEqual({ status: "PAID", countryCode: "AA" });
  });

  it("keeps only the tutor plans", () => {
    expect(tutorPlans([{ code: "A", audience: "SCHOOL" }, { code: "TUTOR_PRO", audience: "TUTOR" }] as never).map((p) => p.code)).toEqual(["TUTOR_PRO"]);
  });
});
