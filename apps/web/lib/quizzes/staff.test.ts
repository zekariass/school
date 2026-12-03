import { describe, expect, it } from "vitest";
import { describeAnswer } from "./describe";
import { parseDecimal } from "./number";
import { quizActions } from "./staff/actions";
import { gradeDraftsFrom, gradeEntries } from "./staff/grade-form";
import { changeType, draftFromQuestion, emptyQuestion, questionProblems, questionRequest, removeOption, removeTarget, type QuestionDraft } from "./staff/question-form";
import { createBody, emptySettings, hasChanges, settingsFrom, settingsProblems, updateBody } from "./staff/settings-form";
import type { AttemptAnswer, QuizDetail, QuizQuestion } from "./staff/types";

const ZONE = "Africa/Nairobi";

function quiz(over: Partial<QuizDetail> = {}): QuizDetail {
  return {
    id: "q", assessmentId: "a", classId: "c", title: "Fractions", status: "DRAFT", attemptsAllowed: 1, shuffleQuestions: false, shuffleOptions: false,
    scoringPolicy: "BEST", answersRelease: "MANUAL", closed: false, answersReleased: false, assessmentStatus: "DRAFT", timeZone: ZONE, totalPoints: 0,
    attempts: { total: 0, inProgress: 0, submitted: 0, graded: 0 }, questions: [], version: 1, ...over,
  };
}

describe("numbers as people type them", () => {
  it("take a comma or a point within the digits the API keeps", () => {
    expect(parseDecimal(" 12,50 ", 2)).toBe(12.5);
    expect(parseDecimal("-0.000001", 6)).toBe(-0.000001);
    for (const bad of ["", "abc", "1.2.3", "1e5", "1.234"]) expect(parseDecimal(bad, 2), bad).toBeNull();
    expect(parseDecimal("999999999999.999999", 6)).toBeNull();
  });
});

describe("the settings of a quiz", () => {
  const state = { ...emptySettings("sub-1", "per-1"), title: " Fractions ", weight: "10", timeLimit: "30", attempts: "2", opensAt: "2026-03-01T08:00", closesAt: "2026-03-01T09:00" };

  it("send the window as instants of the school's clock", () => {
    expect(createBody(state, ZONE)).toEqual({
      title: "Fractions", subjectId: "sub-1", academicPeriodId: "per-1", weight: 10, timeLimitMinutes: 30, attemptsAllowed: 2, shuffleQuestions: false,
      shuffleOptions: false, scoringPolicy: "BEST", answersRelease: "MANUAL", opensAt: "2026-03-01T05:00:00.000Z", closesAt: "2026-03-01T06:00:00.000Z",
    });
  });

  it("say what is wrong", () => {
    expect(settingsProblems(state, ZONE)).toEqual([]);
    expect(settingsProblems({ ...state, title: " ", weight: "101", timeLimit: "0", attempts: "11", closesAt: "2026-03-01T08:00" }, ZONE)).toEqual([
      "titleRequired", "weightInvalid", "timeLimitInvalid", "attemptsInvalid", "windowOrder",
    ]);
  });

  it("send only what changed, and ask to clear a limit or a time", () => {
    const stored = quiz({ timeLimitMinutes: 30, opensAt: "2026-03-01T05:00:30Z", closesAt: "2026-03-01T06:00:00Z" });
    const same = settingsFrom(stored);
    expect(same.opensAt).toBe("2026-03-01T08:00");
    expect(hasChanges(updateBody(same, stored))).toBe(false);
    expect(updateBody({ ...same, timeLimit: "", closesAt: "", opensAt: "2026-03-01T07:00", shuffleOptions: true }, stored)).toEqual({
      clearTimeLimit: true, clearClosesAt: true, opensAt: "2026-03-01T04:00:00.000Z", shuffleOptions: true,
    });
  });
});

/** A draft with its words filled in. */
function filled(type: Parameters<typeof emptyQuestion>[0], patch: (d: QuestionDraft) => Partial<QuestionDraft> = () => ({})): QuestionDraft {
  const base = emptyQuestion(type);
  const draft = {
    ...base,
    prompt: "Which?",
    options: base.options.map((o, i) => ({ ...o, text: `item ${i + 1}` })),
    targets: base.targets.map((o, i) => ({ ...o, text: `match ${i + 1}` })),
  };
  return { ...draft, ...patch(draft) };
}

