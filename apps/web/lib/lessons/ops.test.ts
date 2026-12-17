import { describe, expect, it } from "vitest";
import { localToInstant } from "@/lib/feed/schedule";
import { MAX_RESCHEDULES, RESCHEDULE_REASONS, canReschedule, checkReschedule, lengthOf, opsActionsFor } from "./ops";

const NOW = new Date("2026-12-12T10:00:00Z");
const BOOKING = { startsAt: "2026-12-14T12:00:00Z", endsAt: "2026-12-14T13:00:00Z" };

describe("moving a lesson (operations)", () => {
  it("offers Move for a confirmed lesson that has not started and was moved fewer than five times", () => {
    expect(canReschedule({ status: "CONFIRMED", startsAt: BOOKING.startsAt, rescheduleCount: 0 }, NOW)).toBe(true);
    expect(canReschedule({ status: "CONFIRMED", startsAt: BOOKING.startsAt }, NOW)).toBe(true);
    expect(canReschedule({ status: "CONFIRMED", startsAt: BOOKING.startsAt, rescheduleCount: MAX_RESCHEDULES - 1 }, NOW)).toBe(true);
    expect(canReschedule({ status: "CONFIRMED", startsAt: BOOKING.startsAt, rescheduleCount: MAX_RESCHEDULES }, NOW)).toBe(false);
    for (const status of ["HELD", "EXPIRED", "IN_PROGRESS", "COMPLETED", "DISPUTED", "CANCELLED", "REFUNDED", undefined]) {
      expect(canReschedule({ status, startsAt: BOOKING.startsAt }, NOW)).toBe(false);
    }
    expect(canReschedule({ status: "CONFIRMED", startsAt: "2026-12-12T09:59:00Z" }, NOW)).toBe(false);
    expect(canReschedule({ status: "CONFIRMED" }, NOW)).toBe(false);
  });

  it("keeps the list of reasons in step with the API's and adds no other action", () => {
    expect([...RESCHEDULE_REASONS]).toEqual(["TUTOR_ASKED", "FAMILY_ASKED", "SCHEDULING_ERROR", "PROVIDER_OUTAGE", "OTHER"]);
    expect(opsActionsFor("CONFIRMED")).toEqual({ cancel: true, refund: false, decide: false });
  });

  it("reads the length of the lesson and sends it unchanged", () => {
    expect(lengthOf(BOOKING)).toBe(60);
    expect(lengthOf({ startsAt: BOOKING.startsAt, endsAt: "2026-12-14T12:00:30Z" })).toBeNull();
    expect(lengthOf({ startsAt: BOOKING.endsAt, endsAt: BOOKING.startsAt })).toBeNull();
    expect(lengthOf({})).toBeNull();
  });

  it("turns the picked wall-clock start in the display zone into an instant and the lesson's own length", () => {
    expect(checkReschedule("2026-12-15T09:30", "Africa/Nairobi", BOOKING, NOW, localToInstant)).toEqual({ ok: true, body: { startsAt: "2026-12-15T06:30:00.000Z", durationMinutes: 60 } });
    // the same wall clock in another zone is another instant: the browser's zone is never used
    expect(checkReschedule("2026-12-15T09:30", "UTC", BOOKING, NOW, localToInstant)).toEqual({ ok: true, body: { startsAt: "2026-12-15T09:30:00.000Z", durationMinutes: 60 } });
  });

  it("refuses a time that is empty, in the past, the lesson's own or a lesson with no length", () => {
    expect(checkReschedule("", "UTC", BOOKING, NOW, localToInstant)).toEqual({ ok: false, reason: "invalid" });
    expect(checkReschedule("2026-12-11T09:30", "UTC", BOOKING, NOW, localToInstant)).toEqual({ ok: false, reason: "past" });
    expect(checkReschedule("2026-12-14T12:00", "UTC", BOOKING, NOW, localToInstant)).toEqual({ ok: false, reason: "same" });
    expect(checkReschedule("2026-12-15T09:30", "UTC", {}, NOW, localToInstant)).toEqual({ ok: false, reason: "length" });
  });
});
