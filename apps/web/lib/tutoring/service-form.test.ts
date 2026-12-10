import { describe, expect, it } from "vitest";
import { ApiRequestError } from "@/lib/api-error";
import { EMPTY_TIME_OFF, SERVICE_LIMITS, createBody, draftOf, floorFor, homeAvailable, isValid, newDraft, priceProblemOf, serviceOf, serviceProblems, timeOffBody, timeOffProblem, updateBody } from "./service-form";
import type { ServiceView, ServicesView } from "./types";

const SUBJECT = "44444444-4444-4444-8444-444444444444";
const PLACE = "55555555-5555-4555-8555-555555555555";
const DURATIONS = [30, 45, 60, 90];
const FLOORS = [
  { mediaFormat: "VIDEO" as const, durationMinutes: 60, floorMinor: 12000 },
  { mediaFormat: "AUDIO" as const, durationMinutes: 60, floorMinor: 4000 },
];

function filled(over: Partial<ReturnType<typeof newDraft>> = {}) {
  const draft = newDraft("ONLINE", DURATIONS);
  return { ...draft, subjectIds: [SUBJECT], prices: draft.prices.map((p) => (p.duration === 60 ? { ...p, amount: "150" } : p)), ...over };
}

describe("setting up a service", () => {
  it("starts with one empty price row for every length the platform allows", () => {
    expect(newDraft("ONLINE", DURATIONS).prices).toEqual(DURATIONS.map((duration) => ({ duration, amount: "" })));
    expect(newDraft("HOME", undefined).prices).toEqual([]);
  });

  it("needs a subject and at least one price", () => {
    expect(serviceProblems(newDraft("ONLINE", DURATIONS), "KES", undefined).form).toEqual(["subjectsRequired", "pricesRequired"]);
    expect(isValid(serviceProblems(filled(), "KES", undefined))).toBe(true);
  });

  it("needs a place for lessons at home, and at most five", () => {
    const home = { ...filled(), deliveryMode: "HOME" as const };
    expect(serviceProblems(home, "KES", undefined).form).toEqual(["placesRequired"]);
    expect(isValid(serviceProblems({ ...home, locationIds: [PLACE] }, "KES", undefined))).toBe(true);
    expect(serviceProblems({ ...home, locationIds: ["1", "2", "3", "4", "5", "6"] }, "KES", undefined).form).toEqual(["placesMany"]);
  });

  it("checks the limits of the texts and the booking rules", () => {
    const form = serviceProblems(
      filled({ description: "a".repeat(SERVICE_LIMITS.description + 1), minNoticeHours: "721", bookingHorizonDays: "0", bufferMinutes: "x" }),
      "KES",
      undefined,
    ).form;
    expect(form).toEqual(["descriptionLong", "noticeInvalid", "horizonInvalid", "bufferInvalid"]);
    expect(serviceProblems({ ...filled(), deliveryMode: "HOME", locationIds: [PLACE], travelDescription: "t".repeat(201) }, "KES", undefined).form).toEqual(["travelLong"]);
  });

  it("marks an amount that is not an amount, and an online price below the floor the API announced", () => {
    const prices = filled().prices.map((p) => (p.duration === 30 ? { ...p, amount: "abc" } : p.duration === 60 ? { ...p, amount: "100" } : p));
    expect(serviceProblems(filled({ prices }), "KES", FLOORS)).toMatchObject({ priceInvalid: [30], belowFloor: [60] });
    // At the floor is fine, and audio has its own, lower floor.
    expect(serviceProblems(filled({ prices: filled().prices.map((p) => (p.duration === 60 ? { ...p, amount: "120" } : p)) }), "KES", FLOORS).belowFloor).toEqual([]);
    expect(serviceProblems(filled({ mediaFormat: "AUDIO", prices: filled().prices.map((p) => (p.duration === 60 ? { ...p, amount: "50" } : p)) }), "KES", FLOORS).belowFloor).toEqual([]);
    expect(floorFor(FLOORS, "VIDEO", 60)).toBe(12000);
    expect(floorFor(FLOORS, "VIDEO", 30)).toBeUndefined();
  });

  it("applies no floor to a lesson at home", () => {
    const home = { ...filled({ prices: filled().prices.map((p) => (p.duration === 60 ? { ...p, amount: "1" } : p)) }), deliveryMode: "HOME" as const, locationIds: [PLACE] };
    expect(serviceProblems(home, "KES", FLOORS).belowFloor).toEqual([]);
  });

  it("sends the create body in minor units, without empty prices, and leaves unset rules to the API's default", () => {
    expect(createBody(filled({ description: " Maths help ", ageGroups: ["PRIMARY"], minNoticeHours: "12" }), "KES")).toEqual({
      deliveryMode: "ONLINE",
      mediaFormat: "VIDEO",
      description: "Maths help",
      subjectIds: [SUBJECT],
      ageGroups: ["PRIMARY"],
      minNoticeHours: 12,
      prices: [{ durationMinutes: 60, priceMinor: 15000 }],
    });
  });

  it("sends places and a travel note only for lessons at home", () => {
    const body = createBody({ ...filled(), deliveryMode: "HOME", locationIds: [PLACE], travelDescription: "Within 5 km" }, "KES");
    expect(body).toMatchObject({ deliveryMode: "HOME", locationIds: [PLACE], travelDescription: "Within 5 km" });
    expect(body).not.toHaveProperty("mediaFormat");
    expect(createBody(filled(), "KES")).not.toHaveProperty("locationIds");
  });
});

