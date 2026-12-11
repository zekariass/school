import { describe, expect, it } from "vitest";
import { ApiRequestError } from "@/lib/api-error";
import {
  EMPTY_CLASS,
  EMPTY_GROUP_FILTERS,
  EMPTY_SECTION,
  ageKind,
  audienceGroups,
  classProblems,
  defaultEligibleId,
  draftOfClass,
  enrolHref,
  enrolmentInSection,
  firstInstantOf,
  groupClassroomLink,
  groupFilterProblems,
  groupHoldProblemOf,
  groupPayStepOf,
  groupSendsBackToTimes,
  isFullTime,
  isoDayIn,
  isoDayOfDate,
  learnerFits,
  nextSessionOf,
  parseEnrolLink,
  refundTotals,
  returnsToReview,
  rosterCounts,
  sectionActions,
  sectionProblems,
  sessionJoinState,
  sessionProgress,
  sessionsNeedRefresh,
  shownPrice,
  soonestFirst,
  splitLearners,
  splitTimes,
  toClassCreate,
  toClassUpdate,
  toGroupParams,
  toSectionCreate,
  totalOf,
  type ClassDraft,
  type SectionDraft,
} from "./rules";
import type { ClassMine, GroupSession, WeeklyTime } from "./types";

const A = "5a1f0c52-1111-4222-8333-444455556666";
const B = "6b2e1d63-2222-4333-8444-555566667777";
const problem = (status: number, code: string) => new ApiRequestError(status, { type: "about:blank", title: code, detail: code, status, code } as never);

describe("addresses hold ids only", () => {
  it("builds and reads the confirm page's address", () => {
    expect(enrolHref(A, B)).toBe(`/tutoring/group-classes/${A}/enrol?section=${B}`);
    expect(parseEnrolLink({ classId: A, section: B })).toEqual({ classId: A, sectionId: B });
    expect(parseEnrolLink({ classId: A, section: "Sara" })).toBeNull();
    expect(parseEnrolLink({ classId: "x", section: B })).toBeNull();
    expect(parseEnrolLink({ classId: A, section: undefined })).toBeNull();
  });

  it("names the classroom of a session with group=1 and the seat's word", () => {
    expect(groupClassroomLink(A, "family")).toEqual({ pathname: `/tutoring/classroom/${A}`, query: { group: "1" } });
    expect(groupClassroomLink(A, "tutor").query).toEqual({ group: "1", host: "1" });
    expect(groupClassroomLink(A, "watch").query).toEqual({ group: "1", watch: "1" });
  });
});

describe("who a class is for (D64)", () => {
  it("is for adults, for children, or not a valid class", () => {
    expect(ageKind(["ADULT"])).toBe("adults");
    expect(ageKind(["PRIMARY", "LOWER_SECONDARY"])).toBe("children");
    expect(ageKind(["ADULT", "PRIMARY"])).toBe("mixed");
    expect(ageKind([])).toBe("none");
    expect(ageKind(undefined)).toBe("none");
  });

  it("takes a child in a children's class and an adult in an adult one, and leaves the rest to the API", () => {
    expect(learnerFits({ minor: true }, ["PRIMARY"])).toBe(true);
    expect(learnerFits({ minor: false }, ["PRIMARY"])).toBe(false);
    expect(learnerFits({ minor: false }, ["ADULT"])).toBe(true);
    expect(learnerFits({ minor: true }, ["ADULT"])).toBe(false);
    expect(learnerFits({ minor: true }, ["ADULT", "PRIMARY"])).toBe(true);
    expect(learnerFits({ minor: true }, undefined)).toBe(true);
  });

  it("splits the learners with the reason for each one left out", () => {
    const learners = [{ id: "1", minor: true }, { id: "2", minor: false }];
    expect(splitLearners(learners, ["PRIMARY"])).toEqual({ eligible: [learners[0]], ineligible: [{ learner: learners[1], reason: "adultInChildrenClass" }] });
    expect(splitLearners(learners, ["ADULT"])).toEqual({ eligible: [learners[1]], ineligible: [{ learner: learners[0], reason: "childInAdultClass" }] });
  });

  it("chooses a learner for the person only when there is exactly one", () => {
    expect(defaultEligibleId([{ id: "1" }])).toBe("1");
    expect(defaultEligibleId([{ id: "1" }, { id: "2" }])).toBe("");
    expect(defaultEligibleId([])).toBe("");
  });
});

