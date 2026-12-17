import { LIMITS, REASON_CODES } from "./types";
import type {
  ClassReviewDecision,
  ClassReviewReason,
  ListingStatus,
  Proficiency,
  QualificationType,
  ReasonCode,
  RequestDecisionCode,
  TutorCapabilities,
  TutorItemDecision,
  TutorLanguage,
  TutorListingDecision,
  TutorProfile,
  TutorProfileUpdate,
  TutorQualification,
  TutorQualificationRequest,
  TutorQualificationUpdate,
  TutorRequestDecision,
  TutorRequirement,
  TutorReviewDetail,
  TutorVerification,
  VerificationStatus,
} from "./types";

/** A value of a closed list, or the fallback: a code the app does not know yet must not break a screen. */
export function knownOr<T extends string>(value: string | undefined | null, known: readonly T[], fallback: T): T {
  return known.includes(value as T) ? (value as T) : fallback;
}

// --- the tutor's own side ------------------------------------------------------------------------------------------

/** What the page shows for the capabilities the API answered. `hidden` means: show nothing about tutors. */
export type TutorGate = "loading" | "hidden" | "create" | "unavailable" | "profile";

export function tutorGate(capabilities: TutorCapabilities | undefined): TutorGate {
  if (!capabilities) return "loading";
  if (!capabilities.enabled) return "hidden";
  if (capabilities.hasProfile) return "profile";
  return capabilities.eligible ? "create" : "unavailable";
}

/** The account page offers the tutor area only to somebody who has a profile or may create one. */
export function showsTutorEntry(capabilities: TutorCapabilities | undefined): boolean {
  const gate = tutorGate(capabilities);
  return gate === "profile" || gate === "create";
}

export type VerificationStage = "collecting" | "waiting" | "needsInfo" | "verified" | "rejected" | "suspended";

/** Where the tutor stands, from the API's statuses (a suspension is the platform's act and comes first). */
export function verificationStage(view: Pick<TutorVerification, "profileStatus" | "requestStatus">): VerificationStage {
  if (view.profileStatus === "SUSPENDED") return "suspended";
  switch (view.requestStatus) {
    case "PENDING_REVIEW":
      return "waiting";
    case "NEEDS_INFO":
      return "needsInfo";
    case "REJECTED":
      return "rejected";
    case "VERIFIED":
      return "verified";
    default:
      return view.profileStatus === "VERIFIED" ? "verified" : "collecting";
  }
}

export type DocumentState = "missing" | "pending" | "accepted" | "expired" | "rejected";

/** An accepted document whose expiry day has come (the API says so, in the country's calendar) is `expired`: it counts for nothing. */
export function documentState(requirement: Pick<TutorRequirement, "document">): DocumentState {
  const document = requirement.document;
  if (!document?.mediaId) return "missing";
  if (document.status === "ACCEPTED") return document.expired ? "expired" : "accepted";
  if (document.status === "REJECTED") return "rejected";
  return "pending";
}

/** Mandatory requirements that ask for a document and have none yet (a hint; the API decides what can be submitted). */
export function missingMandatory(requirements: readonly TutorRequirement[] | undefined): TutorRequirement[] {
  return (requirements ?? []).filter((r) => r.mandatory && r.requiresDocument && documentState(r) === "missing");
}

export type ListingStep = "needsVerification" | "needsText" | "ready" | "waiting" | "listed" | "other";

/** What the listing can do next, read from the profile the API returned. */
export function listingStep(profile: Pick<TutorProfile, "verificationStatus" | "listingStatus" | "headline" | "bio">): ListingStep {
  const status: ListingStatus | undefined = profile.listingStatus;
  if (status === "PENDING_REVIEW") return "waiting";
  if (status === "LISTED") return "listed";
  if (status !== "DRAFT") return "other";
  if (profile.verificationStatus !== "VERIFIED") return "needsVerification";
  if (!profile.headline?.trim() || !profile.bio?.trim()) return "needsText";
  return "ready";
}

export interface ProfileDraft {
  headline: string;
  bio: string;
  years: string;
}

