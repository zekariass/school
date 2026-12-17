import { describe, expect, it } from "vitest";
import type { TutoringReport } from "./marketplace";
import { bpsToPercent, formatMicro, microToMajor, secondsToMinutes, summarizeReport } from "./marketplace-report";

const report = (over: Partial<TutoringReport> = {}): TutoringReport => ({
  from: "2026-11-01",
  to: "2026-11-30",
  generatedAt: "2026-12-01T00:00:00Z",
  visibleListings: 42,
  processingCostBps: 250,
  counts: [
    { metric: "marketplace.tutors.registered", count: 7, description: "Tutor profiles created" },
    { metric: "marketplace.bookings.paid", dimension: "INDIVIDUAL_ONLINE", count: 30 },
    { metric: "marketplace.runs.status", dimension: "ACTIVE", count: 20 },
    { metric: "marketplace.runs.status", dimension: "PAST_DUE", count: 3 },
    { metric: "marketplace.classroom.seconds", dimension: "GROUP_AUDIO", count: 2, sum: 90 },
    { metric: "marketplace.classroom.seconds", dimension: "INDIVIDUAL_VIDEO", count: 10, sum: 36000 },
    { metric: "marketplace.new.thing", dimension: "X", count: 5, description: "Something new" },
  ],
  money: [
    { currencyCode: "KES", familyPaymentsCount: 3, familyPaymentsMinor: 750000, commissionMinor: 112500, providerCostEstimatedMinor: 1000, contributionMinor: 111500, exchangeRate: 130.5 },
    { currencyCode: "ETB", familyPaymentsCount: 1, familyPaymentsMinor: 50000, commissionMinor: 7500 },
  ],
  ...over,
});

describe("summarizeReport", () => {
  it("names the counts the page shows, zero for the ones the API did not send", () => {
    const s = summarizeReport(report());
    expect(s.visibleListings).toBe(42);
    expect(s.headline.tutorsRegistered).toBe(7);
    expect(s.headline.bookingsPaid).toBe(30);
    expect(s.headline.homeRequestsCreated).toBe(0);
  });

  it("keeps tutors by run status as the API sent them", () => {
    expect(summarizeReport(report()).runsByStatus).toEqual([
      { status: "ACTIVE", count: 20 },
      { status: "PAST_DUE", count: 3 },
    ]);
  });

  it("turns classroom seconds into minutes, in the fixed order of teaching and media", () => {
    const s = summarizeReport(report());
    expect(s.classroom).toEqual([
      { dimension: "INDIVIDUAL_VIDEO", seats: 10, minutes: 600 },
      { dimension: "GROUP_AUDIO", seats: 2, minutes: 2 },
    ]);
    expect(s.totalClassroomMinutes).toBe(602);
  });

  it("lists a metric it has no words for with the API's description", () => {
    expect(summarizeReport(report()).other).toEqual([{ metric: "marketplace.new.thing", dimension: "X", count: 5, description: "Something new" }]);
  });

  it("keeps money per currency and flags a currency without an exchange rate, never adding currencies", () => {
    const s = summarizeReport(report());
    expect(s.money.map((m) => [m.currencyCode, m.rateMissing])).toEqual([
      ["KES", false],
      ["ETB", true],
    ]);
  });

  it("is empty for an empty report", () => {
    const s = summarizeReport({});
    expect(s.visibleListings).toBe(0);
    expect(s.money).toEqual([]);
    expect(s.classroom).toEqual([]);
    expect(s.totalClassroomMinutes).toBe(0);
  });
});

describe("units", () => {
  it("converts seconds, basis points and millionths", () => {
    expect(secondsToMinutes(89)).toBe(1);
    expect(secondsToMinutes(91)).toBe(2);
    expect(secondsToMinutes(undefined)).toBe(0);
    expect(bpsToPercent(1500)).toBe(15);
    expect(bpsToPercent(125)).toBe(1.25);
    expect(microToMajor(2000)).toBe(0.002);
  });

  it("shows a millionth amount in its currency with up to six decimals", () => {
    expect(formatMicro(2000, "USD", "en")).toBe("$0.002");
    expect(formatMicro(1_500_000, "USD", "en")).toBe("$1.50");
    expect(formatMicro(500, undefined, "en")).toBe("0.0005");
  });
});
