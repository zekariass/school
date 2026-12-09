import { describe, expect, it } from "vitest";
import { ApiRequestError } from "@/lib/api-error";
import type { DataRequest, PlatformDataRequest, RetentionCategory, RetentionPolicy } from "./types";
import {
  canCancel,
  canDownload,
  canRemovePolicy,
  decisionBody,
  exportFileName,
  filingChoices,
  groupPolicies,
  holdBody,
  holdIsActive,
  isReauthRequired,
  isRequestsDisabled,
  needsReason,
  notYetModules,
  parseDays,
  platformActions,
  policyBody,
  reauthHref,
  schoolCanDecide,
  shortId,
  statusTone,
  subjectOf,
  validateHold,
  validatePolicy,
  type PolicyInput,
} from "./view";

const problem = (status: number, code: string) =>
  new ApiRequestError(status, { type: "about:blank", title: "x", status, code } as ApiRequestError["problem"]);

const ME = "11111111-1111-4111-8111-111111111111";
const CHILD = "22222222-2222-4222-8222-222222222222";
const SCHOOL = "33333333-3333-4333-8333-333333333333";

describe("errors", () => {
  it("recognises the identity check and the switch that is off by the API's own code", () => {
    expect(isReauthRequired(problem(403, "governance.reauthentication_required"))).toBe(true);
    expect(isReauthRequired(problem(403, "governance.managed_account"))).toBe(false);
    expect(isRequestsDisabled(problem(409, "governance.requests_disabled"))).toBe(true);
    expect(isRequestsDisabled(problem(409, "governance.request_already_open"))).toBe(false);
    expect(isRequestsDisabled(new Error("x"))).toBe(false);
    expect(isRequestsDisabled(undefined)).toBe(false);
  });

  it("sends 'sign in again' to the sign-in page of this app, back to the account page", () => {
    expect(reauthHref("en")).toBe("/en/sign-in?next=%2Fen%2Faccount");
    expect(reauthHref("am")).toBe("/am/sign-in?next=%2Fam%2Faccount");
  });
});

describe("whom a person may file for", () => {
  const child = (id: string, name: string, canGiveConsent: boolean) => ({ studentId: id, displayName: name, permissions: { canGiveConsent } });

  it("offers the person and each child whose link allows consent decisions", () => {
    const choices = filingChoices({ accountType: "STANDARD" }, [child(CHILD, "Sam", true), child(SCHOOL, "Alex", false)]);
    expect(choices).toEqual([{ kind: "SELF" }, { kind: "CHILD", subjectUserId: CHILD, name: "Sam" }]);
  });

  it("offers a school-managed account nothing for itself", () => {
    expect(filingChoices({ accountType: "MANAGED" }, [])).toEqual([]);
    expect(filingChoices({ accountType: "MANAGED" }, [child(CHILD, "Sam", true)])).toHaveLength(1);
  });

  it("says whose data a listed request is about", () => {
    const children = [{ studentId: CHILD, displayName: "Sam" }];
    expect(subjectOf({ subjectUserId: ME, actingAs: "SELF" }, { id: ME }, children)).toEqual({ kind: "SELF" });
    expect(subjectOf({ subjectUserId: CHILD, actingAs: "GUARDIAN" }, { id: ME }, children)).toEqual({ kind: "CHILD", name: "Sam" });
    expect(subjectOf({ subjectUserId: SCHOOL, actingAs: "GUARDIAN" }, { id: ME }, children)).toEqual({ kind: "CHILD", name: undefined });
  });
});

