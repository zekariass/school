import { readFileSync } from "node:fs";
import { join } from "node:path";
import { describe, expect, it } from "vitest";
import { resolveDeepLink } from "./deep-link";

const ID = "0198b3a2-7c1e-7b34-9f4d-2a6c8e1d5f70";

/** The backend's seed of notification types, read as text so a new TUTORING_ type cannot be forgotten here. */
const SEED = join(__dirname, "..", "..", "..", "backend", "src", "main", "resources", "db", "migration", "R__50_notification_types.sql");

const FAMILY_LESSON = [`/tutoring/bookings/${ID}`, `/tutoring/lessons/${ID}`];
const TUTOR_LESSON = [`/tutoring/lessons/${ID}`, "/tutor/lessons"];
const WALLET = ["/tutoring/wallet", "/tutor/wallet"];
const PAYOUT = [`/tutoring/wallet/payouts/${ID}`, "/tutor/wallet"];
const FAMILY_HOME = [`/tutoring/home-requests/${ID}`, `/tutoring/home-requests/${ID}`];
const TUTOR_HOME = [`/tutors/me/home-requests/${ID}`, `/tutor/home-requests/${ID}`];
const ENROLMENT = [`/tutoring/group-enrolments/${ID}`, `/tutoring/group-enrolments/${ID}`];
const PLACE = [`/tutoring/group-places/${ID}`, `/tutoring/group-places/${ID}`];
const CLASS = [`/tutoring/teaching/group-classes/${ID}`, "/tutor/group-classes"];
const SECTION = [`/tutoring/teaching/group-sections/${ID}`, `/tutor/group-sections/${ID}`];

/** Every TUTORING_ type: the paths the backend sends for it ([path, page of the web]). */
const TARGETS: Record<string, string[][]> = {
  TUTORING_BOOKING_CONFIRMED: [FAMILY_LESSON],
  TUTORING_LESSON_BOOKED: [TUTOR_LESSON],
  TUTORING_PAYMENT_FAILED: [FAMILY_LESSON, ENROLMENT],
  TUTORING_LESSON_CANCELLED: [FAMILY_LESSON, TUTOR_LESSON],
  TUTORING_REFUND_RECORDED: [FAMILY_LESSON, ENROLMENT],
  TUTORING_LESSON_REMINDER: [FAMILY_LESSON, TUTOR_LESSON],
  TUTORING_LESSON_RESCHEDULED: [FAMILY_LESSON, TUTOR_LESSON],
  TUTORING_EARNINGS_RELEASED: [WALLET],
  TUTORING_GROUP_ENROLMENT_CONFIRMED: [ENROLMENT],
  TUTORING_GROUP_NEW_ENROLMENT: [SECTION],
  TUTORING_GROUP_MIN_REACHED: [SECTION],
  TUTORING_GROUP_FULL: [SECTION],
  TUTORING_GROUP_BELOW_MINIMUM: [SECTION],
  TUTORING_GROUP_SECTION_CANCELLED: [SECTION, ENROLMENT],
  TUTORING_GROUP_ENROLMENT_CANCELLED: [SECTION, ENROLMENT],
  TUTORING_GROUP_SESSION_REMINDER: [SECTION, ENROLMENT],
  TUTORING_GROUP_SESSION_REFUNDED: [ENROLMENT],
  TUTORING_GROUP_SESSION_DISPUTED: [SECTION],
  TUTORING_GROUP_DISPUTE_DECIDED: [SECTION, ENROLMENT],
  TUTORING_GROUP_EARNING_REVERSED: [WALLET],
  // D67: a reviewer decided on one class; the tutor's list of classes shows the result
  TUTORING_GROUP_CLASS_REVIEWED: [CLASS],
  // M47d (HOME group classes): a request reaches the tutor on the weekly time's page; the family's notices open its place
  TUTORING_GROUP_PLACE_REQUESTED: [SECTION],
  TUTORING_GROUP_PLACE_ACCEPTED: [PLACE],
  TUTORING_GROUP_PLACE_DECLINED: [PLACE],
  TUTORING_GROUP_PLACE_ENDED: [PLACE, SECTION],
  TUTORING_GROUP_VENUE_CHANGED: [PLACE],
  TUTORING_HOME_REQUEST_RECEIVED: [TUTOR_HOME],
  TUTORING_HOME_REQUEST_ACCEPTED: [FAMILY_HOME, TUTOR_HOME],
  TUTORING_HOME_REQUEST_DECLINED: [FAMILY_HOME, TUTOR_HOME],
  TUTORING_HOME_REQUEST_PROPOSED: [FAMILY_HOME],
  TUTORING_HOME_REQUEST_CANCELLED: [FAMILY_HOME, TUTOR_HOME],
  TUTORING_HOME_REQUEST_EXPIRED: [FAMILY_HOME, TUTOR_HOME],
  TUTORING_HOME_ADDRESS_SHARED: [TUTOR_HOME],
  TUTORING_PAYOUT_ACCOUNT_VERIFIED: [WALLET],
  TUTORING_PAYOUT_ACCOUNT_REJECTED: [WALLET],
  TUTORING_PAYOUT_PAID: [PAYOUT],
  TUTORING_PAYOUT_REJECTED: [PAYOUT],
  TUTORING_PAYOUT_FAILED: [PAYOUT],
  // M50 (the review itself is shown on the lesson or class page, or the tutor's Reviews tab)
  TUTORING_REVIEW_RECEIVED: [["/tutoring/teaching/reviews", "/tutor/reviews"]],
  TUTORING_REVIEW_REPLIED: [FAMILY_LESSON, ENROLMENT],
};