describe("weekly times", () => {
  const time = (over: Partial<WeeklyTime> = {}): WeeklyTime => ({ id: A, firstSessionAt: "2026-12-15T13:00:00.000Z", seatsLeft: 3, sessionCount: 4, pricePerSessionMinor: 125000, totalMinor: 500000, currencyCode: "KES", ...over });

  it("reads the weekday in the viewer's zone, so a time across midnight moves a day", () => {
    // 22:30 UTC on Tuesday is Wednesday 01:30 in Nairobi (GMT+3).
    expect(isoDayIn("2026-12-15T22:30:00.000Z", "UTC")).toBe(2);
    expect(isoDayIn("2026-12-15T22:30:00.000Z", "Africa/Nairobi")).toBe(3);
  });

  it("orders by the first session, shows three and counts the rest", () => {
    const times = [time({ id: "c", firstSessionAt: "2026-12-17T10:00:00.000Z" }), time({ id: "a", firstSessionAt: "2026-12-15T10:00:00.000Z" }), time({ id: "b", firstSessionAt: "2026-12-16T10:00:00.000Z" }), time({ id: "d", firstSessionAt: "2026-12-18T10:00:00.000Z" })];
    const ordered = soonestFirst(times);
    expect(ordered.map((t) => t.id)).toEqual(["a", "b", "c", "d"]);
    expect(splitTimes(ordered, false)).toEqual({ shown: ordered.slice(0, 3), hidden: 1 });
    expect(splitTimes(ordered, true).hidden).toBe(0);
    expect(splitTimes(ordered.slice(0, 3), false).hidden).toBe(0);
  });

  it("takes the API's total, else price times sessions, and the soonest time's price over the class's", () => {
    expect(totalOf(time())).toBe(500000);
    expect(totalOf({ pricePerSessionMinor: 100, sessionCount: 3 })).toBe(300);
    expect(totalOf({})).toBeUndefined();
    expect(shownPrice([time({ id: "x", firstSessionAt: "2026-12-20T10:00:00.000Z", pricePerSessionMinor: 200000 }), time()], 90000)).toBe(125000);
    expect(shownPrice([], 90000)).toBe(90000);
  });

  it("is full when no place is left", () => {
    expect(isFullTime({ seatsLeft: 0 })).toBe(true);
    expect(isFullTime({ seatsLeft: 1 })).toBe(false);
  });
});

describe("the search form's parameters", () => {
  it("sends only what was chosen", () => {
    expect(toGroupParams(EMPTY_GROUP_FILTERS, "KES")).toEqual({});
    const params = toGroupParams({ ...EMPTY_GROUP_FILTERS, q: "  maths ", subjectId: A, levelId: B, ageGroup: "ADULT", mediaFormat: "AUDIO", minPrice: "10", maxPrice: "25.50", day: "2", timeFrom: "16:00", timeTo: "18:00", seatsAvailable: true, tutorId: A, tutorName: "Amina" }, "KES");
    expect(params).toEqual({ q: "maths", subjectId: A, levelId: B, ageGroup: "ADULT", mediaFormat: "AUDIO", minPrice: 1000, maxPrice: 2550, day: 2, timeFrom: "16:00", timeTo: "18:00", seatsAvailable: true, tutorId: A });
  });

  it("leaves out ids that are not ids, amounts without a currency, and half a time window", () => {
    const params = toGroupParams({ ...EMPTY_GROUP_FILTERS, subjectId: "maths", tutorId: "Amina", minPrice: "10", timeFrom: "16:00", day: "9" }, undefined);
    expect(params).toEqual({});
  });

  it("checks the words, the price range and the time window like the tutor search", () => {
    expect(groupFilterProblems({ ...EMPTY_GROUP_FILTERS, q: "a" }, "KES").q).toBe("queryShort");
    expect(groupFilterProblems({ ...EMPTY_GROUP_FILTERS, minPrice: "30", maxPrice: "10" }, "KES").price).toBe("priceOrder");
    expect(groupFilterProblems({ ...EMPTY_GROUP_FILTERS, timeFrom: "10:00" }, "KES").time).toBe("timeBoth");
    expect(groupFilterProblems({ ...EMPTY_GROUP_FILTERS, timeFrom: "18:00", timeTo: "16:00" }, "KES").time).toBe("timeOrder");
    expect(groupFilterProblems(EMPTY_GROUP_FILTERS, "KES")).toEqual({});
  });
});

