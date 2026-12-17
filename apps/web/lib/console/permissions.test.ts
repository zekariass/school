import { describe, expect, it } from "vitest";
import { P, visibleGroups, visibleSections } from "./permissions";

const ids = (permissions: string[]) => visibleSections(new Set(permissions)).map((s) => s.id);

describe("visibleSections", () => {
  it("shows nothing without permissions", () => {
    expect(ids([])).toEqual([]);
  });

  it("maps permissions to sections", () => {
    expect(ids([P.schoolRead])).toEqual(["schools"]);
    expect(ids([P.schoolRead, P.organizationsManage, P.auditRead])).toEqual(["schools", "organizations", "audit", "support"]);
    expect(ids([P.featuresManage])).toEqual(["featureFlags"]);
  });

  it("opens settings for platform or school settings management", () => {
    expect(ids([P.settingsManage])).toEqual(["settings"]);
    expect(ids([P.schoolSettingsManage])).toEqual(["settings"]);
  });

  it("shows the audit log only with audit.read, and the safety sections only with their own permissions", () => {
    expect(ids([P.moderationManage])).toEqual(["moderation"]);
    expect(ids([P.safeguardingRead])).toEqual(["safeguarding"]);
    expect(ids([P.auditRead])).toEqual(["audit", "support"]);
    // Managing schools or plans does not open the audit log, and locking alone does not open the search.
    expect(ids([P.usersLock, P.schoolsManage, P.subscriptionsManage])).toEqual([]);
  });

  it("opens the M13d sections with their own permissions", () => {
    expect(ids([P.usersSearch])).toEqual(["users"]);
    expect(ids([P.supportView])).toEqual(["support"]);
    // The oversight list of support views needs only audit.read: the support section opens next to the audit log.
    expect(ids([P.auditRead])).toEqual(["audit", "support"]);
    expect(ids([P.healthRead])).toEqual(["health"]);
    expect(ids([P.supportView, P.auditRead])).toEqual(["audit", "support"]);
  });

  it("opens the release-gate analytics with platform.analytics.read only", () => {
    expect(ids([P.analyticsRead])).toEqual(["releaseGates"]);
    expect(ids([P.healthRead, P.auditRead])).not.toContain("releaseGates");
    expect(P.analyticsRead).toBe("platform.analytics.read");
  });

  it("opens the tutor review with platform.tutors.review only", () => {
    expect(ids([P.tutorsReview])).toEqual(["tutors"]);
    expect(ids([P.usersSearch, P.moderationManage])).not.toContain("tutors");
    expect(P.tutorsReview).toBe("platform.tutors.review");
  });

  it("opens the tutor requirements with platform.tutor_requirements.manage only, not with the tutor review", () => {
    expect(ids([P.tutorRequirementsManage])).toEqual(["tutorRequirements"]);
    expect(ids([P.tutorsReview])).toEqual(["tutors"]);
    expect(P.tutorRequirementsManage).toBe("platform.tutor_requirements.manage");
  });

  it("opens data governance with platform.data_governance.manage only", () => {
    expect(ids([P.dataGovernanceManage])).toEqual(["dataGovernance"]);
    expect(ids([P.auditRead, P.settingsManage, P.usersLock])).not.toContain("dataGovernance");
    expect(P.dataGovernanceManage).toBe("platform.data_governance.manage");
  });

  it("opens the curriculum editor with platform.curriculum.manage only", () => {
    expect(ids([P.curriculumManage])).toEqual(["curriculum"]);
    expect(ids([P.settingsManage, P.featuresManage, P.tutorsReview])).not.toContain("curriculum");
    expect(P.curriculumManage).toBe("platform.curriculum.manage");
  });

  it("opens the platform question banks with platform.questionbank.manage only", () => {
    expect(ids([P.questionBankManage])).toEqual(["questionBanks"]);
    expect(ids([P.settingsManage, P.featuresManage, P.curriculumManage])).not.toContain("questionBanks");
    expect(P.questionBankManage).toBe("platform.questionbank.manage");
  });

  it("opens tutor billing with platform.billing.manage only, under its own group", () => {
    expect(ids([P.billingManage])).toEqual(["billing"]);
    // Settings, audit and review permissions do not open the plans, prices and invoices.
    expect(ids([P.settingsManage, P.auditRead, P.tutorsReview, P.subscriptionsManage])).not.toContain("billing");
    expect(P.billingManage).toBe("platform.billing.manage");
    expect(visibleGroups(new Set([P.billingManage])).map((g) => [g.id, g.sections.map((s) => s.id)])).toEqual([["billing", ["billing"]]]);
  });

  it("groups the visible sections and leaves out empty groups", () => {
    const groups = (permissions: string[]) => visibleGroups(new Set(permissions)).map((g) => [g.id, g.sections.map((s) => s.id)]);
    expect(groups([])).toEqual([]);
    expect(groups([P.auditRead])).toEqual([["operations", ["audit", "support"]]]);
    expect(groups([P.usersSearch])).toEqual([["safety", ["users"]]]);
    expect(groups(Object.values(P))).toEqual([
      ["configuration", ["schools", "organizations", "featureFlags", "settings", "curriculum", "questionBanks"]],
      ["safety", ["moderation", "safeguarding", "users", "tutors", "tutorRequirements", "dataGovernance"]],
      ["operations", ["audit", "support", "health", "sms", "releaseGates", "tutoringBookings", "tutoringGroupDisputes", "downloads"]],
      ["billing", ["billing", "tutoringRefunds", "marketplace", "schoolPayouts", "reconciliation"]],
    ]);
  });

  it("keeps the section order", () => {
    expect(ids(Object.values(P))).toEqual([
      "schools",
      "organizations",
      "featureFlags",
      "settings",
      "curriculum",
      "questionBanks",
      "audit",
      "moderation",
      "safeguarding",
      "users",
      "tutors",
      "tutorRequirements",
      "dataGovernance",
      "support",
      "health",
      "sms",
      "releaseGates",
      "billing",
      "tutoringBookings",
      "tutoringGroupDisputes",
      "tutoringRefunds",
      "marketplace",
      "schoolPayouts",
      "downloads",
      "reconciliation",
    ]);
  });

  it("opens the reconciliation with platform.payments.reconcile only (M29)", () => {
    expect(ids([P.paymentsReconcile])).toEqual(["reconciliation"]);
    expect(ids([P.schoolPayoutsManage, P.billingManage, P.tutoringFinance, P.settingsManage])).not.toContain("reconciliation");
    expect(P.paymentsReconcile).toBe("platform.payments.reconcile");
  });

  it("opens school payouts with platform.school_payouts.manage only (D46)", () => {
    expect(ids([P.schoolPayoutsManage])).toEqual(["schoolPayouts"]);
    expect(ids([P.tutoringFinance, P.billingManage, P.settingsManage])).not.toContain("schoolPayouts");
    expect(P.schoolPayoutsManage).toBe("platform.school_payouts.manage");
  });

  it("opens the group dispute queue with operations' permission only (M47c)", () => {
    expect(ids([P.tutoringManage])).toContain("tutoringGroupDisputes");
    expect(ids([P.tutoringFinance])).not.toContain("tutoringGroupDisputes");
  });

  it("opens the lesson bookings with either tutoring permission and the refund queue with finance only (M46)", () => {
    expect(ids([P.tutoringManage])).toEqual(["tutoringBookings", "tutoringGroupDisputes", "marketplace"]);
    expect(ids([P.tutoringFinance])).toEqual(["tutoringBookings", "tutoringRefunds", "marketplace"]);
    expect(ids([P.billingManage, P.auditRead, P.tutorsReview])).not.toContain("tutoringBookings");
    expect(P.tutoringManage).toBe("platform.tutoring.manage");
    expect(P.tutoringFinance).toBe("platform.tutoring.finance");
  });

  it("opens the marketplace with either tutoring permission, and nothing else does (M49)", () => {
    expect(ids([P.tutoringManage])).toContain("marketplace");
    expect(ids([P.tutoringFinance])).toContain("marketplace");
    expect(ids([P.billingManage, P.settingsManage, P.auditRead, P.tutorsReview])).not.toContain("marketplace");
  });

  it("opens SMS delivery with platform.sms.read or platform.sms.manage only", () => {
    expect(ids([P.smsRead])).toEqual(["sms"]);
    expect(ids([P.smsManage])).toEqual(["sms"]);
    expect(ids([P.healthRead, P.settingsManage, P.auditRead])).not.toContain("sms");
    expect(P.smsRead).toBe("platform.sms.read");
    expect(P.smsManage).toBe("platform.sms.manage");
  });
});
