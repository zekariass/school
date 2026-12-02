import { describe, expect, it } from "vitest";
import {
  canCheck,
  earliestEffective,
  emptyPeriodForm,
  entryRequest,
  isClean,
  minutesOf,
  overrideRequest,
  periodFormOf,
  periodRequest,
  requirementRequest,
  roomRequest,
  toHHmm,
  validateCapacity,
  validateEffectiveFrom,
  validateMaxPerDay,
  validateName,
  validateOverride,
  validatePerWeek,
  validatePeriod,
  validateTeachers,
  type OverrideForm,
  type PeriodForm,
} from "./forms";
import type { BellPeriod } from "./queries";

const bell = (id: string, periodNo: number, startsAt: string, endsAt: string): BellPeriod => ({ id, periodNo, kind: "LESSON", startsAt, endsAt, labels: {} });
const P1 = bell("p1", 1, "08:00:00", "08:45:00");
const P2 = bell("p2", 2, "08:45:00", "09:30:00");

const form = (over: Partial<PeriodForm>): PeriodForm => ({ periodNo: "3", kind: "LESSON", startsAt: "09:30", endsAt: "10:15", labels: {}, ...over });

describe("times", () => {
  it("accepts HH:mm and HH:mm:ss and rejects the rest", () => {
    expect(toHHmm("8:05")).toBe("08:05");
    expect(toHHmm("08:05:30")).toBe("08:05");
    expect(toHHmm("24:00")).toBeNull();
    expect(toHHmm("8")).toBeNull();
    expect(minutesOf("09:30")).toBe(570);
    expect(minutesOf("x")).toBeNaN();
  });
});

describe("a bell period", () => {
  it("accepts a free number and a gap-free time", () => {
    expect(isClean(validatePeriod(form({}), [P1, P2]))).toBe(true);
  });

  it("refuses a taken number, a number out of range and a missing one", () => {
    expect(validatePeriod(form({ periodNo: "2" }), [P1, P2]).periodNo).toBe("taken");
    expect(validatePeriod(form({ periodNo: "21" }), [P1, P2]).periodNo).toBe("range");
    expect(validatePeriod(form({ periodNo: "" }), [P1, P2]).periodNo).toBe("required");
  });

  it("lets a period keep its own number and time while it is edited", () => {
    expect(isClean(validatePeriod(periodFormOf(P2), [P1, P2], "p2"))).toBe(true);
  });

  it("refuses an end that is not after the start and an overlap with another period", () => {
    expect(validatePeriod(form({ endsAt: "09:30" }), [P1, P2]).endsAt).toBe("order");
    expect(validatePeriod(form({ startsAt: "09:00", endsAt: "10:00" }), [P1, P2]).endsAt).toBe("overlap");
    expect(validatePeriod(form({ startsAt: "nope" }), [P1, P2]).startsAt).toBe("invalid");
  });

  it("starts a new period where the last one ends, with the next number", () => {
    expect(emptyPeriodForm([P1, P2])).toMatchObject({ periodNo: "3", startsAt: "09:30", endsAt: "" });
    expect(emptyPeriodForm([])).toMatchObject({ periodNo: "1", startsAt: "08:00" });
  });

  it("sends clean times and only the labels that have text", () => {
    expect(periodRequest(form({ startsAt: "9:30", labels: { en: " Maths ", fr: "  " } }))).toEqual({
      periodNo: 3,
      kind: "LESSON",
      startsAt: "09:30",
      endsAt: "10:15",
      labels: { en: "Maths" },
    });
  });
});

describe("names, rooms and requirements", () => {
  it("checks the name and the limits of the API", () => {
    expect(validateName("  ")).toBe("required");
    expect(validateName("x".repeat(101))).toBe("tooLong");
    expect(validateName("Autumn")).toBeNull();
    expect(validateCapacity("")).toBeNull();
    expect(validateCapacity("0")).toBe("range");
    expect(validateCapacity("2001")).toBe("range");
    expect(validatePerWeek("21")).toBe("range");
    expect(validatePerWeek("")).toBe("required");
    expect(validateMaxPerDay("9")).toBe("range");
    expect(validateMaxPerDay("2")).toBeNull();
  });

  it("builds the room and requirement requests without empty optional fields", () => {
    expect(roomRequest({ name: " Lab 1 ", roomType: "LAB", capacity: "" })).toEqual({ name: "Lab 1", roomType: "LAB" });
    expect(roomRequest({ name: "Hall", roomType: "HALL", capacity: "300" })).toEqual({ name: "Hall", roomType: "HALL", capacity: 300 });
    expect(requirementRequest("c", "s", { periodsPerWeek: "4", maxPerDay: "2", needsDouble: true, roomType: "", teacherId: "" })).toEqual({
      classId: "c",
      subjectId: "s",
      periodsPerWeek: 4,
      maxPerDay: 2,
      needsDouble: true,
    });
  });
});

