import { describe, expect, it } from "vitest";
import { ApiRequestError } from "@/lib/api-error";
import {
  ADDRESS_MAX,
  REQUIREMENTS_MAX,
  addressProblem,
  addressToSend,
  allSelected,
  areaOptions,
  blankRow,
  buildProposal,
  buildRequest,
  chooseAgreed,
  currentTimes,
  defaultArea,
  defaultLength,
  emptyDraft,
  hasExpired,
  hasRequestProblems,
  homeProblemOf,
  isGone,
  knownAgeBand,
  knownReason,
  knownStatus,
  lengthsFor,
  requestHref,
  requestProblems,
  statusTone,
  timeKey,
  tutorRequestHref,
  type RequestContext,
  type RequestDraft,
} from "./rules";
import { ALL_REASONS, FAMILY_REASONS, TUTOR_CANCEL_REASONS, TUTOR_DECLINE_REASONS } from "./types";

const TUTOR = "5a1f0c52-1111-4222-8333-444455556666";
const SERVICE = "6b2e1d63-2222-4333-8444-555566667777";
const LEARNER = "8d40f385-4444-4555-8666-777788889999";
const AREA = "9e51a496-5555-4666-8777-88889999aaaa";
// Nairobi is UTC+3 all year: 10:00 on its wall is 07:00 UTC.
const ZONE = "Africa/Nairobi";
const NOW = Date.parse("2026-12-10T06:00:00.000Z");
const ctx: RequestContext = { tutorId: TUTOR, serviceId: SERVICE, zone: ZONE, now: NOW };
const draft = (over: Partial<RequestDraft> = {}): RequestDraft => ({
  learnerId: LEARNER,
  areaId: AREA,
  times: [{ date: "2026-12-12", time: "10:00", minutes: 60 }],
  requirements: "",
  ...over,
});