describe("what the person may do with a request", () => {
  const request = (over: Partial<DataRequest>): DataRequest => ({
    actingAs: "SELF",
    createdAt: "2026-12-01T10:00:00Z",
    id: ME,
    notYetSupported: [],
    status: "READY",
    subjectUserId: ME,
    type: "EXPORT",
    ...over,
  });
  const now = new Date("2026-12-02T10:00:00Z");

  it("cancels only while it is in review or ready", () => {
    expect(canCancel({ status: "IN_REVIEW" })).toBe(true);
    expect(canCancel({ status: "READY" })).toBe(true);
    for (const status of ["IN_PROGRESS", "COMPLETED", "REFUSED", "CANCELLED", "EXPIRED"] as const) expect(canCancel({ status })).toBe(false);
  });

  it("downloads a ready export with downloads left and time left", () => {
    expect(canDownload(request({ downloadsLeft: 5, expiresAt: "2026-12-08T10:00:00Z" }), now)).toBe(true);
    expect(canDownload(request({}), now)).toBe(true);
    expect(canDownload(request({ downloadsLeft: 0 }), now)).toBe(false);
    expect(canDownload(request({ expiresAt: "2026-12-02T09:59:59Z" }), now)).toBe(false);
    expect(canDownload(request({ status: "IN_REVIEW" }), now)).toBe(false);
    expect(canDownload(request({ type: "ERASURE" }), now)).toBe(false);
  });

  it("names the saved file by the request's id only", () => {
    expect(exportFileName(ME)).toBe(`data-export-${ME}.json`);
  });

  it("lists the modules that cannot export or erase yet once, sorted", () => {
    expect(notYetModules([{ notYetSupported: ["feed", "attendance"] }, { notYetSupported: ["feed"] }])).toEqual(["attendance", "feed"]);
    expect(notYetModules([])).toEqual([]);
  });

  it("colours a status by its meaning", () => {
    expect(statusTone("READY")).toBe("good");
    expect(statusTone("REFUSED")).toBe("bad");
    expect(statusTone("IN_REVIEW")).toBe("neutral");
  });
});

describe("legal holds", () => {
  it("needs a valid target, a reason and a note within the limit", () => {
    expect(validateHold({ targetType: "USER", targetId: "", reasonCode: "", note: "" })).toEqual({ targetId: "required", reasonCode: "required" });
    expect(validateHold({ targetType: "USER", targetId: "not-an-id", reasonCode: "OTHER", note: "" })).toEqual({ targetId: "invalid" });
    expect(validateHold({ targetType: "SCHOOL", targetId: SCHOOL, reasonCode: "LITIGATION", note: "x".repeat(500) })).toEqual({});
    expect(validateHold({ targetType: "SCHOOL", targetId: SCHOOL, reasonCode: "LITIGATION", note: "x".repeat(501) })).toEqual({ note: "tooLong" });
  });

  it("builds the body with a trimmed note only when one was written", () => {
    expect(holdBody({ targetType: "USER", targetId: ` ${CHILD} `, reasonCode: "INVESTIGATION", note: "  " })).toEqual({
      targetType: "USER",
      targetId: CHILD,
      reasonCode: "INVESTIGATION",
    });
    expect(holdBody({ targetType: "USER", targetId: CHILD, reasonCode: "OTHER", note: " case 12 " }).note).toBe("case 12");
  });

  it("knows a hold in force from a lifted one", () => {
    expect(holdIsActive({})).toBe(true);
    expect(holdIsActive({ releasedAt: "2026-12-02T10:00:00Z" })).toBe(false);
  });
});

describe("decisions", () => {
  const approval = (over: Partial<PlatformDataRequest["approvals"][number]>) => ({ decision: "PENDING" as const, ...over });
  const platform = (status: PlatformDataRequest["status"], approvals: PlatformDataRequest["approvals"] = []) => ({ status, approvals });

  it("lets a school decide only a request that waits for it", () => {
    expect(schoolCanDecide({ decision: "PENDING", status: "IN_REVIEW" })).toBe(true);
    expect(schoolCanDecide({ decision: "APPROVED", status: "IN_REVIEW" })).toBe(false);
    expect(schoolCanDecide({ decision: "PENDING", status: "REFUSED" })).toBe(false);
  });

  it("offers the platform approve only for its own pending approval, refuse while open, resume only when held", () => {
    expect(platformActions(platform("AWAITING_APPROVAL", [approval({})]))).toEqual({ approve: true, refuse: true, resume: false });
    expect(platformActions(platform("AWAITING_APPROVAL", [approval({ schoolId: SCHOOL })]))).toEqual({ approve: false, refuse: true, resume: false });
    expect(platformActions(platform("HELD"))).toEqual({ approve: false, refuse: true, resume: true });
    expect(platformActions(platform("COMPLETED"))).toEqual({ approve: false, refuse: false, resume: false });
    expect(platformActions(platform("REFUSED"))).toEqual({ approve: false, refuse: false, resume: false });
  });

  it("asks for a reason on a refusal only", () => {
    expect(needsReason("REFUSE")).toBe(true);
    expect(needsReason("APPROVE")).toBe(false);
    expect(decisionBody("REFUSE", "OTHER")).toEqual({ decision: "REFUSE", reasonCode: "OTHER" });
    expect(decisionBody("APPROVE", "OTHER")).toEqual({ decision: "APPROVE" });
    expect(decisionBody("RESUME")).toEqual({ decision: "RESUME" });
  });
});