describe("a lesson", () => {
  it("allows up to four teachers, none twice, one lead", () => {
    expect(validateTeachers([{ teacherId: "a", role: "LEAD" }, { teacherId: "b", role: "CO" }])).toBeNull();
    expect(validateTeachers([{ teacherId: "a", role: "LEAD" }, { teacherId: "a", role: "CO" }])).toBe("teachersDuplicate");
    expect(validateTeachers([{ teacherId: "a", role: "LEAD" }, { teacherId: "b", role: "LEAD" }])).toBe("teachersLead");
    expect(validateTeachers(["a", "b", "c", "d", "e"].map((teacherId) => ({ teacherId, role: "CO" as const })))).toBe("teachersMax");
    expect(validateTeachers([{ teacherId: "", role: "LEAD" }, { teacherId: "", role: "LEAD" }])).toBeNull();
  });

  it("sends the room and the teachers that were chosen", () => {
    const f = { classId: "c", subjectId: "s", weekday: 2, periodId: "p", roomId: "", teachers: [{ teacherId: "t", role: "LEAD" as const }, { teacherId: "", role: "CO" as const }] };
    expect(entryRequest(f)).toEqual({ classId: "c", subjectId: "s", weekday: 2, periodId: "p", teachers: [{ teacherId: "t", role: "LEAD" }] });
    expect(entryRequest({ ...f, roomId: "r" })).toMatchObject({ roomId: "r" });
  });

  it("asks the API for a clash check only when the form names a slot and a subject", () => {
    const f = { classId: "c", subjectId: "s", weekday: 2, periodId: "p", roomId: "", teachers: [] };
    expect(canCheck(f)).toBe(true);
    expect(canCheck({ ...f, subjectId: "" })).toBe(false);
    expect(canCheck({ ...f, periodId: "" })).toBe(false);
    expect(canCheck({ ...f, teachers: [{ teacherId: "a", role: "LEAD" }, { teacherId: "a", role: "CO" }] })).toBe(false);
  });
});

describe("publishing", () => {
  const year = { startsOn: "2026-09-01", endsOn: "2027-06-30" };

  it("accepts today and later inside the academic year, in the school's zone", () => {
    expect(validateEffectiveFrom("2026-12-02", "2026-12-02", year)).toBeNull();
    expect(validateEffectiveFrom("2027-06-30", "2026-12-02", year)).toBeNull();
  });

  it("refuses a missing, impossible, past or out-of-year date", () => {
    expect(validateEffectiveFrom("", "2026-12-02", year)).toBe("required");
    expect(validateEffectiveFrom("2026-02-30", "2026-12-02", year)).toBe("invalid");
    expect(validateEffectiveFrom("2026-12-01", "2026-12-02", year)).toBe("past");
    expect(validateEffectiveFrom("2027-07-01", "2026-12-02", year)).toBe("outsideYear");
  });

  it("starts the picker at today, or at the start of a year that has not begun", () => {
    expect(earliestEffective("2026-12-02", year)).toBe("2026-12-02");
    expect(earliestEffective("2026-08-01", year)).toBe("2026-09-01");
    expect(earliestEffective("2026-12-02")).toBe("2026-12-02");
  });
});

describe("an override", () => {
  const base: OverrideForm = { entryId: "e", onDate: "2026-12-03", type: "CANCELLED", substituteTeacherId: "", roomId: "", reasonCode: "" };

  it("needs a substitute for a substitution and a room for a room change", () => {
    expect(validateOverride(base, "2026-12-02")).toEqual({ entryId: null, onDate: null, substituteTeacherId: null, roomId: null });
    expect(validateOverride({ ...base, type: "SUBSTITUTE" }, "2026-12-02").substituteTeacherId).toBe("substituteNeeded");
    expect(validateOverride({ ...base, type: "ROOM_CHANGE" }, "2026-12-02").roomId).toBe("roomNeeded");
  });

  it("refuses a past date and an impossible one", () => {
    expect(validateOverride({ ...base, onDate: "2026-12-01" }, "2026-12-02").onDate).toBe("past");
    expect(validateOverride({ ...base, onDate: "2026-13-01" }, "2026-12-02").onDate).toBe("invalid");
    expect(validateOverride({ ...base, entryId: "" }, "2026-12-02").entryId).toBe("required");
  });

  it("sends only what the type uses", () => {
    expect(overrideRequest({ ...base, substituteTeacherId: "t", roomId: "r", reasonCode: "EXAM" })).toEqual({ entryId: "e", onDate: "2026-12-03", type: "CANCELLED", reasonCode: "EXAM" });
    expect(overrideRequest({ ...base, type: "SUBSTITUTE", substituteTeacherId: "t", roomId: "r" })).toEqual({ entryId: "e", onDate: "2026-12-03", type: "SUBSTITUTE", substituteTeacherId: "t" });
    expect(overrideRequest({ ...base, type: "ROOM_CHANGE", substituteTeacherId: "t", roomId: "r" })).toEqual({ entryId: "e", onDate: "2026-12-03", type: "ROOM_CHANGE", roomId: "r" });
  });
});
