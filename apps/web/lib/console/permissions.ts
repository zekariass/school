/** Permission codes (kept in step with the API's `Permissions`), and which console section each opens. */
export const P = {
  organizationsManage: "platform.organizations.manage",
  schoolsManage: "platform.schools.manage",
  subscriptionsManage: "platform.subscriptions.manage",
  featuresManage: "platform.features.manage",
  settingsManage: "platform.settings.manage",
  rolesManage: "platform.roles.manage",
  schoolRead: "school.read",
  schoolManage: "school.manage",
  schoolSettingsManage: "school.settings.manage",
  auditRead: "audit.read",
  moderationManage: "platform.moderation.manage",
  safeguardingRead: "school.safeguarding.read",
  // M13d (Safeguarding_Rules S7): all held at PLATFORM scope.
  usersSearch: "platform.users.search",
  usersLock: "platform.users.lock",
  // U-51: platform administrators reset another account's second factor
  usersMfaReset: "platform.users.mfa_reset",
  supportView: "platform.support.view",
  healthRead: "platform.health.read",
  // M14a (D44): the release-gate analytics, held at PLATFORM scope.
  analyticsRead: "platform.analytics.read",
  // M25 (T4): the review of tutor verification requests and listings, held at PLATFORM scope.
  tutorsReview: "platform.tutors.review",
  // D51/D58 (T0): what a country asks of a tutor (mandatory, required before teaching children, the order), held at PLATFORM scope.
  tutorRequirementsManage: "platform.tutor_requirements.manage",
  // M21a (T6): retention policies, legal holds and data-subject requests, held at PLATFORM scope.
  dataGovernanceManage: "platform.data_governance.manage",
  // M42 (T1): the platform-curated question banks that schools with online exams browse and copy, held at PLATFORM scope.
  questionBankManage: "platform.questionbank.manage",
  // M16b (T1): the curriculum editor (education systems, versions, content, the CSV import), held at PLATFORM scope.
  curriculumManage: "platform.curriculum.manage",
  // M27 (T4): the plans, prices and invoices of the platform's own billing (the tutor listing), held at PLATFORM scope.
  billingManage: "platform.billing.manage",
  // SMS delivery of sign-in codes: providers, per-country routing, limits and budgets, alerts, the delivery summary; held at PLATFORM scope.
  smsRead: "platform.sms.read",
  smsManage: "platform.sms.manage",
  // M46 (Tutor_Marketplace 11): operations read and cancel lessons and decide disputes; finance approves and records refunds. Both at PLATFORM scope.
  tutoringManage: "platform.tutoring.manage",
  tutoringFinance: "platform.tutoring.finance",
  // D46: paying schools out of the money families paid in the app (balances, accounts, payouts), held at PLATFORM scope.
  schoolPayoutsManage: "platform.school_payouts.manage",
  // U-34: the platform reports that run in the background (today the payment reconciliation report), held at PLATFORM scope.
  paymentsRead: "platform.payments.read",
  // M29: reconciling payments with the providers (discrepancies, runs, marking a payment reversed), held at PLATFORM scope.
  paymentsReconcile: "platform.payments.reconcile",
} as const;

export type SectionId =
  | "schools"
  | "organizations"
  | "featureFlags"
  | "settings"
  | "curriculum"
  | "questionBanks"
  | "audit"
  | "moderation"
  | "safeguarding"
  | "users"
  | "tutors"
  | "tutorRequirements"
  | "dataGovernance"
  | "support"
  | "health"
  | "releaseGates"
  | "billing"
  | "sms"
  | "tutoringBookings"
  | "tutoringGroupDisputes"
  | "tutoringRefunds"
  | "marketplace"
  | "schoolPayouts"
  | "downloads"
  | "reconciliation";

/** The navigation groups, in the order they are shown. A group without a visible section is not shown. */
export const NAV_GROUPS = ["configuration", "safety", "operations", "billing"] as const;
export type NavGroupId = (typeof NAV_GROUPS)[number];

export interface Section {
  id: SectionId;
  href: string;
  /** The navigation group the section is listed under. */
  group: NavGroupId;
  /** Any one of these opens the section. */
  anyOf: readonly string[];
}