describe("the request form", () => {
  it("turns the typed wall clock of the person's zone into UTC instants and sorts them", () => {
    const body = buildRequest(
      draft({
        times: [
          { date: "2026-12-14", time: "16:30", minutes: 90 },
          { date: "2026-12-12", time: "10:00", minutes: 60 },
          blankRow(60),
        ],
        requirements: "  Fractions and a little geometry.  ",
      }),
      ctx,
    );
    expect(body).toEqual({
      tutorId: TUTOR,
      serviceId: SERVICE,
      learnerId: LEARNER,
      areaId: AREA,
      preferredTimes: [
        { startsAt: "2026-12-12T07:00:00.000Z", durationMinutes: 60 },
        { startsAt: "2026-12-14T13:30:00.000Z", durationMinutes: 90 },
      ],
      requirements: "Fractions and a little geometry.",
    });
  });

  it("never sends an address, a price or a currency", () => {
    const body = buildRequest(draft(), ctx)!;
    expect(Object.keys(body).sort()).toEqual(["areaId", "learnerId", "preferredTimes", "serviceId", "tutorId"]);
  });

  it("needs a child, an area and at least one time", () => {
    const empty = requestProblems(emptyDraft(60), ctx);
    expect(empty).toMatchObject({ learner: true, area: true, noTimes: true });
    expect(hasRequestProblems(empty)).toBe(true);
    expect(buildRequest(emptyDraft(60), ctx)).toBeNull();
    expect(hasRequestProblems(requestProblems(draft(), ctx))).toBe(false);
  });

  it("names what is wrong with each row", () => {
    const rows = (times: RequestDraft["times"], extra: Partial<RequestContext> = {}) => requestProblems(draft({ times }), { ...ctx, ...extra }).rows;
    expect(rows([{ date: "2026-12-12", time: "", minutes: 60 }])).toEqual(["incomplete"]);
    expect(rows([{ date: "2026-12-12", time: "10:00", minutes: null }])).toEqual(["incomplete"]);
    expect(rows([{ date: "2026-12-09", time: "10:00", minutes: 60 }])).toEqual(["past"]);
    expect(rows([{ date: "2026-12-10", time: "10:00", minutes: 60 }], { minNoticeHours: 24 })).toEqual(["tooSoon"]);
    expect(rows([{ date: "2027-03-12", time: "10:00", minutes: 60 }], { horizonDays: 30 })).toEqual(["tooFar"]);
    expect(
      rows([
        { date: "2026-12-12", time: "10:00", minutes: 60 },
        { date: "2026-12-12", time: "10:00", minutes: 30 },
      ]),
    ).toEqual([null, "duplicate"]);
    // 02:30 does not exist in a zone that skips from 02:00 to 03:00.
    expect(requestProblems(draft({ times: [{ date: "2027-03-14", time: "02:30", minutes: 60 }] }), { ...ctx, zone: "America/New_York" }).rows).toEqual(["invalid"]);
  });

  it("accepts five times and the limit of the words, and refuses a sixth reading of the limit", () => {
    expect(REQUIREMENTS_MAX).toBe(1000);
    expect(requestProblems(draft({ requirements: "x".repeat(1000) }), ctx).requirementsTooLong).toBe(false);
    expect(requestProblems(draft({ requirements: "x".repeat(1001) }), ctx).requirementsTooLong).toBe(true);
    expect(requestProblems(draft({ requirements: `${" ".repeat(50)}${"x".repeat(1000)}` }), ctx).requirementsTooLong).toBe(false);
  });

  it("offers only the areas of the service, each once, and starts with the only one", () => {
    const options = areaOptions([{ area: { id: "a", name: { en: "Bole" } } }, { area: { id: "a", name: { en: "Bole" } } }, { area: { id: "b", name: { en: "Kirkos" } } }, {}], (name) => name?.en ?? "");
    expect(options).toEqual([
      { value: "a", label: "Bole" },
      { value: "b", label: "Kirkos" },
    ]);
    expect(defaultArea(options)).toBe("");
    expect(defaultArea(options.slice(0, 1))).toBe("a");
  });

  it("offers the service's own lengths, else the platform's, else an hour", () => {
    expect(lengthsFor([90, 60, undefined, 60], [30])).toEqual([60, 90]);
    expect(lengthsFor([], [60, 30])).toEqual([30, 60]);
    expect(lengthsFor(undefined, undefined)).toEqual([60]);
    // Answering a request: never an hour that the platform may not offer.
    expect(lengthsFor([], undefined, [90, 45, 90])).toEqual([45, 90]);
    expect(lengthsFor([], [30, 60], [90])).toEqual([30, 60]);
    expect(defaultLength([30, 90])).toBe(30);
    expect(defaultLength([30, 60])).toBe(60);
  });

  it("builds the tutor's proposal from the same rows", () => {
    expect(buildProposal([{ date: "2026-12-13", time: "09:00", minutes: 60 }], ctx)).toEqual([{ startsAt: "2026-12-13T06:00:00.000Z", durationMinutes: 60 }]);
    expect(buildProposal([blankRow(60)], ctx)).toBeNull();
    expect(buildProposal([{ date: "2026-12-01", time: "09:00", minutes: 60 }], ctx)).toBeNull();
  });
});

describe("the address form", () => {
  it("takes 5 to 300 characters once trimmed", () => {
    expect(addressProblem("")).toBe("required");
    expect(addressProblem("   ")).toBe("required");
    expect(addressProblem("abcd")).toBe("short");
    expect(addressProblem("abcde")).toBeNull();
    expect(addressProblem("x".repeat(ADDRESS_MAX))).toBeNull();
    expect(addressProblem("x".repeat(ADDRESS_MAX + 1))).toBe("long");
    expect(addressToSend("  Bole, house 12  ")).toBe("Bole, house 12");
    expect(addressToSend("no")).toBeNull();
  });
});

describe("agreeing to times", () => {
  const times = [
    { startsAt: "2026-12-12T07:00:00Z", endsAt: "2026-12-12T08:00:00Z", durationMinutes: 60 },
    { startsAt: "2026-12-13T07:00:00Z", endsAt: "2026-12-13T08:30:00Z", durationMinutes: 90 },
  ];
  it("sends nothing when every time is ticked, the exact subset otherwise, and refuses none", () => {
    expect(chooseAgreed(times, allSelected(times))).toEqual({ ok: true, times: undefined });
    expect(chooseAgreed(times, new Set([timeKey(times[1]!)]))).toEqual({ ok: true, times: [{ startsAt: "2026-12-13T07:00:00Z", durationMinutes: 90 }] });
    expect(chooseAgreed(times, new Set())).toEqual({ ok: false });
  });

  it("shows the agreed times, else the proposed ones while proposed, else the preferred", () => {
    expect(currentTimes({ status: "ACCEPTED", agreedTimes: [times[0]!], preferredTimes: times }).kind).toBe("agreed");
    expect(currentTimes({ status: "PROPOSED", proposedTimes: [times[1]!], preferredTimes: times }).kind).toBe("proposed");
    expect(currentTimes({ status: "REQUESTED", preferredTimes: times }).kind).toBe("preferred");
    expect(currentTimes({ status: "DECLINED", proposedTimes: [times[1]!], preferredTimes: times }).kind).toBe("preferred");
  });
});