export function draftOf(profile: Pick<TutorProfile, "headline" | "bio" | "yearsExperience"> | undefined): ProfileDraft {
  return { headline: profile?.headline ?? "", bio: profile?.bio ?? "", years: profile?.yearsExperience == null ? "" : String(profile.yearsExperience) };
}

export type ProfileProblem = "headlineLong" | "bioLong" | "yearsInvalid";
export type ProfileProblems = Partial<Record<"headline" | "bio" | "years", ProfileProblem>>;

export function profileProblems(draft: ProfileDraft): ProfileProblems {
  const problems: ProfileProblems = {};
  if (draft.headline.trim().length > LIMITS.headline) problems.headline = "headlineLong";
  if (draft.bio.trim().length > LIMITS.bio) problems.bio = "bioLong";
  if (parseYears(draft.years) === "invalid") problems.years = "yearsInvalid";
  return problems;
}

function parseYears(value: string): number | null | "invalid" {
  const text = value.trim();
  if (!text) return null;
  if (!/^\d{1,2}$/.test(text)) return "invalid";
  const years = Number(text);
  return years <= LIMITS.yearsExperience ? years : "invalid";
}

/** The years of a valid draft (null when blank); call after `profileProblems` is empty. */
export function yearsOf(draft: ProfileDraft): number | undefined {
  const years = parseYears(draft.years);
  return typeof years === "number" ? years : undefined;
}

/** The fields that changed against what the API holds (absent fields stay on the server); empty when nothing changed. */
export function profilePatch(draft: ProfileDraft, saved: ProfileDraft): TutorProfileUpdate {
  const patch: TutorProfileUpdate = {};
  if (draft.headline.trim() !== saved.headline.trim()) patch.headline = draft.headline.trim();
  if (draft.bio.trim() !== saved.bio.trim()) patch.bio = draft.bio.trim();
  const years = parseYears(draft.years);
  if (typeof years === "number" && draft.years.trim() !== saved.years.trim()) patch.yearsExperience = years;
  return patch;
}

export function isEmptyPatch(patch: object): boolean {
  return Object.keys(patch).length === 0;
}

export type ListProblem = "tooMany" | "tooLong" | "duplicate" | "empty";

/** Adds a subject to the list (names are unique ignoring case, at most 20, each at most 80 characters). */
export function addSubject(list: readonly string[], raw: string): { list: string[]; problem?: ListProblem } {
  const name = raw.trim().replace(/\s+/g, " ");
  if (!name) return { list: [...list], problem: "empty" };
  if (name.length > LIMITS.subjectName) return { list: [...list], problem: "tooLong" };
  if (list.some((s) => s.toLocaleLowerCase() === name.toLocaleLowerCase())) return { list: [...list], problem: "duplicate" };
  if (list.length >= LIMITS.subjects) return { list: [...list], problem: "tooMany" };
  return { list: [...list, name] };
}

export function removeSubject(list: readonly string[], name: string): string[] {
  return list.filter((s) => s !== name);
}

/** Adds a language (a language once, at most 10). */
export function addLanguage(list: readonly TutorLanguage[], languageCode: string, proficiency: Proficiency): { list: TutorLanguage[]; problem?: ListProblem } {
  const code = languageCode.trim();
  if (!code) return { list: [...list], problem: "empty" };
  if (list.some((l) => l.languageCode === code)) return { list: [...list], problem: "duplicate" };
  if (list.length >= LIMITS.languages) return { list: [...list], problem: "tooMany" };
  return { list: [...list, { languageCode: code, proficiency }] };
}

export function removeLanguage(list: readonly TutorLanguage[], languageCode: string): TutorLanguage[] {
  return list.filter((l) => l.languageCode !== languageCode);
}

export interface QualificationDraft {
  type: QualificationType | "";
  title: string;
  institution: string;
  year: string;
  /** The READY VERIFICATION_DOC the tutor uploaded for it; "" for none. */
  documentMediaId: string;
}

export const EMPTY_QUALIFICATION: QualificationDraft = { type: "", title: "", institution: "", year: "", documentMediaId: "" };