describe("how a refused hold is read", () => {
  it.each([
    [409, "tutoring.family_notice_required", "notice"],
    [409, "tutoring.section_full", "sectionFull"],
    [409, "tutoring.enrolment_closed", "closed"],
    [409, "tutoring.already_enrolled", "alreadyEnrolled"],
    [409, "tutoring.learner_busy", "learnerBusy"],
    [409, "tutoring.too_many_holds", "tooManyHolds"],
    [422, "tutoring.learner_not_eligible", "notEligible"],
    [409, "tutoring.payments_disabled", "paymentsDisabled"],
    [404, "tutoring.group_section_not_found", "gone"],
    [404, "tutoring.learner_not_found", "learnerGone"],
    [429, "tutoring.rate_limited", "rateLimited"],
    [500, "something.else", "other"],
  ] as const)("%s %s is %s", (status, code, expected) => {
    expect(groupHoldProblemOf(problem(status, code))).toBe(expected);
  });

  it("sends the family back to the times when a time is full, closed or gone", () => {
    expect(groupSendsBackToTimes("sectionFull")).toBe(true);
    expect(groupSendsBackToTimes("closed")).toBe(true);
    expect(groupSendsBackToTimes("gone")).toBe(true);
    expect(groupSendsBackToTimes("notice")).toBe(false);
    expect(groupHoldProblemOf(new Error("boom"))).toBe("other");
  });
});

