import { describe, expect, it } from "vitest";
import {
  DEFAULT_GENERATE_FORM,
  availabilityRequest,
  generateRequest,
  hasActiveJob,
  improvementPercent,
  isActive,
  isUnavailable,
  latestJob,
  parseTimeLimit,
  resultNumbers,
  sameSlots,
  slotKey,
  slotSet,
  sortUnplaced,
  toggleDay,
  togglePeriod,
  validateGenerateForm,
} from "./generator";
import type { GenerationJob, GenerationSummary, UnplacedLessons } from "./queries";

function job(over: Partial<GenerationJob>): GenerationJob {
  return {
    id: "j1",
    versionId: "v1",
    status: "QUEUED",
    existing: "KEEP_LOCKED",
    timeLimitSeconds: 20,
    seed: 1,
    weekdays: [1, 2, 3, 4, 5],
    progress: 0,
    cancelRequested: false,
    queuedAt: "2026-12-16T10:00:00Z",
    ...over,
  };
}

function unplaced(over: Partial<UnplacedLessons>): UnplacedLessons {
  return { classId: "c1", className: "5A", subjectId: "s1", subjectName: "Maths", lessons: 1, reason: "NOT_FOUND", a: 0, b: 0, ...over };
}

function summary(over: Partial<GenerationSummary>): GenerationSummary {
  return {
    requiredLessons: 14,
    keptLessons: 1,
    placedLessons: 13,
    unplacedLessons: 1,
    splitDoubles: 0,
    lessonsWithoutTeacher: 0,
    skippedRequirements: 0,
    penalty: { total: 40, classGaps: 10, teacherGaps: 6, spread: 8, teacherBalance: 16 },
    initialPenalty: 100,
    elapsedMillis: 900,
    timeLimitReached: false,
    seed: 1,
    unplaced: [unplaced({})],
    ...over,
  };
}

describe("the generate form", () => {
  it("starts with the safe choices: locked lessons kept, 20 seconds, five days", () => {
    expect(generateRequest(DEFAULT_GENERATE_FORM)).toEqual({ existing: "KEEP_LOCKED", timeLimitSeconds: 20, weekdays: [1, 2, 3, 4, 5] });
  });

  it("adds Saturday on request and sends what was chosen", () => {
    expect(generateRequest({ existing: "KEEP_NONE", timeLimit: "45", sixDays: true })).toEqual({
      existing: "KEEP_NONE",
      timeLimitSeconds: 45,
      weekdays: [1, 2, 3, 4, 5, 6],
    });
  });

  it("checks the time limit like the API does (1 to 120 whole seconds)", () => {
    expect(validateGenerateForm(DEFAULT_GENERATE_FORM)).toBeNull();
    expect(validateGenerateForm({ ...DEFAULT_GENERATE_FORM, timeLimit: "" })).toBe("required");
    expect(validateGenerateForm({ ...DEFAULT_GENERATE_FORM, timeLimit: "0" })).toBe("timeLimit");
    expect(validateGenerateForm({ ...DEFAULT_GENERATE_FORM, timeLimit: "121" })).toBe("timeLimit");
    expect(validateGenerateForm({ ...DEFAULT_GENERATE_FORM, timeLimit: "120" })).toBeNull();
    expect(parseTimeLimit("1.5")).toBeNull();
    expect(parseTimeLimit(" 30 ")).toBe(30);
  });
});

describe("reading the runs", () => {
  it("takes the newest run and knows when one is still going", () => {
    expect(latestJob(undefined)).toBeNull();
    expect(latestJob([])).toBeNull();
    const jobs = [job({ id: "new", status: "RUNNING" }), job({ id: "old", status: "COMPLETED" })];
    expect(latestJob(jobs)?.id).toBe("new");
    expect(hasActiveJob(jobs)).toBe(true);
    expect(hasActiveJob([job({ status: "FAILED" }), job({ status: "CANCELLED" }), job({ status: "COMPLETED" })])).toBe(false);
    expect(isActive(job({ status: "QUEUED" }))).toBe(true);
  });

  it("reports the numbers of a finished run as the API sent them", () => {
    const n = resultNumbers(summary({}));
    expect(n).toEqual({ placed: 13, unplaced: 1, kept: 1, groups: 1, complete: false });
    expect(resultNumbers(summary({ unplacedLessons: 0, unplaced: [] })).complete).toBe(true);
  });

  it("says how much of the first penalty the improvement removed", () => {
    expect(improvementPercent(summary({}))).toBe(60);
    expect(improvementPercent(summary({ initialPenalty: 0 }))).toBe(0);
    expect(improvementPercent(summary({ initialPenalty: 30 }))).toBe(0);
  });

  it("lists the causes the school can fix first, then by class and subject", () => {
    const sorted = sortUnplaced([
      unplaced({ reason: "NOT_FOUND", className: "5A" }),
      unplaced({ reason: "TEACHER_OVERLOADED", className: "6B", subjectName: "Maths" }),
      unplaced({ reason: "TEACHER_OVERLOADED", className: "5A", subjectName: "English" }),
      unplaced({ reason: "NO_ROOM", className: "5A" }),
    ]);
    expect(sorted.map((u) => `${u.reason}:${u.className}`)).toEqual(["TEACHER_OVERLOADED:5A", "TEACHER_OVERLOADED:6B", "NO_ROOM:5A", "NOT_FOUND:5A"]);
  });
});

describe("a teacher's unavailable periods", () => {
  it("reads the API's slots and toggles single periods", () => {
    const set = slotSet([{ weekday: 1, periodNo: 2 }, { weekday: 3 }]);
    expect(set.has(slotKey(1, 2))).toBe(true);
    expect(set.has(slotKey(3, null))).toBe(true);
    expect(isUnavailable(set, 1, 2)).toBe(true);
    expect(isUnavailable(set, 1, 3)).toBe(false);
    expect(isUnavailable(set, 3, 5)).toBe(true);
    expect(togglePeriod(set, 1, 3).has(slotKey(1, 3))).toBe(true);
    expect(togglePeriod(set, 1, 2).has(slotKey(1, 2))).toBe(false);
  });

  it("a whole day absorbs the day's periods, and clearing it leaves the day free", () => {
    const set = toggleDay(slotSet([{ weekday: 2, periodNo: 1 }, { weekday: 2, periodNo: 4 }, { weekday: 3, periodNo: 1 }]), 2);
    expect([...set].sort()).toEqual(["2:day", "3:1"]);
    expect([...toggleDay(set, 2)]).toEqual(["3:1"]);
  });

  it("sends the slots ordered by weekday and period, a whole day without a period number", () => {
    const set = slotSet([{ weekday: 3, periodNo: 2 }, { weekday: 1, periodNo: 4 }, { weekday: 1, periodNo: 1 }, { weekday: 2 }]);
    expect(availabilityRequest(set)).toEqual({
      unavailable: [{ weekday: 1, periodNo: 1 }, { weekday: 1, periodNo: 4 }, { weekday: 2 }, { weekday: 3, periodNo: 2 }],
    });
    expect(availabilityRequest(new Set())).toEqual({ unavailable: [] });
  });

  it("knows when nothing changed", () => {
    expect(sameSlots(new Set(["1:2"]), new Set(["1:2"]))).toBe(true);
    expect(sameSlots(new Set(["1:2"]), new Set(["1:3"]))).toBe(false);
    expect(sameSlots(new Set(), new Set(["1:2"]))).toBe(false);
  });
});
