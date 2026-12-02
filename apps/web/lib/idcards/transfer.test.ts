import { describe, expect, it } from "vitest";
import { ApiRequestError } from "@/lib/api-error";
import { idCardProblemKind, isFeatureOff } from "./problems";
import { hasLeft, markTransferredBody, parseLeftOn, transferAccess } from "./transfer";

describe("the day the student left", () => {
  it("is empty for today (the API's default in the school's zone)", () => {
    expect(parseLeftOn("", "2026-12-02")).toEqual({ ok: true, leftOn: undefined });
    expect(markTransferredBody(undefined)).toEqual({});
    expect(markTransferredBody("2026-11-30")).toEqual({ leftOn: "2026-11-30" });
  });
  it("is checked against the school's today and the admission day", () => {
    expect(parseLeftOn("2026-12-02", "2026-12-02", "2025-09-01")).toEqual({ ok: true, leftOn: "2026-12-02" });
    expect(parseLeftOn("2026-12-03", "2026-12-02")).toEqual({ ok: false, error: "future" });
    expect(parseLeftOn("2025-08-31", "2026-12-02", "2025-09-01")).toEqual({ ok: false, error: "beforeAdmission" });
    expect(parseLeftOn("2025-08-31", "2026-12-02")).toEqual({ ok: true, leftOn: "2025-08-31" });
    expect(parseLeftOn("02/12/2026", "2026-12-02")).toEqual({ ok: false, error: "invalid" });
    expect(parseLeftOn("2026-13-40", "2026-12-02")).toEqual({ ok: false, error: "invalid" });
  });
});

describe("who sees which transfer button", () => {
  const manage = new Set(["school.students.manage"]);
  it("shows Mark for an active or pending student and Reinstate for a transferred one, to managers with the full record", () => {
    expect(transferAccess({ status: "ACTIVE", accessLevel: "FULL" }, manage)).toEqual({ canMark: true, canReinstate: false });
    expect(transferAccess({ status: "PENDING", accessLevel: "FULL" }, manage)).toEqual({ canMark: true, canReinstate: false });
    expect(transferAccess({ status: "TRANSFERRED", accessLevel: "FULL" }, manage)).toEqual({ canMark: false, canReinstate: true });
    expect(transferAccess({ status: "WITHDRAWN", accessLevel: "FULL" }, manage)).toEqual({ canMark: false, canReinstate: false });
    expect(transferAccess({ status: "SUSPENDED", accessLevel: "FULL" }, manage)).toEqual({ canMark: false, canReinstate: false });
  });
  it("shows nothing to anybody else", () => {
    expect(transferAccess({ status: "ACTIVE", accessLevel: "FULL" }, new Set())).toEqual({ canMark: false, canReinstate: false });
    expect(transferAccess({ status: "ACTIVE", accessLevel: "BASIC" }, manage)).toEqual({ canMark: false, canReinstate: false });
    expect(transferAccess({ accessLevel: "FULL" }, manage)).toEqual({ canMark: false, canReinstate: false });
  });
  it("counts a withdrawn or transferred student as having left", () => {
    expect(hasLeft("WITHDRAWN")).toBe(true);
    expect(hasLeft("TRANSFERRED")).toBe(true);
    expect(hasLeft("ACTIVE")).toBe(false);
  });
});

describe("the API's refusals", () => {
  const problem = (status: number, code: string) => new ApiRequestError(status, { type: "x", title: "t", status, code } as never);
  it("maps the codes the screens continue from", () => {
    expect(idCardProblemKind(problem(403, "idcard.feature_disabled"))).toBe("featureOff");
    expect(isFeatureOff(problem(403, "idcard.feature_disabled"))).toBe(true);
    expect(idCardProblemKind(problem(409, "idcard.card_exists"))).toBe("cardExists");
    expect(idCardProblemKind(problem(409, "student_number.generation_changed"))).toBe("generationChanged");
    expect(idCardProblemKind(problem(409, "idcard.person_not_active"))).toBe("notActive");
    expect(idCardProblemKind(problem(403, "other"))).toBe("denied");
    expect(idCardProblemKind(problem(404, "other"))).toBe("notFound");
    expect(idCardProblemKind(problem(429, "other"))).toBe("rateLimited");
    expect(idCardProblemKind(new Error("x"))).toBe("other");
  });
});