const counting = () => {
  let n = 0;
  return () => ((n = (n * 31 + 7) % 101), n / 101);
};

describe("writing questions", () => {
  it("asks for the key of each type", () => {
    expect(questionProblems(emptyQuestion("SINGLE_CHOICE"))).toEqual(["promptRequired", "optionRequired", "correctMissing"]);
    expect(questionProblems(filled("TRUE_FALSE"))).toEqual(["truthMissing"]);
    expect(questionProblems(filled("SHORT_TEXT"))).toEqual(["acceptedMissing"]);
    expect(questionProblems(filled("NUMERIC", () => ({ number: "x", tolerance: "-1" })))).toEqual(["numberInvalid", "toleranceInvalid"]);
    expect(questionProblems(filled("MATCHING"))).toEqual(["matchMissing"]);
    expect(questionProblems(filled("ESSAY", () => ({ points: "0" })))).toEqual(["pointsInvalid"]);
    expect(questionProblems(filled("ORDERING"))).toEqual([]);
  });

  it("builds the body of each type", () => {
    const single = filled("SINGLE_CHOICE", (d) => ({ correct: [d.options[1]!.id], explanation: " Because. " }));
    expect(questionRequest(single)).toEqual({ type: "SINGLE_CHOICE", prompt: "Which?", points: 1, explanation: "Because.", options: single.options, key: { optionId: single.options[1]!.id } });
    expect(questionRequest(filled("TRUE_FALSE", () => ({ truth: false })))).toEqual({ type: "TRUE_FALSE", prompt: "Which?", points: 1, key: { value: false } });
    expect(questionRequest(filled("SHORT_TEXT", () => ({ accepted: "four\n\n 4 \n" }))).key).toEqual({ acceptedAnswers: ["four", "4"], caseSensitive: false });
    expect(questionRequest(filled("NUMERIC", () => ({ number: "3,14", tolerance: "0.01" }))).key).toEqual({ number: 3.14, tolerance: 0.01 });
    expect(questionRequest(filled("ESSAY"))).toEqual({ type: "ESSAY", prompt: "Which?", points: 1 });
  });

  it("gives the items of an ordering new random ids, with the order only in the key", () => {
    const draft = filled("ORDERING", (d) => ({ options: [...d.options, { id: "o3", text: "item 3" }] }));
    const body = questionRequest(draft, counting());
    const text = new Map(body.options!.map((o) => [o.id, o.text]));
    expect(body.key!.order!.map((id) => text.get(id))).toEqual(["item 1", "item 2", "item 3"]);
    expect(body.options!.map((o) => o.id)).not.toContain("o3");
    expect(new Set(body.options!.map((o) => o.id)).size).toBe(3);
  });

  it("gives both sides of a matching new random ids and keeps the pairs", () => {
    const draft = filled("MATCHING", (d) => ({ matches: { [d.options[0]!.id]: d.targets[1]!.id, [d.options[1]!.id]: d.targets[0]!.id } }));
    const body = questionRequest(draft);
    const left = new Map(body.options!.map((o) => [o.id, o.text]));
    const right = new Map(body.targets!.map((o) => [o.id, o.text]));
    expect(body.key!.pairs!.map((p) => [left.get(p.leftId), right.get(p.rightId)])).toEqual([
      ["item 1", "match 2"],
      ["item 2", "match 1"],
    ]);
    for (const o of [...draft.options, ...draft.targets]) expect([...left.keys(), ...right.keys()]).not.toContain(o.id);
  });

  it("reads a stored question back, an ordering in its correct order", () => {
    const stored: QuizQuestion = {
      id: "qq", type: "ORDERING", prompt: "Order", points: 2, sortOrder: 0, targets: [],
      options: [{ id: "b", text: "second" }, { id: "a", text: "first" }],
      key: { order: ["a", "b"] },
    };
    const draft = draftFromQuestion(stored);
    expect(draft.options.map((o) => o.text)).toEqual(["first", "second"]);
    expect(questionRequest(draft).id).toBe("qq");
  });

  it("drops from the key what is removed, and keeps the words when the kind changes", () => {
    const multi = filled("MULTI_CHOICE", (d) => ({ correct: d.options.map((o) => o.id) }));
    expect(removeOption(multi, multi.options[0]!.id).correct).toEqual([multi.options[1]!.id]);
    const matching = filled("MATCHING", (d) => ({ matches: { [d.options[0]!.id]: d.targets[0]!.id } }));
    expect(removeTarget(matching, matching.targets[0]!.id).matches).toEqual({});
    const changed = changeType(multi, "SINGLE_CHOICE");
    expect(changed.options).toEqual(multi.options);
    expect(changed.correct).toEqual([]);
    expect(changed.uid).toBe(multi.uid);
  });
});

