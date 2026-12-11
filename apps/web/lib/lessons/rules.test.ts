import { describe, expect, it } from "vitest";
import { ApiRequestError } from "@/lib/api-error";
import { parseRemembered, rememberPayment } from "@/lib/payments/return-memory";
import { opsActionsFor, shortId } from "./ops";
import {
  bookingHref,
  cancelIsFree,
  defaultLearnerId,
  disputeWindowOpen,
  entrySign,
  formatCountdown,
  holdProblemOf,
  holdRemainingMs,
  joinProblemOf,
  joinStateOf,
  learnerDetail,
  learnerFilterOptions,
  parseBookingLink,
  payStepOf,
  refundLineOf,
  returnReferenceProblem,
  sendsBackToTimes,
  statusTone,
  walletIsEmpty,
} from "./rules";

const TUTOR = "5a1f0c52-1111-4222-8333-444455556666";
const SERVICE = "6b2e1d63-2222-4333-8444-555566667777";
const START = "2026-12-12T09:00:00.000Z";

function problem(status: number, code: string, retryAfter?: number) {
  return new ApiRequestError(status, { type: "about:blank", title: code, status, code } as never, retryAfter);
}

describe("the address of the confirm page", () => {
  it("holds two ids, the start instant and the length, and reads back exactly that", () => {
    const href = bookingHref({ tutorId: TUTOR, serviceId: SERVICE, startsAt: START, durationMinutes: 60 });
    expect(href).toBe(`/tutoring/book/${TUTOR}/${SERVICE}?start=2026-12-12T09%3A00%3A00.000Z&minutes=60`);
    const url = new URL(href, "https://x.test");
    expect([...url.searchParams.keys()].sort()).toEqual(["minutes", "start"]);
    expect(parseBookingLink({ tutorId: TUTOR, serviceId: SERVICE, start: url.searchParams.get("start"), minutes: url.searchParams.get("minutes") })).toEqual({
      tutorId: TUTOR,
      serviceId: SERVICE,
      startsAt: START,
      durationMinutes: 60,
    });
  });

  it("is no booking at all when anything is not an id, an instant or a small whole number", () => {
    const ok = { tutorId: TUTOR, serviceId: SERVICE, start: START, minutes: "60" };
    expect(parseBookingLink(ok)).not.toBeNull();
    expect(parseBookingLink({ ...ok, tutorId: "x" })).toBeNull();
    expect(parseBookingLink({ ...ok, serviceId: undefined })).toBeNull();
    expect(parseBookingLink({ ...ok, start: "tomorrow" })).toBeNull();
    expect(parseBookingLink({ ...ok, start: "2026-12-12" })).toBeNull();
    expect(parseBookingLink({ ...ok, start: null })).toBeNull();
    expect(parseBookingLink({ ...ok, minutes: "60.5" })).toBeNull();
    expect(parseBookingLink({ ...ok, minutes: "1" })).toBeNull();
    expect(parseBookingLink({ ...ok, minutes: "9999" })).toBeNull();
    expect(parseBookingLink({ ...ok, minutes: "-60" })).toBeNull();
  });

  it("normalises an offset instant to UTC", () => {
    expect(parseBookingLink({ tutorId: TUTOR, serviceId: SERVICE, start: "2026-12-12T12:00:00+03:00", minutes: "45" })?.startsAt).toBe(START);
  });
});

describe("how a refused hold is read", () => {
  it.each([
    [409, "tutoring.family_notice_required", "notice"],
    [409, "tutoring.slot_taken", "slotTaken"],
    [409, "tutoring.learner_busy", "learnerBusy"],
    [409, "tutoring.too_many_holds", "tooManyHolds"],
    [422, "tutoring.slot_not_offered", "slotNotOffered"],
    [422, "tutoring.learner_not_eligible", "notEligible"],
    [422, "tutoring.service_not_bookable", "notBookable"],
    [409, "tutoring.payments_disabled", "paymentsDisabled"],
    [500, "something.else", "other"],
  ] as const)("%s %s is %s", (status, code, kind) => {
    expect(holdProblemOf(problem(status, code))).toBe(kind);
  });

  it("reads any 429 as a wait, and a failure without an answer as other", () => {
    expect(holdProblemOf(problem(429, "tutoring.rate_limited", 30))).toBe("rateLimited");
    expect(holdProblemOf(new Error("network"))).toBe("other");
  });

  it("sends the family back to the times only when the time itself is the problem", () => {
    expect(sendsBackToTimes("slotTaken")).toBe(true);
    expect(sendsBackToTimes("slotNotOffered")).toBe(true);
    expect(sendsBackToTimes("notBookable")).toBe(true);
    expect(sendsBackToTimes("notice")).toBe(false);
    expect(sendsBackToTimes("learnerBusy")).toBe(false);
    expect(sendsBackToTimes("tooManyHolds")).toBe(false);
  });
});

