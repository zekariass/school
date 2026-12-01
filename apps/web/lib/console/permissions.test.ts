import { describe, expect, it } from "vitest";
import { P, visibleGroups, visibleSections } from "./permissions";

const ids = (permissions: string[]) => visibleSections(new Set(permissions)).map((s) => s.id);

describe("visibleSections", () => {
  it("shows nothing without permissions", () => {
    expect(ids([])).toEqual([]);
  });

  it("maps permissions to sections", () => {
    expect(ids([P.schoolRead])).toEqual(["schools"]);
    expect(ids([P.schoolRead, P.organizationsManage, P.auditRead])).toEqual(["schools", "organizations", "audit"]);
    expect(ids([P.featuresManage])).toEqual(["featureFlags"]);
  });

  it("opens settings for platform or school settings management", () => {
    expect(ids([P.settingsManage])).toEqual(["settings"]);
    expect(ids([P.schoolSettingsManage])).toEqual(["settings"]);
  });

  it("shows the audit log only with audit.read, and the safety sections only with their own permissions", () => {
    expect(ids([P.moderationManage])).toEqual(["moderation"]);
    expect(ids([P.safeguardingRead])).toEqual(["safeguarding"]);
    expect(ids([P.auditRead])).toEqual(["audit"]);
    // Permissions of later sections open nothing yet, and managing schools does not open the audit log.
    expect(ids([P.usersLock, P.supportView, P.schoolsManage, P.subscriptionsManage])).toEqual([]);
  });

  it("groups the visible sections and leaves out empty groups", () => {
    const groups = (permissions: string[]) => visibleGroups(new Set(permissions)).map((g) => [g.id, g.sections.map((s) => s.id)]);
    expect(groups([])).toEqual([]);
    expect(groups([P.auditRead])).toEqual([["operations", ["audit"]]]);
    expect(groups(Object.values(P))).toEqual([
      ["configuration", ["schools", "organizations", "featureFlags", "settings"]],
      ["safety", ["moderation", "safeguarding"]],
      ["operations", ["audit"]],
    ]);
  });

  it("keeps the section order", () => {
    expect(ids(Object.values(P))).toEqual(["schools", "organizations", "featureFlags", "settings", "audit", "moderation", "safeguarding"]);
  });
});