export function qualificationDraftOf(q: TutorQualification): QualificationDraft {
  return { type: q.type ?? "", title: q.title ?? "", institution: q.institution ?? "", year: q.yearAwarded == null ? "" : String(q.yearAwarded), documentMediaId: q.documentMediaId ?? "" };
}

export type QualificationProblem = "typeRequired" | "titleRequired" | "titleLong" | "institutionLong" | "yearInvalid";
export type QualificationProblems = Partial<Record<"type" | "title" | "institution" | "year", QualificationProblem>>;

export function qualificationProblems(draft: QualificationDraft): QualificationProblems {
  const problems: QualificationProblems = {};
  if (!draft.type) problems.type = "typeRequired";
  if (!draft.title.trim()) problems.title = "titleRequired";
  else if (draft.title.trim().length > LIMITS.qualificationText) problems.title = "titleLong";
  if (draft.institution.trim().length > LIMITS.qualificationText) problems.institution = "institutionLong";
  if (parseYear(draft.year) === "invalid") problems.year = "yearInvalid";
  return problems;
}

function parseYear(value: string): number | null | "invalid" {
  const text = value.trim();
  if (!text) return null;
  if (!/^\d{4}$/.test(text)) return "invalid";
  const year = Number(text);
  return year >= LIMITS.yearMin && year <= LIMITS.yearMax ? year : "invalid";
}

/** The body of an add; call only when `qualificationProblems` is empty. */
export function qualificationCreateBody(draft: QualificationDraft): TutorQualificationRequest {
  const year = parseYear(draft.year);
  return {
    type: draft.type as QualificationType,
    title: draft.title.trim(),
    ...(draft.institution.trim() ? { institution: draft.institution.trim() } : {}),
    ...(typeof year === "number" ? { yearAwarded: year } : {}),
    ...(draft.documentMediaId ? { documentMediaId: draft.documentMediaId } : {}),
  };
}

/** Only what changed; a removed document is `clearDocument`. */
export function qualificationUpdateBody(draft: QualificationDraft, saved: QualificationDraft): TutorQualificationUpdate {
  const body: TutorQualificationUpdate = {};
  if (draft.type && draft.type !== saved.type) body.type = draft.type;
  if (draft.title.trim() !== saved.title.trim()) body.title = draft.title.trim();
  if (draft.institution.trim() !== saved.institution.trim()) body.institution = draft.institution.trim();
  const year = parseYear(draft.year);
  if (typeof year === "number" && draft.year.trim() !== saved.year.trim()) body.yearAwarded = year;
  if (draft.documentMediaId !== saved.documentMediaId) {
    if (draft.documentMediaId) body.documentMediaId = draft.documentMediaId;
    else body.clearDocument = true;
  }
  return body;
}

export type Tone = "neutral" | "good" | "bad";

export function qualificationTone(status: TutorQualification["status"]): Tone {
  return status === "VERIFIED" ? "good" : status === "REJECTED" ? "bad" : "neutral";
}

export function verificationTone(status: VerificationStatus | undefined): Tone {
  return status === "VERIFIED" ? "good" : status === "REJECTED" || status === "SUSPENDED" ? "bad" : "neutral";
}

export function documentTone(state: DocumentState): Tone {
  return state === "accepted" ? "good" : state === "rejected" || state === "expired" ? "bad" : "neutral";
}

// --- the reviewer's side -------------------------------------------------------------------------------------------

/** Decisions on a request or its items need the request to wait for review (the API checks again). */
export function awaitsDecision(detail: Pick<TutorReviewDetail, "status">): boolean {
  return detail.status === "PENDING_REVIEW";
}

/** Documents and qualifications still waiting for the reviewer. */
export function itemsAwaiting(detail: Pick<TutorReviewDetail, "documents" | "qualifications">): number {
  const documents = (detail.documents ?? []).filter((d) => d.status === "PENDING").length;
  const qualifications = (detail.qualifications ?? []).filter((q) => q.status === "PENDING").length;
  return documents + qualifications;
}

