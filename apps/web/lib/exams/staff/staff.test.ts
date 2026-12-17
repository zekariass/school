import { describe, expect, it } from "vitest";
import { navItems, schoolAccess } from "@/lib/school/access";
import { bankProblems, bankQuestionFrom, bankQuestionRequest, composeProblems, composeRequest, emptyBank, emptyCompose, importCode } from "./bank-form";
import { createKeyTracker } from "./op-key";
import { emptySitting, networkLines, queueRows, sittingActions, sittingProblems, sittingRequest, summarizeStatus } from "./sitting-form";
import type { BankQuestionDetail } from "./types";

describe("banks and composing", () => {
  it("needs a subject for a subject team", () => {
    expect(bankProblems({ ...emptyBank(), name: "A", visibility: "SUBJECT_TEAM" })).toEqual(["subjectRequired"]);
    expect(bankProblems({ ...emptyBank(), name: " " })).toEqual(["nameRequired"]);
  });

  it("keeps a question's key and sends no id of its own", () => {
    const detail = {
      id: "q1", bankId: "b1", type: "SINGLE_CHOICE", prompt: "2+2?", options: [{ id: "a", text: "3" }, { id: "b", text: "4" }], targets: [],
      key: { optionId: "b" }, points: 2, difficulty: 3, language: "en", status: "DRAFT", questionVersion: 1, canEdit: true, canApprove: true,
    } as BankQuestionDetail;
    const body = bankQuestionRequest(bankQuestionFrom(detail));
    expect(body).toMatchObject({ type: "SINGLE_CHOICE", points: 2, difficulty: 3, language: "en", key: { optionId: "b" } });
    expect(body).not.toHaveProperty("id");
  });

  it("picks questions or draws them", () => {
    expect(composeProblems(emptyCompose())).toEqual(["bankRequired"]);
    expect(composeProblems({ ...emptyCompose(), bankId: "b" })).toEqual(["nothingPicked"]);
    expect(composeRequest({ ...emptyCompose(), bankId: "b", picked: ["q1"] })).toEqual({ questionIds: ["q1"] });
    expect(composeRequest({ ...emptyCompose(), bankId: "b", mode: "draw", count: "3", difficulty: "2" })).toEqual({ draws: [{ bankId: "b", count: 3, difficulties: [2] }] });
    expect(importCode("something_new")).toBe("question_invalid");
  });

  it("keeps the Idempotency-Key while the same request is retried", () => {
    let n = 0;
    const keys = createKeyTracker(() => String(++n));
    expect([keys.keyFor({ a: 1 }), keys.keyFor({ a: 1 }), keys.keyFor({ a: 2 })]).toEqual(["1", "1", "2"]);
    keys.done();
    expect(keys.keyFor({ a: 2 })).toBe("3");
  });

  it("shows the menu item only where the API let the person in", () => {
    const teacher = schoolAccess({ scopes: [], memberships: [{ type: "TEACHER", schoolSlug: "s" }] }, "s");
    expect(navItems(teacher)).not.toContain("questionBanks");
    expect(navItems(teacher, { questionBanksEnabled: true })).toContain("questionBanks");
    const student = schoolAccess({ scopes: [], memberships: [{ type: "STUDENT", schoolSlug: "s" }] }, "s");
    expect(navItems(student, { questionBanksEnabled: true })).not.toContain("questionBanks");
  });
});

describe("a sitting", () => {
  const state = { ...emptySitting(), opensAt: "2026-03-01T09:00", closesAt: "2026-03-01T11:00" };

  it("is picked in the school's zone and sent as instants", () => {
    expect(sittingRequest({ ...state, networks: " 10.0.0.0/8\n\n192.168.1.7 " }, "Africa/Nairobi")).toMatchObject({
      opensAt: "2026-03-01T06:00:00.000Z",
      closesAt: "2026-03-01T08:00:00.000Z",
      durationMinutes: 60,
      allowedNetworks: ["10.0.0.0/8", "192.168.1.7"],
    });
    expect(networkLines("")).toEqual([]);
  });

  it("refuses an impossible window and numbers", () => {
    expect(sittingProblems({ ...state, closesAt: "2026-03-01T09:00", duration: "0" }, "UTC")).toEqual(["windowOrder", "durationInvalid"]);
    expect(sittingProblems(emptySitting(), "UTC")).toEqual(["opensRequired", "closesRequired"]);
  });

  it("offers steps from canManage and the state", () => {
    expect(sittingActions({ canManage: true, state: "SCHEDULED", accessCodeSet: false })).toMatchObject({ change: true, newCode: true, removeCode: false });
    expect(sittingActions({ canManage: true, state: "OPEN", accessCodeSet: true })).toMatchObject({ change: false, newCode: true, removeCode: true });
    expect(sittingActions({ canManage: true, state: "CLOSED", accessCodeSet: true })).toMatchObject({ newCode: false, addTime: false, accommodations: true });
    expect(sittingActions({ canManage: false, state: "OPEN", accessCodeSet: true })).toEqual({ change: false, newCode: false, removeCode: false, accommodations: false, addTime: false });
  });

  it("summarises where students stand and what waits for marking", () => {
    expect(summarizeStatus([{ state: "NOT_STARTED" }, { state: "IN_PROGRESS" }, { state: "SUBMITTED" }, { state: "GRADED" }])).toEqual({ notStarted: 1, running: 1, handedIn: 2 });
    const item = { attemptId: "a", studentId: "s", questionId: "q", type: "ESSAY" as const, needsGrading: true, attemptVersion: 1 };
    expect(queueRows([item, { ...item, questionId: "r", needsGrading: false }])).toEqual([{ attemptId: "a", waiting: 1, toCheck: 1 }]);
  });
});