describe("states, reasons and refusals", () => {
  it("tones the chips and falls back for what it does not know", () => {
    expect(statusTone("ACCEPTED")).toBe("good");
    expect(statusTone("COMPLETED")).toBe("good");
    expect(statusTone("DECLINED")).toBe("bad");
    expect(statusTone("CANCELLED")).toBe("bad");
    expect(statusTone("REQUESTED")).toBe("neutral");
    expect(statusTone("PROPOSED")).toBe("neutral");
    expect(knownStatus("SOMETHING_NEW")).toBe("REQUESTED");
    expect(knownReason("SOMETHING_NEW")).toBe("OTHER");
    expect(knownReason("EXPIRED")).toBe("EXPIRED");
    expect(knownAgeBand("FROM_6_TO_9")).toBe("FROM_6_TO_9");
    expect(knownAgeBand("SOMETHING_NEW")).toBe("UNKNOWN");
  });

  it("offers closed lists that never include the system's own reason", () => {
    for (const list of [FAMILY_REASONS, TUTOR_DECLINE_REASONS, TUTOR_CANCEL_REASONS]) {
      expect(list).not.toContain("EXPIRED");
      for (const code of list) expect(ALL_REASONS).toContain(code);
    }
  });

  it("knows when the request's own clock ran out", () => {
    expect(hasExpired("2026-12-10T05:00:00Z", "REQUESTED", NOW)).toBe(true);
    expect(hasExpired("2026-12-10T07:00:00Z", "REQUESTED", NOW)).toBe(false);
    expect(hasExpired("2026-12-10T05:00:00Z", "ACCEPTED", NOW)).toBe(false);
    expect(hasExpired(undefined, "PROPOSED", NOW)).toBe(false);
  });

  const problem = (status: number, code: string) => new ApiRequestError(status, { type: "x", title: "t", status, code } as never);
  it("reads a refusal into one kind, a 404 always as not available", () => {
    expect(homeProblemOf(problem(404, "tutoring.home_tutor_not_found"))).toBe("notAvailable");
    expect(homeProblemOf(problem(404, "tutoring.home_request_not_found"))).toBe("notAvailable");
    expect(isGone(problem(404, "tutoring.home_request_not_found"))).toBe(true);
    expect(homeProblemOf(problem(503, "tutoring.encryption_unavailable"))).toBe("keyMissing");
    expect(homeProblemOf(problem(503, "rate_limit.unavailable"))).toBe("other");
    expect(homeProblemOf(problem(429, "x"))).toBe("rateLimited");
    expect(homeProblemOf(problem(403, "tutoring.home_disabled"))).toBe("disabled");
    expect(homeProblemOf(problem(409, "tutoring.home_request_exists"))).toBe("exists");
    expect(homeProblemOf(problem(409, "tutoring.home_request_expired"))).toBe("expired");
    expect(homeProblemOf(problem(409, "tutoring.home_times_busy"))).toBe("busy");
    expect(homeProblemOf(problem(409, "tutoring.home_times_passed"))).toBe("timesPassed");
    expect(homeProblemOf(problem(409, "tutoring.home_request_state"))).toBe("state");
    expect(homeProblemOf(problem(409, "tutoring.home_not_finished"))).toBe("notFinished");
    expect(homeProblemOf(new Error("x"))).toBe("other");
  });

  it("puts only an id in an address", () => {
    expect(requestHref("abc")).toBe("/tutoring/home-requests/abc");
    expect(tutorRequestHref("abc")).toBe("/tutor/home-requests/abc");
  });
});
