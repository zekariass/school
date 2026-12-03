/**
 * Pure rules of the data-governance screens (M21a, web): which buttons the API's own flags and statuses offer, how an
 * entry becomes a request body, and what an error means. The API stays the authority and decides again on every call.
 */
import { ApiRequestError } from "@/lib/api-error";
import { isUuid } from "@/lib/feed/ids";
import {
  LIMITS,
  type DataRequest,
  type HoldReason,
  type HoldTargetType,
  type LegalHold,
  type PlatformDataRequest,
  type PolicyAction,
  type PolicyScope,
  type ReasonCode,
  type RetainedReason,
  type RetentionCategory,
  type RetentionPolicy,
  type SchoolDataRequest,
  type StoredStatus,
} from "./types";

// --- errors ----------------------------------------------------------------------------------------------------------

const problemCode = (error: unknown): string | undefined => (error instanceof ApiRequestError ? error.problem?.code : undefined);

/** 403 `governance.reauthentication_required`: the sign-in behind the session is too old; the person signs in again. */
export function isReauthRequired(error: unknown): boolean {
  return problemCode(error) === "governance.reauthentication_required";
}

/** 409 `governance.requests_disabled`: the platform has not switched requests on yet. */
export function isRequestsDisabled(error: unknown): boolean {
  return problemCode(error) === "governance.requests_disabled";
}

/** Where "sign in again" goes: the sign-in page, which returns to the account page (a path of this app, never an address from outside). */
export function reauthHref(locale: string): string {
  return `/${locale}/sign-in?next=${encodeURIComponent(`/${locale}/account`)}`;
}

// --- the person's side -----------------------------------------------------------------------------------------------

export interface FilingChoice {
  /** Absent for the person themself (the API takes the caller as the subject). */
  subjectUserId?: string;
  kind: "SELF" | "CHILD";
  /** The child's display name (the person's own name is never needed). */
  name?: string;
}

interface ChildLike {
  studentId: string;
  displayName: string;
  permissions: { canGiveConsent: boolean };
}

/**
 * Whom the person may file for, from what the API returned: themself (unless a school manages their account: they cannot
 * file) and each child whose link allows consent decisions. The API checks the link again on every call.
 */
export function filingChoices(account: { accountType: "STANDARD" | "MANAGED" }, children: readonly ChildLike[]): FilingChoice[] {
  const choices: FilingChoice[] = [];
  if (account.accountType !== "MANAGED") choices.push({ kind: "SELF" });
  for (const child of children) {
    if (child.permissions.canGiveConsent) choices.push({ kind: "CHILD", subjectUserId: child.studentId, name: child.displayName });
  }
  return choices;
}

/** Whose data a listed request is about: the person, a child they act for (named when the children list knows them) or someone else. */
export function subjectOf(
  request: Pick<DataRequest, "subjectUserId" | "actingAs">,
  me: { id: string },
  children: readonly Pick<ChildLike, "studentId" | "displayName">[],
): { kind: "SELF" } | { kind: "CHILD"; name?: string } {
  if (request.subjectUserId === me.id || request.actingAs === "SELF") return { kind: "SELF" };
  return { kind: "CHILD", name: children.find((child) => child.studentId === request.subjectUserId)?.displayName };
}

/** A request waiting for approval or ready may be cancelled (the API says 409 once an erasure runs). */
export function canCancel(request: Pick<DataRequest, "status">): boolean {
  return request.status === "IN_REVIEW" || request.status === "READY";
}

/** An export is downloaded from a button while it is READY, has downloads left and its time has not run out. */
export function canDownload(request: Pick<DataRequest, "type" | "status" | "downloadsLeft" | "expiresAt">, now: Date): boolean {
  if (request.type !== "EXPORT" || request.status !== "READY") return false;
  if (request.downloadsLeft !== undefined && request.downloadsLeft <= 0) return false;
  return !request.expiresAt || new Date(request.expiresAt).getTime() > now.getTime();
}