describe("every TUTORING_ notification type opens a page of the web", () => {
  const seeded = [...readFileSync(SEED, "utf8").matchAll(/\('(TUTORING_[A-Z_]+)'/g)].map((m) => m[1] as string);

  it("lists exactly the types the backend seeds (a new type needs a row here)", () => {
    expect(seeded.length).toBeGreaterThan(25);
    expect(Object.keys(TARGETS).sort()).toEqual([...new Set(seeded)].sort());
  });

  for (const [type, targets] of Object.entries(TARGETS)) {
    it(type, () => {
      for (const [path, page] of targets) {
        expect(resolveDeepLink({ path })).toBe(page);
        // A path that is mapped to another page loses its query and fragment (a page that is its own path keeps what the API sent).
        if (page !== path) expect(resolveDeepLink({ path: `${path}?amount=900#x` })).toBe(page);
      }
    });
  }
});

describe("the place paths of classes at a place", () => {
  it("open a place by its id and drop what follows it (a query or a fragment never reaches the page)", () => {
    expect(resolveDeepLink({ path: `/tutoring/group-places/${ID}` })).toBe(`/tutoring/group-places/${ID}`);
    expect(resolveDeepLink({ path: `/tutoring/group-places/${ID}?venue=x#y` })).toBe(`/tutoring/group-places/${ID}`);
  });
});

describe("the lesson and wallet paths", () => {
  it("put only the family's lesson id into a link", () => {
    expect(resolveDeepLink({ path: `/tutoring/bookings/${ID}` })).toBe(`/tutoring/lessons/${ID}`);
    expect(resolveDeepLink({ path: `/tutoring/lessons/${ID}` })).not.toContain(ID);
    expect(resolveDeepLink({ path: `/tutoring/wallet/payouts/${ID}` })).not.toContain(ID);
  });

  it("follow no malformed id and nothing longer", () => {
    for (const path of [
      "/tutoring/bookings/not-an-id",
      `/tutoring/bookings/${ID}/receipt`,
      "/tutoring/wallet/payouts/not-an-id",
      `/tutoring/wallet/payouts/${ID}/withdraw`,
    ]) {
      const link = resolveDeepLink({ path });
      expect(link).not.toBe(`/tutoring/lessons/${ID}`);
      expect(link).not.toBe("/tutor/wallet");
    }
    expect(resolveDeepLink({ path: "//evil.example/tutoring/wallet" })).toBeNull();
  });
});