describe("the hold's countdown", () => {
  const expires = "2026-12-10T10:15:00.000Z";
  const at = (iso: string) => Date.parse(iso);

  it("counts the time left, never below zero", () => {
    expect(holdRemainingMs(expires, at("2026-12-10T10:00:00.000Z"))).toBe(15 * 60_000);
    expect(holdRemainingMs(expires, at("2026-12-10T10:15:00.000Z"))).toBe(0);
    expect(holdRemainingMs(expires, at("2026-12-10T11:00:00.000Z"))).toBe(0);
    expect(holdRemainingMs(undefined, 0)).toBe(0);
    expect(holdRemainingMs("nonsense", 0)).toBe(0);
  });

  it("writes minutes and seconds, rounding up so it never shows 0:00 with time left", () => {
    expect(formatCountdown(15 * 60_000)).toBe("15:00");
    expect(formatCountdown(61_000)).toBe("1:01");
    expect(formatCountdown(500)).toBe("0:01");
    expect(formatCountdown(0)).toBe("0:00");
    expect(formatCountdown(-5)).toBe("0:00");
  });

  it("is the pay step only for a held booking with time left and a yes from the API", () => {
    const held = { status: "HELD" as const, holdExpiresAt: expires, capabilities: { canPay: true } };
    expect(payStepOf(held, at("2026-12-10T10:00:00.000Z"))).toBe("pay");
    // The clock ran out: expired, whatever the status the API sent a moment ago.
    expect(payStepOf(held, at("2026-12-10T10:15:01.000Z"))).toBe("expired");
    expect(payStepOf({ ...held, capabilities: { canPay: false } }, at("2026-12-10T10:00:00.000Z"))).toBe("over");
    expect(payStepOf({ status: "EXPIRED" }, 0)).toBe("expired");
    expect(payStepOf({ status: "CONFIRMED" }, 0)).toBe("paid");
    expect(payStepOf({ status: "CANCELLED" }, 0)).toBe("over");
  });
});

describe("when Join is on", () => {
  const lesson = (over: Record<string, unknown>) => ({ status: "CONFIRMED" as const, endsAt: "2026-12-12T10:00:00.000Z", capabilities: { canJoin: false, joinOpensAt: "2026-12-12T08:50:00.000Z" }, ...over });
  const at = (iso: string) => Date.parse(iso);

  it("is off before the opening time, on from it (ten minutes before) and off after the end", () => {
    expect(joinStateOf(lesson({}), at("2026-12-12T08:00:00.000Z"))).toBe("later");
    expect(joinStateOf(lesson({}), at("2026-12-12T08:49:59.000Z"))).toBe("later");
    expect(joinStateOf(lesson({}), at("2026-12-12T08:50:00.000Z"))).toBe("open");
    expect(joinStateOf(lesson({}), at("2026-12-12T09:30:00.000Z"))).toBe("open");
    expect(joinStateOf(lesson({}), at("2026-12-12T10:00:00.000Z"))).toBe("closed");
  });

  it("follows the API's yes, and never opens for a lesson that is not paid", () => {
    expect(joinStateOf(lesson({ capabilities: { canJoin: true } }), at("2026-12-12T07:00:00.000Z"))).toBe("open");
    expect(joinStateOf(lesson({ status: "IN_PROGRESS" }), at("2026-12-12T09:00:00.000Z"))).toBe("open");
    for (const status of ["HELD", "EXPIRED", "COMPLETED", "CANCELLED", "REFUNDED", "DISPUTED"] as const) {
      expect(joinStateOf(lesson({ status, capabilities: { canJoin: true } }), at("2026-12-12T09:00:00.000Z")), status).toBe("closed");
    }
  });

  it("reads a refused join", () => {
    expect(joinProblemOf(problem(409, "classroom.join_not_open"))).toBe("notOpen");
    expect(joinProblemOf(problem(409, "classroom.join_closed"))).toBe("closed");
    expect(joinProblemOf(problem(409, "tutoring.not_joinable"))).toBe("notJoinable");
    expect(joinProblemOf(problem(409, "tutoring.learner_unavailable"))).toBe("learnerUnavailable");
    expect(joinProblemOf(problem(503, "classroom.unavailable"))).toBe("unavailable");
    expect(joinProblemOf(problem(429, "x", 10))).toBe("rateLimited");
  });
});