describe("changing a service sends only what changed", () => {
  const saved: ServiceView = {
    id: "s1",
    deliveryMode: "ONLINE",
    mediaFormat: "VIDEO",
    description: "Maths help",
    status: "ACTIVE",
    subjects: [{ id: SUBJECT, name: "Maths" }],
    ageGroups: ["PRIMARY"],
    minNoticeHours: 12,
    bookingHorizonDays: 30,
    bufferMinutes: 10,
    prices: [{ durationMinutes: 60, priceMinor: 15000, currencyCode: "KES" }],
  };

  it("sends nothing when nothing changed", () => {
    expect(updateBody(draftOf(saved, DURATIONS, "KES"), saved, "KES")).toBeNull();
  });

  it("sends a changed price list whole, and a cleared description or age list as such", () => {
    const base = draftOf(saved, DURATIONS, "KES");
    expect(updateBody({ ...base, prices: base.prices.map((p) => (p.duration === 30 ? { ...p, amount: "90" } : p)) }, saved, "KES")).toEqual({
      prices: [
        { durationMinutes: 30, priceMinor: 9000 },
        { durationMinutes: 60, priceMinor: 15000 },
      ],
    });
    expect(updateBody({ ...base, description: "", ageGroups: [] }, saved, "KES")).toEqual({ clearDescription: true, clearAgeGroups: true });
    expect(updateBody({ ...base, bookingHorizonDays: "60" }, saved, "KES")).toEqual({ bookingHorizonDays: 60 });
  });

  it("shows an existing price as the person would type it", () => {
    expect(draftOf(saved, DURATIONS, "KES").prices.find((p) => p.duration === 60)?.amount).toBe("150.00");
  });
});

describe("the page's switches", () => {
  const view: ServicesView = { homeEnabled: false, services: [{ id: "s1", deliveryMode: "ONLINE" }] };

  it("finds the service of a mode and knows whether home lessons are open", () => {
    expect(serviceOf(view, "ONLINE")?.id).toBe("s1");
    expect(serviceOf(view, "HOME")).toBeUndefined();
    expect(homeAvailable(view)).toBe(false);
    expect(homeAvailable({ ...view, homeEnabled: true })).toBe(true);
    expect(homeAvailable(undefined)).toBe(false);
  });
});

describe("the API's price refusals", () => {
  const refusal = (extra: Record<string, unknown>) => new ApiRequestError(422, { type: "x", title: "t", status: 422, code: "tutoring.price_below_floor", ...extra } as never);

  it("reads the floor, the length and the currency the API announced", () => {
    expect(priceProblemOf(refusal({ floorMinor: 12000, durationMinutes: 60, currencyCode: "KES" }))).toEqual({ code: "tutoring.price_below_floor", floorMinor: 12000, durationMinutes: 60, currencyCode: "KES" });
  });

  it("knows the missing exchange rate and ignores every other failure", () => {
    expect(priceProblemOf(new ApiRequestError(422, { type: "x", title: "t", status: 422, code: "tutoring.fx_rate_missing" }))).toEqual({ code: "tutoring.fx_rate_missing" });
    expect(priceProblemOf(new ApiRequestError(409, { type: "x", title: "t", status: 409, code: "tutoring.service_exists" }))).toBeNull();
    expect(priceProblemOf(new Error("x"))).toBeNull();
  });
});

describe("time off", () => {
  const today = "2026-12-10";
  const off = (over: Partial<typeof EMPTY_TIME_OFF>) => ({ ...EMPTY_TIME_OFF, startsOn: "2026-12-20", endsOn: "2026-12-22", ...over });

  it("needs both days, in order, not in the past and within a year", () => {
    expect(timeOffProblem(EMPTY_TIME_OFF, today)).toBe("datesRequired");
    expect(timeOffProblem(off({ endsOn: "2026-12-19" }), today)).toBe("endBeforeStart");
    expect(timeOffProblem(off({ startsOn: "2026-12-01", endsOn: "2026-12-05" }), today)).toBe("pastDate");
    expect(timeOffProblem(off({ endsOn: "2028-01-01" }), today)).toBe("tooLong");
    expect(timeOffProblem(off({}), today)).toBeNull();
  });

  it("allows hours only for one day and only as a pair in order", () => {
    expect(timeOffProblem(off({ startTime: "09:00" }), today)).toBe("windowBoth");
    expect(timeOffProblem(off({ startTime: "09:00", endTime: "11:00" }), today)).toBe("windowOneDay");
    expect(timeOffProblem(off({ endsOn: "2026-12-20", startTime: "11:00", endTime: "09:00" }), today)).toBe("windowOrder");
    expect(timeOffProblem(off({ endsOn: "2026-12-20", startTime: "09:00", endTime: "11:00" }), today)).toBeNull();
  });

  it("sends the hours only when both are set", () => {
    expect(timeOffBody(off({}))).toEqual({ startsOn: "2026-12-20", endsOn: "2026-12-22" });
    expect(timeOffBody(off({ endsOn: "2026-12-20", startTime: "09:00", endTime: "11:00" }))).toEqual({ startsOn: "2026-12-20", endsOn: "2026-12-20", startTime: "09:00", endTime: "11:00" });
  });
});
