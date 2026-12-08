import { describe, expect, it } from "vitest";
import { ApiRequestError } from "@/lib/api-error";
import { resolveDeepLink } from "@/lib/notifications/deep-link";
import { navItems, schoolAccess } from "@/lib/school/access";
import type { DocumentCapabilities, SchoolDocument } from "./queries";
import { createKeyTracker, documentActions, familyFailure, outcomeCounts, parseOffset, staffViews } from "./view";

const caps = (patch: Partial<DocumentCapabilities> = {}): DocumentCapabilities => ({
  enabled: true,
  canIssue: true,
  canSign: true,
  canRead: true,
  readyToIssue: true,
  languages: ["en"],
  ...patch,
});
const doc = (patch: Partial<SchoolDocument> = {}): SchoolDocument => ({
  id: "d1",
  documentType: "TRANSCRIPT",
  status: "PENDING_SIGNATURE",
  studentId: "s1",
  language: "en",
  preparedAt: "2026-12-01T08:00:00Z",
  preparedByMe: false,
  ...patch,
});
const on = (actions: object) => Object.entries(actions).filter(([, value]) => value).map(([key]) => key).sort();

describe("documentActions", () => {
  it("lets a second person sign, never the preparer", () => {
    expect(on(documentActions(doc(), caps()))).toEqual(["cancel", "preview", "sign"]);
    expect(on(documentActions(doc({ preparedByMe: true }), caps()))).toEqual(["cancel", "preview", "waitsForAnother"]);
  });

  it("follows the status of an issued, replaced and revoked document", () => {
    expect(on(documentActions(doc({ status: "ISSUED", mediaId: "m1" }), caps()))).toEqual(["open", "preview", "printData", "replace", "revoke"]);
    expect(on(documentActions(doc({ status: "SUPERSEDED" }), caps()))).toEqual(["revoke"]);
    expect(on(documentActions(doc({ status: "REVOKED" }), caps()))).toEqual([]);
  });

  it("offers a reader only the download", () => {
    expect(on(documentActions(doc({ status: "ISSUED", mediaId: "m1" }), caps({ canIssue: false, canSign: false })))).toEqual(["open"]);
    expect(on(documentActions(doc(), caps({ canIssue: false, canSign: false })))).toEqual([]);
  });

  it("issues a report card again only with its class and period, and nothing while the server is not ready", () => {
    const card = doc({ documentType: "REPORT_CARD", status: "ISSUED", mediaId: "m1", classId: "c1", academicPeriodId: "p1" });
    expect(documentActions(card, caps()).reissue).toBe(true);
    expect(documentActions(card, caps({ readyToIssue: false })).reissue).toBe(false);
    expect(documentActions(doc(), caps({ readyToIssue: false })).sign).toBe(false);
  });
});

describe("small rules", () => {
  it("shows the issue and request sections to issuers only", () => {
    expect(staffViews(caps())).toEqual(["registry", "issue", "requests"]);
    expect(staffViews(caps({ canIssue: false }))).toEqual(["registry"]);
  });

  it("counts a class run by outcome", () => {
    expect(outcomeCounts([{ outcome: "ALREADY_ISSUED" }, { outcome: "ISSUED" }, { outcome: "ISSUED" }])).toEqual([
      { outcome: "ISSUED", count: 2 },
      { outcome: "ALREADY_ISSUED", count: 1 },
    ]);
  });

  it("reads a page shift", () => {
    expect(parseOffset("")).toBe(0);
    expect(parseOffset("-2,5")).toBe(-2.5);
    expect(parseOffset("31")).toBeNull();
    expect(parseOffset("1e1")).toBeNull();
  });

  it("tells a feature switched off from access that ended", () => {
    const problem = { type: "x", title: "x", status: 403, code: "reportcards.feature_disabled" };
    expect(familyFailure(new ApiRequestError(403, problem as never))).toBe("off");
    expect(familyFailure(new ApiRequestError(404))).toBe("gone");
    expect(familyFailure(new ApiRequestError(500))).toBe("error");
  });

  it("keeps the Idempotency-Key of a retried request and renews it for a changed or a new one", () => {
    let n = 0;
    const keys = createKeyTracker(() => `k${++n}`);
    expect(keys.keyFor({ a: 1 })).toBe("k1");
    expect(keys.keyFor({ a: 1 })).toBe("k1");
    expect(keys.keyFor({ a: 2 })).toBe("k2");
    keys.done();
    expect(keys.keyFor({ a: 2 })).toBe("k3");
  });
});

describe("where it is reached from", () => {
  it("opens the notification path with the school of the notification", () => {
    const schoolId = "0198b3a2-7c1e-7b34-9f4d-2a6c8e1d5f01";
    expect(resolveDeepLink({ path: "/documents" }, { schoolId })).toBe(`/documents/${schoolId}`);
    expect(resolveDeepLink({ path: "/documents" })).toBe("/documents");
  });

  it("puts the menu item only where the API says report cards are on, for those who may read the registry", () => {
    const access = (permissions: string[]) => schoolAccess({ scopes: [{ scope: { type: "SCHOOL" }, schoolSlug: "s", permissions }] }, "s");
    const admin = access(["school.reportcards.issue"]);
    expect(navItems(admin, { reportCardsEnabled: true })).toContain("reportCards");
    expect(navItems(admin)).not.toContain("reportCards");
    expect(navItems(access(["school.read"]), { reportCardsEnabled: true })).not.toContain("reportCards");
  });
});