describe("retention policies", () => {
  const input = (over: Partial<PolicyInput>): PolicyInput => ({
    scopeType: "PLATFORM",
    category: "NOTIFICATIONS",
    days: "365",
    countryCode: "",
    schoolId: "",
    legallyReviewed: false,
    ...over,
  });
  const categories: RetentionCategory[] = [
    { code: "NOTIFICATIONS", module: "notifications", action: "DELETE" },
    { code: "GUARDIAN_INVITATIONS", module: "guardians", action: "ANONYMIZE" },
  ];

  it("reads the period as 1 to 36,500 whole days", () => {
    expect(parseDays("365")).toBe(365);
    expect(parseDays(" 1 ")).toBe(1);
    expect(parseDays("36500")).toBe(36500);
    for (const bad of ["0", "36501", "-5", "1.5", "abc", "", "1e3"]) expect(parseDays(bad)).toBeNull();
  });

  it("validates the field of the chosen scope only", () => {
    expect(validatePolicy(input({}))).toEqual({});
    expect(validatePolicy(input({ category: "", days: "" }))).toEqual({ category: "required", days: "required" });
    expect(validatePolicy(input({ days: "0" }))).toEqual({ days: "invalid" });
    expect(validatePolicy(input({ scopeType: "COUNTRY" }))).toEqual({ countryCode: "required" });
    expect(validatePolicy(input({ scopeType: "COUNTRY", countryCode: "xx1" }))).toEqual({ countryCode: "invalid" });
    expect(validatePolicy(input({ scopeType: "COUNTRY", countryCode: "KE" }))).toEqual({});
    expect(validatePolicy(input({ scopeType: "SCHOOL" }))).toEqual({ schoolId: "required" });
    expect(validatePolicy(input({ scopeType: "SCHOOL", schoolId: "nope" }))).toEqual({ schoolId: "invalid" });
    expect(validatePolicy(input({ scopeType: "SCHOOL", schoolId: SCHOOL }))).toEqual({});
  });

  it("sends the action of the category and the scope's own field only", () => {
    expect(policyBody(input({ scopeType: "SCHOOL", schoolId: SCHOOL, countryCode: "KE", category: "GUARDIAN_INVITATIONS", days: "90" }), categories)).toEqual({
      scopeType: "SCHOOL",
      category: "GUARDIAN_INVITATIONS",
      action: "ANONYMIZE",
      retentionDays: 90,
      legallyReviewed: false,
      schoolId: SCHOOL,
    });
    expect(policyBody(input({ scopeType: "COUNTRY", countryCode: "KE" }), categories)).toMatchObject({ countryCode: "KE", action: "DELETE" });
    expect(policyBody(input({}), categories)).not.toHaveProperty("countryCode");
  });

  it("groups the policies by category and keeps a category without any policy", () => {
    const policy = (over: Partial<RetentionPolicy>): RetentionPolicy => ({
      action: "DELETE",
      category: "NOTIFICATIONS",
      id: "p",
      legallyReviewed: false,
      retentionDays: 365,
      scopeType: "PLATFORM",
      updatedAt: "2026-12-01T00:00:00Z",
      ...over,
    });
    const groups = groupPolicies(categories, [policy({ id: "a" }), policy({ id: "b", scopeType: "COUNTRY", countryCode: "KE" }), policy({ id: "c", scopeType: "SCHOOL", schoolId: SCHOOL })]);
    expect(groups.map((g) => g.category)).toEqual(["GUARDIAN_INVITATIONS", "NOTIFICATIONS"]);
    const notifications = groups[1]!;
    expect(notifications.platform?.id).toBe("a");
    expect(notifications.countries.map((p) => p.id)).toEqual(["b"]);
    expect(notifications.schools.map((p) => p.id)).toEqual(["c"]);
    expect(groups[0]!.platform).toBeUndefined();
  });

  it("removes only a country or school override, never the platform's policy", () => {
    expect(canRemovePolicy({ scopeType: "PLATFORM" })).toBe(false);
    expect(canRemovePolicy({ scopeType: "COUNTRY" })).toBe(true);
    expect(canRemovePolicy({ scopeType: "SCHOOL" })).toBe(true);
  });

  it("shows the end of an id: the start of a UUIDv7 is the time, the same for everything made in one minute", () => {
    expect(shortId("01a25883-19b9-7851-b2d5-1ead2efe14f5")).toBe("2efe14f5");
    expect(shortId(SCHOOL)).toBe("33333333");
  });
});