describe("marking an attempt", () => {
  const answer = (over: Partial<AttemptAnswer>): AttemptAnswer => ({ questionId: "q1", type: "ESSAY", prompt: "p", options: [], targets: [], points: 5, gradedByTeacher: false, needsGrading: true, ...over });

  it("sends only what changed, feedback only when it changed", () => {
    const answers = [answer({}), answer({ questionId: "q2", pointsAwarded: 2, feedback: "ok" }), answer({ questionId: "q3", pointsAwarded: 1 })];
    const drafts = gradeDraftsFrom(answers);
    expect(gradeEntries(answers, drafts)).toEqual({ entries: [], problems: {} });
    expect(gradeEntries(answers, { ...drafts, q1: { points: "4,5", feedback: "Good" }, q2: { points: "2", feedback: "" } })).toEqual({
      entries: [{ questionId: "q1", pointsAwarded: 4.5, feedback: "Good" }, { questionId: "q2", pointsAwarded: 2, feedback: "" }],
      problems: {},
    });
  });

  it("refuses points outside the question and feedback without points", () => {
    const answers = [answer({}), answer({ questionId: "q2" })];
    expect(gradeEntries(answers, { q1: { points: "6", feedback: "" }, q2: { points: "", feedback: "x" } }).problems).toEqual({ q1: "pointsInvalid", q2: "pointsMissing" });
  });
});

describe("the steps a quiz offers", () => {
  const none = { edit: false, give: false, close: false, releaseAnswers: false, grade: false, transfer: false };

  it("follow its state, and nothing without canWrite", () => {
    expect(quizActions(quiz(), false)).toEqual(none);
    expect(quizActions(quiz(), true)).toEqual({ ...none, edit: true, give: true });
    expect(quizActions(quiz({ status: "PUBLISHED", assessmentStatus: "OPEN" }), true)).toEqual({ ...none, close: true, grade: true });
    expect(quizActions(quiz({ status: "PUBLISHED", closed: true, assessmentStatus: "GRADING" }), true)).toEqual({ ...none, releaseAnswers: true, grade: true, transfer: true });
    expect(quizActions(quiz({ status: "PUBLISHED", closed: true, answersRelease: "NEVER", assessmentStatus: "PUBLISHED" }), true)).toEqual(none);
    expect(quizActions(quiz({ status: "PUBLISHED", closed: true, answersReleased: true, assessmentStatus: "PUBLISHED" }), true)).toEqual(none);
  });
});

describe("naming an answer", () => {
  const options = [{ id: "a", text: "Apple" }, { id: "b", text: "Banana" }];
  it("uses the words of the options and says none for nothing", () => {
    expect(describeAnswer("SINGLE_CHOICE", options, [], { optionId: "b" })).toEqual({ kind: "text", text: "Banana" });
    expect(describeAnswer("ORDERING", options, [], { order: ["b", "a"] })).toEqual({ kind: "list", items: ["Banana", "Apple"], ordered: true });
    expect(describeAnswer("MATCHING", options, [{ id: "x", text: "Yellow" }], { pairs: [{ leftId: "b", rightId: "x" }] })).toEqual({ kind: "pairs", pairs: [["Banana", "Yellow"]] });
    expect(describeAnswer("TRUE_FALSE", [], [], { value: false })).toEqual({ kind: "bool", value: false });
    expect(describeAnswer("ESSAY", [], [], undefined)).toEqual({ kind: "none" });
    expect(describeAnswer("MULTI_CHOICE", options, [], {})).toEqual({ kind: "none" });
  });
});