describe("an enrolment's steps", () => {
  const NOW = Date.parse("2026-12-11T10:00:00.000Z");
  it("pays while a hold runs, expires with the clock or the API, and is paid or over after", () => {
    expect(groupPayStepOf({ status: "HELD", holdExpiresAt: "2026-12-11T10:10:00.000Z", capabilities: { canPay: true } }, NOW)).toBe("pay");
    expect(groupPayStepOf({ status: "HELD", holdExpiresAt: "2026-12-11T09:59:00.000Z", capabilities: { canPay: true } }, NOW)).toBe("expired");
    expect(groupPayStepOf({ status: "HELD", holdExpiresAt: "2026-12-11T10:10:00.000Z", capabilities: { canPay: false } }, NOW)).toBe("checking");
    expect(groupPayStepOf({ status: "EXPIRED" }, NOW)).toBe("expired");
    expect(groupPayStepOf({ status: "CONFIRMED" }, NOW)).toBe("paid");
    expect(groupPayStepOf({ status: "CANCELLED" }, NOW)).toBe("over");
  });

  const session = (over: Partial<GroupSession> = {}): GroupSession => ({ id: A, seq: 1, status: "SCHEDULED", paid: true, canJoin: false, joinOpensAt: "2026-12-15T12:50:00.000Z", startsAt: "2026-12-15T13:00:00.000Z", endsAt: "2026-12-15T13:25:00.000Z", ...over });

  it("follows the API's flag whenever it is there, the clock only when it is absent, and never opens for a session that is over or not paid for", () => {
    expect(sessionJoinState(session(), Date.parse("2026-12-15T12:00:00.000Z"))).toBe("later");
    // `canJoin: false` stays false even when the clock has passed the opening time (the page reads the enrolment again).
    expect(sessionJoinState(session(), Date.parse("2026-12-15T12:51:00.000Z"))).toBe("later");
    const without = session();
    delete without.canJoin;
    expect(sessionJoinState(without, Date.parse("2026-12-15T12:51:00.000Z"))).toBe("open");
    expect(sessionJoinState(without, Date.parse("2026-12-15T12:00:00.000Z"))).toBe("later");
    expect(sessionJoinState(session({ canJoin: true }), Date.parse("2026-12-15T12:00:00.000Z"))).toBe("open");
    expect(sessionJoinState(session(), Date.parse("2026-12-15T13:30:00.000Z"))).toBe("closed");
    expect(sessionJoinState(session({ paid: false }), Date.parse("2026-12-15T13:00:00.000Z"))).toBe("closed");
    expect(sessionJoinState(session({ status: "CANCELLED" }), Date.parse("2026-12-15T13:00:00.000Z"))).toBe("closed");
  });

  it("finds the next paid session, counts the taught ones and says when to read the page again", () => {
    const sessions = [session({ id: "1", seq: 1, status: "COMPLETED", startsAt: "2026-12-08T13:00:00.000Z", endsAt: "2026-12-08T13:25:00.000Z" }), session({ id: "2", seq: 2 }), session({ id: "3", seq: 3, paid: false, startsAt: "2026-12-22T13:00:00.000Z", endsAt: "2026-12-22T13:25:00.000Z" })];
    expect(nextSessionOf(sessions, NOW)?.id).toBe("2");
    expect(sessionProgress(sessions)).toEqual({ done: 1, total: 2 });
    expect(sessionsNeedRefresh(sessions, Date.parse("2026-12-15T12:49:30.000Z"))).toBe(true);
    expect(sessionsNeedRefresh(sessions, Date.parse("2026-12-12T12:00:00.000Z"))).toBe(false);
  });

  it("finds the live enrolment that already holds a place in a weekly time", () => {
    const list = [
      { id: "a", sectionId: "s1", status: "CANCELLED" as const },
      { id: "b", sectionId: "s1", status: "HELD" as const },
      { id: "c", sectionId: "s2", status: "CONFIRMED" as const },
    ];
    expect(enrolmentInSection(list, "s1")).toBe("b");
    expect(enrolmentInSection(list, "s2")).toBe("c");
    expect(enrolmentInSection(list, "s3")).toBeUndefined();
    expect(enrolmentInSection(undefined, "s1")).toBeUndefined();
  });

  it("totals the refunds by state", () => {
    expect(refundTotals([{ status: "REQUESTED", amountMinor: 100 }, { status: "RECORDED", amountMinor: 250 }, { status: "RECORDED", amountMinor: 50 }, { status: "APPROVED", amountMinor: 10 }])).toEqual({ owed: 100, approved: 10, returned: 300 });
    expect(refundTotals(undefined)).toEqual({ owed: 0, approved: 0, returned: 0 });
  });
});