/** Mandatory documents not accepted yet: VERIFY needs none (the API enforces it; the page only says how many). */
export function mandatoryNotAccepted(detail: Pick<TutorReviewDetail, "documents">): number {
  return (detail.documents ?? []).filter((d) => d.mandatory && d.status !== "ACCEPTED").length;
}

export type DocumentKind = "pdf" | "image";

/** A PDF opens through a one-time original link; an image only through a re-encoded rendition (the API never signs an image original). */
export function documentKind(mimeType: string | undefined): DocumentKind {
  return mimeType?.toLowerCase() === "application/pdf" ? "pdf" : "image";
}

export type DecisionProblem = "reasonRequired" | "noteLong";

/** A request decision: NEEDS_INFO and REJECT need a reason code; the internal note is at most 500 characters. */
export function requestDecisionBody(
  decision: RequestDecisionCode,
  reasonCode: ReasonCode | "",
  note: string,
): { ok: true; body: TutorRequestDecision } | { ok: false; problems: Partial<Record<"reason" | "note", DecisionProblem>> } {
  const problems: Partial<Record<"reason" | "note", DecisionProblem>> = {};
  if (decision !== "VERIFY" && !reasonCode) problems.reason = "reasonRequired";
  if (note.trim().length > LIMITS.note) problems.note = "noteLong";
  if (problems.reason || problems.note) return { ok: false, problems };
  return {
    ok: true,
    body: {
      decision,
      ...(decision !== "VERIFY" && reasonCode ? { reasonCode } : {}),
      ...(note.trim() ? { note: note.trim() } : {}),
    },
  };
}

/** One document or qualification: a rejection needs a reason code. */
export function itemDecisionBody(
  decision: TutorItemDecision["decision"],
  reasonCode: ReasonCode | "",
  issuedOn?: string,
): { ok: true; body: TutorItemDecision } | { ok: false; problem: "reasonRequired" } {
  if (decision === "REJECTED" && !reasonCode) return { ok: false, problem: "reasonRequired" };
  if (decision === "REJECTED") return { ok: true, body: { decision, reasonCode: reasonCode as ReasonCode } };
  // The issue date printed on a document of a requirement with a validity period (the API checks it again).
  return { ok: true, body: issuedOn ? { decision, issuedOn } : { decision } };
}

/** An issue date as the date field gives it ("2026-09-01"), or null when it is not a complete date. */
export function parseIssueDate(value: string): string | null {
  const text = value.trim();
  return /^\d{4}-\d{2}-\d{2}$/.test(text) ? text : null;
}

/** A listing decision names the revision the reviewer read (409 `tutor.listing_changed` when the tutor changed it since). */
export function listingDecisionBody(
  contentRev: number,
  decision: TutorListingDecision["decision"],
  reasonCode: ReasonCode | "",
): { ok: true; body: TutorListingDecision } | { ok: false; problem: "reasonRequired" } {
  if (decision === "REJECT" && !reasonCode) return { ok: false, problem: "reasonRequired" };
  return { ok: true, body: decision === "REJECT" ? { contentRev, decision, reasonCode: reasonCode as ReasonCode } : { contentRev, decision } };
}

/** A class decision names the revision the reviewer read (409 `tutoring.group_class_changed` when the tutor changed it since). */
export function classDecisionBody(
  contentRev: number,
  decision: ClassReviewDecision["decision"],
  reasonCode: ClassReviewReason | "",
): { ok: true; body: ClassReviewDecision } | { ok: false; problem: "reasonRequired" } {
  if (decision === "REJECT" && !reasonCode) return { ok: false, problem: "reasonRequired" };
  return { ok: true, body: decision === "REJECT" ? { contentRev, decision, reasonCode: reasonCode as ClassReviewReason } : { contentRev, decision } };
}

export const canSuspend = (status: VerificationStatus | undefined) => !!status && status !== "SUSPENDED";
export const canReinstate = (status: VerificationStatus | undefined) => status === "SUSPENDED";

export const isReasonCode = (value: string | undefined): value is ReasonCode => !!value && (REASON_CODES as readonly string[]).includes(value);