describe("chips, refund lines and windows", () => {
  it("gives a booking's chip a tone and the words always come with it", () => {
    expect(statusTone("CONFIRMED")).toBe("good");
    expect(statusTone("COMPLETED")).toBe("good");
    expect(statusTone("CANCELLED")).toBe("bad");
    expect(statusTone("DISPUTED")).toBe("bad");
    expect(statusTone("HELD")).toBe("neutral");
    expect(statusTone(undefined)).toBe("neutral");
  });

  it("says how far a refund is", () => {
    expect(refundLineOf({ status: "REQUESTED" })).toBe("owed");
    expect(refundLineOf({ status: "APPROVED" })).toBe("approved");
    expect(refundLineOf({ status: "RECORDED" })).toBe("returned");
    expect(refundLineOf(undefined)).toBeNull();
  });

  it("reads the cancel and dispute windows from what the API named", () => {
    const now = Date.parse("2026-12-11T12:00:00.000Z");
    expect(cancelIsFree({ cancelFreeUntil: "2026-12-11T13:00:00.000Z" }, now)).toBe(true);
    expect(cancelIsFree({ cancelFreeUntil: "2026-12-11T11:00:00.000Z" }, now)).toBe(false);
    expect(cancelIsFree({}, now)).toBeNull();
    expect(disputeWindowOpen({ disputeUntil: "2026-12-12T00:00:00.000Z" }, now)).toBe(true);
    expect(disputeWindowOpen({ disputeUntil: "2026-12-11T00:00:00.000Z" }, now)).toBe(false);
    expect(disputeWindowOpen(undefined, now)).toBe(false);
  });

  it("names the learner's age and grade as the API sent them, and picks a learner only when there is one", () => {
    expect(learnerDetail({ ageYears: 9, gradeLabel: "Grade 4" }, (y) => `${y} years`)).toBe("9 years · Grade 4");
    expect(learnerDetail({}, (y) => `${y}`)).toBe("");
    expect(defaultLearnerId([{ id: "a" }])).toBe("a");
    expect(defaultLearnerId([{ id: "a" }, { id: "b" }])).toBe("");
    expect(defaultLearnerId(undefined)).toBe("");
    expect(learnerFilterOptions([{ id: "a", firstName: "Sam" }, { id: "b" }])).toEqual([{ id: "a", name: "Sam" }]);
  });

  it("checks the return reference like the API does", () => {
    expect(returnReferenceProblem("")).toBe("required");
    expect(returnReferenceProblem("   ")).toBe("required");
    expect(returnReferenceProblem("MPESA-QX12/7 #3")).toBeNull();
    expect(returnReferenceProblem("a<b")).toBe("invalid");
    expect(returnReferenceProblem("x".repeat(101))).toBe("invalid");
  });
});

describe("the wallet and the console", () => {
  it("signs a ledger entry by what it does", () => {
    expect(entrySign("EARNING_PENDING")).toBe("+");
    expect(entrySign("PAYOUT_RETURNED")).toBe("+");
    expect(entrySign("REVERSAL")).toBe("-");
    expect(entrySign("PAYOUT")).toBe("-");
    expect(entrySign("COMMISSION")).toBe("");
    expect(entrySign("EARNING_RELEASED")).toBe("");
  });

  it("calls a wallet with nothing in it empty", () => {
    expect(walletIsEmpty(undefined)).toBe(true);
    expect(walletIsEmpty([{ currencyCode: "KES", pendingMinor: 0, availableMinor: 0 } as never])).toBe(true);
    expect(walletIsEmpty([{ pendingMinor: 5 }])).toBe(false);
  });

  it("shows only the beginning of an id, and offers operations the actions a status allows", () => {
    expect(shortId("6b2e1d63-2222-4333-8444-555566667777")).toBe("6b2e1d63");
    expect(shortId(undefined)).toBe("");
    expect(opsActionsFor("CONFIRMED")).toEqual({ cancel: true, refund: false, decide: false });
    expect(opsActionsFor("IN_PROGRESS").cancel).toBe(true);
    expect(opsActionsFor("COMPLETED")).toEqual({ cancel: false, refund: true, decide: false });
    expect(opsActionsFor("DISPUTED")).toEqual({ cancel: false, refund: false, decide: true });
    expect(opsActionsFor("HELD")).toEqual({ cancel: false, refund: false, decide: false });
  });
});

describe("the payment return page's memory for a lesson", () => {
  it("reads and writes the word lesson beside the two ids, and still reads the older forms", () => {
    const pay = "11111111-1111-4111-8111-111111111111";
    const booking = "22222222-2222-4222-8222-222222222222";
    expect(parseRemembered(`${pay}|${booking}|lesson`)).toEqual({ paymentId: pay, invoiceId: booking, kind: "lesson" });
    expect(parseRemembered(`${pay}|${booking}|tutor`)?.kind).toBe("tutor");
    expect(parseRemembered(`${pay}|${booking}`)?.kind).toBe("fees");
    expect(parseRemembered(`${pay}|${booking}|other`)).toBeNull();
    expect(typeof rememberPayment).toBe("function");
  });
});