describe("the tutor's class form (D64)", () => {
  const valid: ClassDraft = { ...EMPTY_CLASS, title: "Times tables", description: "Fast practice.", subjectId: A, audience: "CHILDREN", childGroups: ["PRIMARY"], price: "12.50", minutes: "30", minLearners: "2", maxLearners: "8" };

  it("accepts a children's class with one age group and an adult class with none chosen", () => {
    expect(classProblems(valid, "KES", [30, 60])).toEqual([]);
    expect(classProblems({ ...valid, audience: "ADULTS", childGroups: [] }, "KES", [30, 60])).toEqual([]);
  });

  it("refuses a children's class with no age group (a class is for adults or for children)", () => {
    expect(classProblems({ ...valid, childGroups: [] }, "KES", [30])).toContain("ageGroupsRequired");
  });

  it("never sends adults together with children: the audience decides what is sent", () => {
    expect(audienceGroups({ audience: "ADULTS", childGroups: ["PRIMARY", "LOWER_SECONDARY"] })).toEqual(["ADULT"]);
    expect(audienceGroups({ audience: "CHILDREN", childGroups: ["UPPER_SECONDARY", "PRIMARY"] })).toEqual(["PRIMARY", "UPPER_SECONDARY"]);
    expect(audienceGroups({ audience: "CHILDREN", childGroups: [] })).toEqual([]);
    expect(toClassCreate({ ...valid, audience: "ADULTS", childGroups: ["PRIMARY"] }, "KES").ageGroups).toEqual(["ADULT"]);
  });

  it("checks the title, the description, the subject, the price, the length and the seats", () => {
    expect(classProblems({ ...valid, title: "ab" }, "KES", [30])).toContain("titleShort");
    expect(classProblems({ ...valid, title: "x".repeat(81) }, "KES", [30])).toContain("titleLong");
    expect(classProblems({ ...valid, description: " " }, "KES", [30])).toContain("descriptionRequired");
    expect(classProblems({ ...valid, description: "x".repeat(2001) }, "KES", [30])).toContain("descriptionLong");
    expect(classProblems({ ...valid, subjectId: "" }, "KES", [30])).toContain("subjectRequired");
    expect(classProblems({ ...valid, price: "0" }, "KES", [30])).toContain("priceInvalid");
    expect(classProblems({ ...valid, price: "abc" }, "KES", [30])).toContain("priceInvalid");
    expect(classProblems(valid, undefined, [30])).toContain("priceInvalid");
    expect(classProblems({ ...valid, minutes: "45" }, "KES", [30, 60])).toContain("minutesRequired");
    expect(classProblems({ ...valid, minLearners: "9" }, "KES", [30])).toContain("learnersOrder");
    expect(classProblems({ ...valid, maxLearners: "51" }, "KES", [30])).toContain("learnersInvalid");
    expect(classProblems({ ...valid, minLearners: "0" }, "KES", [30])).toContain("learnersInvalid");
  });

  it("builds the create body from a valid form and the update from what changed only", () => {
    expect(toClassCreate(valid, "KES")).toEqual({ title: "Times tables", description: "Fast practice.", subjectId: A, mediaFormat: "VIDEO", ageGroups: ["PRIMARY"], pricePerSessionMinor: 1250, sessionMinutes: 30, minLearners: 2, maxLearners: 8 });
    const mine: ClassMine = { id: B, title: "Times tables", description: "Fast practice.", subjectId: A, mediaFormat: "VIDEO", ageGroups: ["PRIMARY"], pricePerSessionMinor: 1250, sessionMinutes: 30, minLearners: 2, maxLearners: 8, status: "PUBLISHED" };
    expect(toClassUpdate(valid, mine, "KES")).toBeNull();
    const update = toClassUpdate({ ...valid, title: "Times tables 2", price: "15", audience: "ADULTS", childGroups: [] }, mine, "KES");
    expect(update).toEqual({ title: "Times tables 2", pricePerSessionMinor: 1500, ageGroups: ["ADULT"] });
    expect(returnsToReview(update)).toBe(true);
    expect(returnsToReview({ pricePerSessionMinor: 1500 })).toBe(false);
    expect(returnsToReview({ removeImage: true })).toBe(true);
  });

  it("starts an edit from the class as it is, price as a typed number", () => {
    const draft = draftOfClass({ title: "T", description: "D", subjectId: A, ageGroups: ["ADULT"], pricePerSessionMinor: 1250, sessionMinutes: 30, minLearners: 2, maxLearners: 8, mediaFormat: "AUDIO" }, (minor) => (minor / 100).toFixed(2));
    expect(draft).toMatchObject({ audience: "ADULTS", childGroups: [], price: "12.50", minutes: "30", mediaFormat: "AUDIO" });
    expect(draftOfClass({ ageGroups: ["PRIMARY", "UPPER_SECONDARY"] }, String)).toMatchObject({ audience: "CHILDREN", childGroups: ["PRIMARY", "UPPER_SECONDARY"] });
  });
});

