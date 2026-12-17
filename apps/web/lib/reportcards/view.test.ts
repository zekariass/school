import { describe, expect, it } from "vitest";
import { ApiRequestError } from "@/lib/api-error";
import { resolveDeepLink } from "@/lib/notifications/deep-link";
import { navItems, schoolAccess } from "@/lib/school/access";
import type { DocumentCapabilities } from "./queries";
import { createKeyTracker, familyFailure, outcomeCounts, parseOffset, staffViews } from "./view";

const caps = (patch: Partial<DocumentCapabilities> = {}): DocumentCapabilities => ({
  enabled: true,
  canIssue: true,
  canSign: true,
  canRead: true,
  readyToIssue: true,
  languages: ["en"],
  ...patch,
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
