import { ApiRequestError } from "@/lib/api-error";
import { newIdempotencyKey } from "@/lib/console/idempotency";
import type { DocumentCapabilities, IssueOutcome, SchoolDocument } from "./queries";

/**
 * Which buttons a document of the registry gets. The API sends no per-document flags, so they follow the capabilities and the
 * status exactly as the endpoints document them; the API decides again on every call and its sentence is shown.
 */
export interface DocumentActions {
  open: boolean;
  preview: boolean;
  sign: boolean;
  /** The caller prepared it: a second person has to sign. */
  waitsForAnother: boolean;
  cancel: boolean;
  /** A report card: make a new one that supersedes this one. */
  reissue: boolean;
  /** A transcript: prepare a new one that supersedes this one. */
  replace: boolean;
  revoke: boolean;
  printData: boolean;
}

export function documentActions(doc: SchoolDocument, caps: DocumentCapabilities): DocumentActions {
  const issue = caps.canIssue === true;
  const sign = caps.canSign === true;
  const ready = caps.readyToIssue === true;
  const pending = doc.status === "PENDING_SIGNATURE";
  const issued = doc.status === "ISSUED";
  return {
    open: issued && !!doc.mediaId,
    preview: (issue || sign) && (pending || issued),
    sign: sign && ready && pending && doc.preparedByMe !== true,
    waitsForAnother: sign && pending && doc.preparedByMe === true,
    cancel: (issue || sign) && pending,
    reissue: issue && ready && doc.documentType === "REPORT_CARD" && (issued || pending) && !!doc.classId && !!doc.academicPeriodId,
    replace: issue && ready && doc.documentType === "TRANSCRIPT" && issued,
    revoke: issue && (issued || doc.status === "SUPERSEDED"),
    printData: issue && issued,
  };
}

export type StaffView = "registry" | "issue" | "requests";

/** The sections of the staff page the capabilities allow. */
export function staffViews(caps: DocumentCapabilities): StaffView[] {
  return caps.canIssue ? ["registry", "issue", "requests"] : ["registry"];
}

const OUTCOMES: readonly IssueOutcome[] = ["ISSUED", "AWAITING_SIGNATURE", "ALREADY_ISSUED", "ALREADY_PENDING", "NO_PUBLISHED_RESULT", "UNPRINTABLE_TEXT"];

/** How many students of a class run got each outcome, in a fixed order (outcomes without one are left out). */
export function outcomeCounts(items: readonly { outcome: IssueOutcome }[]): { outcome: IssueOutcome; count: number }[] {
  return OUTCOMES.map((outcome) => ({ outcome, count: items.filter((i) => i.outcome === outcome).length })).filter((o) => o.count > 0);
}

/** A page shift in millimetres for the data-only print: -30 to 30, point or comma; empty is 0; null when it is not one. */
export function parseOffset(text: string): number | null {
  const value = text.trim().replace(",", ".");
  if (value === "") return 0;
  if (!/^-?\d{1,2}(\.\d)?$/.test(value)) return null;
  const number = Number(value);
  return Math.abs(number) <= 30 ? number : null;
}

export type FamilyFailure = "off" | "gone" | "error";

/** What a family's failed read means: the school has the feature off, there is nothing to see (access ended), or a failure. */
export function familyFailure(error: unknown): FamilyFailure {
  if (error instanceof ApiRequestError) {
    if (error.status === 403 && error.problem?.code === "reportcards.feature_disabled") return "off";
    if (error.status === 403 || error.status === 404) return "gone";
  }
  return "error";
}

/**
 * One `Idempotency-Key` per user action: the same request retried keeps its key, a changed request gets a new one, and so does
 * the next action after a success (`done`).
 */
export function createKeyTracker(newKey: () => string = newIdempotencyKey) {
  let held: { body: string; key: string } | null = null;
  return {
    keyFor(body: unknown): string {
      const text = JSON.stringify(body);
      if (held?.body !== text) held = { body: text, key: newKey() };
      return held.key;
    },
    done() {
      held = null;
    },
  };
}