describe("the tutor's weekly time form", () => {
  const NOW = Date.parse("2026-12-11T10:00:00.000Z");
  const ZONE = "Africa/Nairobi";
  const valid: SectionDraft = { ...EMPTY_SECTION, firstSessionOn: "2026-12-15", startTime: "16:00", sessionCount: "4" };

  it("takes the weekday from the first date and sends an explicit zone", () => {
    expect(isoDayOfDate("2026-12-15")).toBe(2);
    expect(isoDayOfDate("2026-12-13")).toBe(7);
    expect(isoDayOfDate("2026-02-30")).toBeNull();
    expect(toSectionCreate(valid, ZONE)).toEqual({ dayOfWeek: 2, startTime: "16:00", firstSessionOn: "2026-12-15", sessionCount: 4, timeZone: ZONE });
  });

  it("sends the deadline as an instant on the tutor's wall clock", () => {
    const body = toSectionCreate({ ...valid, deadlineDate: "2026-12-14", deadlineTime: "18:00" }, ZONE);
    // 18:00 in Nairobi is 15:00 UTC.
    expect(body.enrolmentDeadline).toBe("2026-12-14T15:00:00.000Z");
  });

  it("checks the date, the time, the count and the deadline", () => {
    expect(sectionProblems(valid, ZONE, "2026-12-11", NOW)).toEqual([]);
    expect(sectionProblems({ ...valid, firstSessionOn: "" }, ZONE, "2026-12-11", NOW)).toContain("dateRequired");
    expect(sectionProblems({ ...valid, firstSessionOn: "2026-12-01" }, ZONE, "2026-12-11", NOW)).toContain("datePast");
    expect(sectionProblems({ ...valid, startTime: "" }, ZONE, "2026-12-11", NOW)).toContain("timeRequired");
    expect(sectionProblems({ ...valid, sessionCount: "0" }, ZONE, "2026-12-11", NOW)).toContain("countInvalid");
    expect(sectionProblems({ ...valid, sessionCount: "53" }, ZONE, "2026-12-11", NOW)).toContain("countInvalid");
    expect(sectionProblems({ ...valid, deadlineDate: "2026-12-14" }, ZONE, "2026-12-11", NOW)).toContain("deadlineIncomplete");
    expect(sectionProblems({ ...valid, deadlineDate: "2026-12-10", deadlineTime: "10:00" }, ZONE, "2026-12-11", NOW)).toContain("deadlinePast");
    expect(sectionProblems({ ...valid, deadlineDate: "2026-12-16", deadlineTime: "10:00" }, ZONE, "2026-12-11", NOW)).toContain("deadlineAfterFirst");
    expect(sectionProblems({ ...valid, deadlineDate: "2026-12-14", deadlineTime: "10:00" }, ZONE, "2026-12-11", NOW)).toEqual([]);
  });

  it("finds the first session's instant in the time's own zone", () => {
    expect(firstInstantOf({ firstSessionOn: "2026-12-15", startTime: "16:00:00", timeZone: ZONE })).toBe("2026-12-15T13:00:00.000Z");
    expect(firstInstantOf({ firstSessionOn: "2026-12-15", startTime: "16:00" })).toBeUndefined();
  });

  it("offers what a time's state allows, as the API flags it", () => {
    expect(sectionActions({ status: "DRAFT", canCancel: false, deadlineMovable: false })).toEqual({ publish: true, edit: true, moveDeadline: false, cancel: false });
    expect(sectionActions({ status: "OPEN", canCancel: true, deadlineMovable: true })).toEqual({ publish: false, edit: false, moveDeadline: true, cancel: true });
    expect(sectionActions({ status: "CANCELLED", canCancel: false, deadlineMovable: false })).toEqual({ publish: false, edit: false, moveDeadline: false, cancel: false });
  });

  it("counts paid and held places on a roster", () => {
    expect(rosterCounts([{ status: "CONFIRMED" }, { status: "COMPLETED" }, { status: "HELD" }, { status: "CANCELLED" }])).toEqual({ paid: 2, held: 1 });
  });
});