/** The file name of a saved export. It carries the request's id and nothing about the person. */
export function exportFileName(requestId: string): string {
  return `data-export-${requestId}.json`;
}

/** The modules that cannot export or erase yet, as the API names them (a module code is shown as it is). */
export function notYetModules(requests: readonly Pick<DataRequest, "notYetSupported">[]): string[] {
  return [...new Set(requests.flatMap((r) => r.notYetSupported))].sort();
}

/**
 * What an erasure always leaves in place, in plain words (the catalog keys under `account.data.kept`). A legal hold is
 * never named to the person: it is covered by the general "where the law requires it" line.
 */
export const KEPT_ON_ERASURE = ["safeguarding", "moderation", "consent", "requests", "administrators", "law"] as const;
export type KeptKey = (typeof KEPT_ON_ERASURE)[number];

export function statusTone(status: string): "good" | "bad" | "neutral" {
  if (status === "READY" || status === "COMPLETED" || status === "APPROVED") return "good";
  if (status === "REFUSED" || status === "FAILED") return "bad";
  return "neutral";
}

// --- holds -----------------------------------------------------------------------------------------------------------

export function holdIsActive(hold: Pick<LegalHold, "releasedAt">): boolean {
  return !hold.releasedAt;
}

export interface HoldInput {
  targetType: HoldTargetType;
  /** A person's user id (USER) or a school's id (SCHOOL). */
  targetId: string;
  reasonCode: HoldReason | "";
  note: string;
}

export type HoldErrors = Partial<Record<"targetId" | "reasonCode" | "note", "required" | "invalid" | "tooLong">>;

export function validateHold(input: HoldInput): HoldErrors {
  const errors: HoldErrors = {};
  const target = input.targetId.trim();
  if (!target) errors.targetId = "required";
  else if (!isUuid(target)) errors.targetId = "invalid";
  if (!input.reasonCode) errors.reasonCode = "required";
  if (input.note.trim().length > LIMITS.note) errors.note = "tooLong";
  return errors;
}

/** The request body of a new hold: the note only when written, trimmed. */
export function holdBody(input: HoldInput & { reasonCode: HoldReason }) {
  const note = input.note.trim();
  return {
    targetType: input.targetType,
    targetId: input.targetId.trim(),
    reasonCode: input.reasonCode,
    ...(note ? { note } : {}),
  };
}

// --- decisions -------------------------------------------------------------------------------------------------------

/** Waiting for this school's decision: the school's own decision is PENDING and the request still IN_REVIEW. */
export function schoolCanDecide(request: Pick<SchoolDataRequest, "decision" | "status">): boolean {
  return request.decision === "PENDING" && request.status === "IN_REVIEW";
}

const FINISHED: readonly StoredStatus[] = ["COMPLETED", "PARTIALLY_COMPLETED", "REFUSED", "CANCELLED", "EXPIRED"];

export interface PlatformActions {
  /** The platform's own approval of an erasure no school holds a record of. */
  approve: boolean;
  refuse: boolean;
  /** A HELD request, once no hold applies (the API says 409 `governance.still_held` otherwise). */
  resume: boolean;
}

export function platformActions(request: Pick<PlatformDataRequest, "status" | "approvals">): PlatformActions {
  const open = !FINISHED.includes(request.status);
  return {
    approve: request.status === "AWAITING_APPROVAL" && request.approvals.some((a) => !a.schoolId && a.decision === "PENDING"),
    refuse: open,
    resume: request.status === "HELD",
  };
}

export function decisionBody(decision: "APPROVE" | "REFUSE" | "RESUME", reasonCode?: ReasonCode | "") {
  return { decision, ...(decision === "REFUSE" && reasonCode ? { reasonCode } : {}) };
}

/** Which reason codes are offered: a refusal needs one; an approval or a resume sends none. */
export function needsReason(decision: "APPROVE" | "REFUSE" | "RESUME"): boolean {
  return decision === "REFUSE";
}