export const SECTIONS: readonly Section[] = [
  { id: "schools", group: "configuration", href: "/platform/schools", anyOf: [P.schoolRead] },
  { id: "organizations", group: "configuration", href: "/platform/organizations", anyOf: [P.organizationsManage] },
  { id: "featureFlags", group: "configuration", href: "/platform/feature-flags", anyOf: [P.featuresManage] },
  { id: "settings", group: "configuration", href: "/platform/settings", anyOf: [P.settingsManage, P.schoolSettingsManage] },
  // The curriculum editor: education systems, their versions and content, and the CSV import (platform administrators).
  { id: "curriculum", group: "configuration", href: "/platform/curriculum", anyOf: [P.curriculumManage] },
  // The platform's question banks (M42): written here, browsed and copied by schools with online exams (platform administrators).
  { id: "questionBanks", group: "configuration", href: "/platform/question-banks", anyOf: [P.questionBankManage] },
  { id: "audit", group: "operations", href: "/platform/audit-log", anyOf: [P.auditRead] },
  // The platform moderation queue: platform moderators (the API keeps the school queues apart).
  { id: "moderation", group: "safety", href: "/platform/moderation", anyOf: [P.moderationManage] },
  // Platform safeguarding leads only: administrators do not hold this permission and are not told the area exists.
  { id: "safeguarding", group: "safety", href: "/platform/safeguarding", anyOf: [P.safeguardingRead] },
  // Account search and locks (platform administrators and moderators, support agents search only).
  { id: "users", group: "safety", href: "/platform/users", anyOf: [P.usersSearch] },
  // Verification requests and listings of tutors (platform administrators and platform moderators).
  { id: "tutors", group: "safety", href: "/platform/tutors", anyOf: [P.tutorsReview] },
  // The verification requirements of each country (mandatory, required for minors, order): platform administrators only.
  { id: "tutorRequirements", group: "safety", href: "/platform/tutor-requirements", anyOf: [P.tutorRequirementsManage] },
  // Retention policies, legal holds and data-subject requests (export and erasure): platform administrators.
  { id: "dataGovernance", group: "safety", href: "/platform/data-governance", anyOf: [P.dataGovernanceManage] },
  // The support view (agents and administrators) and, with `audit.read`, the oversight list of every support view.
  { id: "support", group: "operations", href: "/platform/support", anyOf: [P.supportView, P.auditRead] },
  { id: "health", group: "operations", href: "/platform/health", anyOf: [P.healthRead] },
  // How sign-in codes reach people: providers per country, limits and budgets, alerts, the delivery summary (platform administrators).
  { id: "sms", group: "operations", href: "/platform/sms", anyOf: [P.smsRead, P.smsManage] },
  // The weekly release-gate figures (spec section 133): school-level aggregates, no personal data.
  { id: "releaseGates", group: "operations", href: "/platform/release-gates", anyOf: [P.analyticsRead] },
  // The tutor listing's plan, its prices per country, its numeric settings and the platform's invoices (platform administrators).
  { id: "billing", group: "billing", href: "/platform/billing", anyOf: [P.billingManage] },
  // Individual online lessons: the bookings (operations and finance read them; the API gates each action again).
  { id: "tutoringBookings", group: "operations", href: "/platform/tutoring/bookings", anyOf: [P.tutoringManage, P.tutoringFinance] },
  // Group classes (M47) have no entry of their own: Marketplace > Classes lists the weekly times and links to the page of every time and
  // enrolment (`/platform/tutoring/groups/...`), where operations and finance read them and operations cancel (the API checks again).
  // M47c: families' disputes of held group sessions (operations decide them; the family's words are read one dispute at a time).
  { id: "tutoringGroupDisputes", group: "operations", href: "/platform/tutoring/group-disputes", anyOf: [P.tutoringManage] },
  // The refund queue of those lessons: finance only (approve, then record the return made outside the system).
  { id: "tutoringRefunds", group: "billing", href: "/platform/tutoring/refunds", anyOf: [P.tutoringFinance] },
  // M49: the tutor marketplace's settings, listing runs, payouts, group classes and home requests, and the finance report
  // (operations and finance; each page asks for its own permission and the API checks every call again).
  { id: "marketplace", group: "billing", href: "/platform/marketplace", anyOf: [P.tutoringManage, P.tutoringFinance] },
  // D46: what the platform owes each school, the schools' payout accounts to check and the payout queue (platform finance).
  { id: "schoolPayouts", group: "billing", href: "/platform/school-payouts", anyOf: [P.schoolPayoutsManage] },
  // U-34: the platform reports prepared in the background and their files (what may be asked is the API's list for the person).
  { id: "downloads", group: "operations", href: "/platform/downloads", anyOf: [P.paymentsRead] },
  // M29: the discrepancies between our payments and the providers' own answers, the runs, and marking a payment reversed (platform finance).
  { id: "reconciliation", group: "billing", href: "/platform/reconciliation", anyOf: [P.paymentsReconcile] },
];

/** The sections a user with these permissions (held at any scope) sees. The API still checks every call. */
export function visibleSections(permissions: ReadonlySet<string>): Section[] {
  return SECTIONS.filter((s) => s.anyOf.some((p) => permissions.has(p)));
}

export interface NavGroup {
  id: NavGroupId;
  sections: Section[];
}

/** The visible sections under their group headings (empty groups left out); the order within a group is that of `SECTIONS`. */
export function visibleGroups(permissions: ReadonlySet<string>): NavGroup[] {
  const visible = visibleSections(permissions);
  return NAV_GROUPS.map((id) => ({ id, sections: visible.filter((s) => s.group === id) })).filter(
    (group) => group.sections.length > 0,
  );
}