// --- retention policies ----------------------------------------------------------------------------------------------

export interface PolicyInput {
  scopeType: PolicyScope;
  category: string;
  /** Text of the days field. */
  days: string;
  countryCode: string;
  schoolId: string;
  legallyReviewed: boolean;
}

export type PolicyErrors = Partial<Record<"category" | "days" | "countryCode" | "schoolId", "required" | "invalid">>;

export function parseDays(value: string): number | null {
  const text = value.trim();
  if (!/^\d{1,6}$/.test(text)) return null;
  const days = Number(text);
  return days >= LIMITS.retentionDaysMin && days <= LIMITS.retentionDaysMax ? days : null;
}

export function validatePolicy(input: PolicyInput): PolicyErrors {
  const errors: PolicyErrors = {};
  if (!input.category) errors.category = "required";
  if (!input.days.trim()) errors.days = "required";
  else if (parseDays(input.days) === null) errors.days = "invalid";
  if (input.scopeType === "COUNTRY") {
    const code = input.countryCode.trim();
    if (!code) errors.countryCode = "required";
    else if (!/^[A-Z]{2}$/.test(code)) errors.countryCode = "invalid";
  }
  if (input.scopeType === "SCHOOL") {
    if (!input.schoolId.trim()) errors.schoolId = "required";
    else if (!isUuid(input.schoolId.trim())) errors.schoolId = "invalid";
  }
  return errors;
}

/**
 * The body of a policy: the action is the one the category's purge performs (the API refuses any other), the scope's own
 * field only for its scope.
 */
export function policyBody(input: PolicyInput, categories: readonly RetentionCategory[]) {
  const category = categories.find((c) => c.code === input.category);
  return {
    scopeType: input.scopeType,
    category: input.category,
    action: (category?.action ?? "DELETE") as PolicyAction,
    retentionDays: parseDays(input.days) ?? 0,
    legallyReviewed: input.legallyReviewed,
    ...(input.scopeType === "COUNTRY" ? { countryCode: input.countryCode.trim() } : {}),
    ...(input.scopeType === "SCHOOL" ? { schoolId: input.schoolId.trim() } : {}),
  };
}

export interface PolicyGroup {
  category: string;
  module?: string;
  action?: PolicyAction;
  platform?: RetentionPolicy;
  countries: RetentionPolicy[];
  schools: RetentionPolicy[];
}

/** The policies of each registered category together (a category without any row still appears: it is never purged). */
export function groupPolicies(categories: readonly RetentionCategory[], policies: readonly RetentionPolicy[]): PolicyGroup[] {
  const groups = new Map<string, PolicyGroup>();
  for (const c of categories) groups.set(c.code, { category: c.code, module: c.module, action: c.action, countries: [], schools: [] });
  for (const p of policies) {
    const group = groups.get(p.category) ?? { category: p.category, countries: [], schools: [] };
    if (p.scopeType === "PLATFORM") group.platform = p;
    else if (p.scopeType === "COUNTRY") group.countries.push(p);
    else group.schools.push(p);
    groups.set(p.category, group);
  }
  return [...groups.values()].sort((a, b) => a.category.localeCompare(b.category));
}

/** Only a country or a school override can be removed: the platform's policy is changed, never removed. */
export function canRemovePolicy(policy: Pick<RetentionPolicy, "scopeType">): boolean {
  return policy.scopeType !== "PLATFORM";
}

/** The first eight characters of an id, to tell rows apart where the API sends ids only (never a name). */
export function shortId(id: string): string {
  return id.slice(0, 8);
}

/** The reason codes an outcome of the platform view can carry, in the closed order of the catalog. */
export function orderedReasons(reasons: readonly RetainedReason[]): RetainedReason[] {
  const order: readonly RetainedReason[] = ["LEGAL_HOLD", "MODERATION_EVIDENCE", "SAFEGUARDING_RECORD", "LEGAL_RECORD", "ACTIVE_ROLE"];
  return order.filter((r) => reasons.includes(r));
}
