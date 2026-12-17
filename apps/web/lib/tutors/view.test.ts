import { describe, expect, it } from "vitest";
import type { TutorQualification, TutorRequirement } from "./types";
import {
  EMPTY_QUALIFICATION,
  addLanguage,
  addSubject,
  awaitsDecision,
  canReinstate,
  canSuspend,
  documentKind,
  documentState,
  documentTone,
  draftOf,
  isEmptyPatch,
  itemDecisionBody,
  itemsAwaiting,
  knownOr,
  listingDecisionBody,
  listingStep,
  mandatoryNotAccepted,
  missingMandatory,
  parseIssueDate,
  profilePatch,
  profileProblems,
  qualificationCreateBody,
  qualificationDraftOf,
  qualificationProblems,
  qualificationUpdateBody,
  removeLanguage,
  removeSubject,
  requestDecisionBody,
  showsTutorEntry,
  tutorGate,
  verificationStage,
  yearsOf,
} from "./view";

describe("tutorGate", () => {
  it("waits for the answer", () => {
    expect(tutorGate(undefined)).toBe("loading");
  });

  it("shows nothing about tutors while the directory is off, whatever else the answer says", () => {
    expect(tutorGate({ enabled: false, hasProfile: true, eligible: true })).toBe("hidden");
    expect(showsTutorEntry({ enabled: false, hasProfile: true, eligible: true })).toBe(false);
  });

  it("offers the area to a tutor and the form to an eligible account, and says no to the rest", () => {
    expect(tutorGate({ enabled: true, hasProfile: true, eligible: false })).toBe("profile");
    expect(tutorGate({ enabled: true, hasProfile: false, eligible: true })).toBe("create");
    expect(tutorGate({ enabled: true, hasProfile: false, eligible: false })).toBe("unavailable");
  });

  it("offers the entry on the account page only for a profile or an eligible account", () => {
    expect(showsTutorEntry({ enabled: true, hasProfile: true })).toBe(true);
    expect(showsTutorEntry({ enabled: true, eligible: true })).toBe(true);
    expect(showsTutorEntry({ enabled: true, eligible: false, hasProfile: false })).toBe(false);
    expect(showsTutorEntry(undefined)).toBe(false);
  });
});

describe("verificationStage", () => {
  it("follows the request, and a suspension comes first", () => {
    expect(verificationStage({ profileStatus: "UNVERIFIED" })).toBe("collecting");
    expect(verificationStage({ profileStatus: "UNVERIFIED", requestStatus: "DRAFT" })).toBe("collecting");
    expect(verificationStage({ profileStatus: "PENDING_REVIEW", requestStatus: "PENDING_REVIEW" })).toBe("waiting");
    expect(verificationStage({ profileStatus: "UNVERIFIED", requestStatus: "NEEDS_INFO" })).toBe("needsInfo");
    expect(verificationStage({ profileStatus: "REJECTED", requestStatus: "REJECTED" })).toBe("rejected");
    expect(verificationStage({ profileStatus: "VERIFIED", requestStatus: "VERIFIED" })).toBe("verified");
    expect(verificationStage({ profileStatus: "VERIFIED" })).toBe("verified");
    expect(verificationStage({ profileStatus: "SUSPENDED", requestStatus: "VERIFIED" })).toBe("suspended");
  });
});

describe("documents", () => {
  const requirement = (document?: TutorRequirement["document"], over: Partial<TutorRequirement> = {}): TutorRequirement => ({ code: "NATIONAL_ID", name: "National ID", mandatory: true, requiresDocument: true, document, ...over });

  it("reads the state of a document", () => {
    expect(documentState(requirement())).toBe("missing");
    expect(documentState(requirement({ status: "PENDING" }))).toBe("missing");
    expect(documentState(requirement({ mediaId: "m", status: "PENDING" }))).toBe("pending");
    expect(documentState(requirement({ mediaId: "m", status: "ACCEPTED" }))).toBe("accepted");
    expect(documentState(requirement({ mediaId: "m", status: "REJECTED", reasonCode: "UNREADABLE" }))).toBe("rejected");
  });

  it("calls an accepted document whose last day has come expired, and nothing else", () => {
    expect(documentState(requirement({ mediaId: "m", status: "ACCEPTED", expired: true }))).toBe("expired");
    expect(documentState(requirement({ mediaId: "m", status: "ACCEPTED", expired: false }))).toBe("accepted");
    expect(documentState(requirement({ mediaId: "m", status: "PENDING", expired: true }))).toBe("pending");
    expect(documentTone("expired")).toBe("bad");
    expect(documentTone("accepted")).toBe("good");
  });

  it("names the mandatory documents still missing", () => {
    const list = [
      requirement(undefined, { code: "A" }),
      requirement({ mediaId: "m", status: "PENDING" }, { code: "B" }),
      requirement(undefined, { code: "C", mandatory: false }),
      requirement(undefined, { code: "D", requiresDocument: false }),
    ];
    expect(missingMandatory(list).map((r) => r.code)).toEqual(["A"]);
    expect(missingMandatory(undefined)).toEqual([]);
  });

  it("opens a PDF through its original and everything else as an image rendition", () => {
    expect(documentKind("application/pdf")).toBe("pdf");
    expect(documentKind("APPLICATION/PDF")).toBe("pdf");
    expect(documentKind("image/jpeg")).toBe("image");
    expect(documentKind(undefined)).toBe("image");
  });
});

describe("listingStep", () => {
  const base = { verificationStatus: "VERIFIED" as const, listingStatus: "DRAFT" as const, headline: "Maths", bio: "Ten years" };

  it("is ready only for a verified draft with a headline and a text", () => {
    expect(listingStep(base)).toBe("ready");
    expect(listingStep({ ...base, verificationStatus: "UNVERIFIED" })).toBe("needsVerification");
    expect(listingStep({ ...base, headline: " " })).toBe("needsText");
    expect(listingStep({ ...base, bio: undefined })).toBe("needsText");
  });

  it("follows the listing status otherwise", () => {
    expect(listingStep({ ...base, listingStatus: "PENDING_REVIEW" })).toBe("waiting");
    expect(listingStep({ ...base, listingStatus: "LISTED" })).toBe("listed");
    expect(listingStep({ ...base, listingStatus: "PAUSED" })).toBe("other");
    expect(listingStep({ ...base, listingStatus: undefined })).toBe("other");
  });
});

describe("the profile form", () => {
  it("starts from what the API holds", () => {
    expect(draftOf({ headline: "H", bio: "B", yearsExperience: 0 })).toEqual({ headline: "H", bio: "B", years: "0" });
    expect(draftOf(undefined)).toEqual({ headline: "", bio: "", years: "" });
  });

  it("checks lengths and the years", () => {
    expect(profileProblems({ headline: "x".repeat(121), bio: "", years: "" })).toEqual({ headline: "headlineLong" });
    expect(profileProblems({ headline: "", bio: "x".repeat(2001), years: "" })).toEqual({ bio: "bioLong" });
    expect(profileProblems({ headline: "", bio: "", years: "71" })).toEqual({ years: "yearsInvalid" });
    expect(profileProblems({ headline: "", bio: "", years: "-1" })).toEqual({ years: "yearsInvalid" });
    expect(profileProblems({ headline: "", bio: "", years: "2.5" })).toEqual({ years: "yearsInvalid" });
    expect(profileProblems({ headline: "x".repeat(120), bio: "", years: "70" })).toEqual({});
  });

  it("sends only what changed", () => {
    const saved = { headline: "Maths", bio: "Text", years: "3" };
    expect(isEmptyPatch(profilePatch(saved, saved))).toBe(true);
    expect(profilePatch({ ...saved, headline: " Maths " }, saved)).toEqual({});
    expect(profilePatch({ ...saved, headline: "Physics", years: "4" }, saved)).toEqual({ headline: "Physics", yearsExperience: 4 });
    expect(profilePatch({ ...saved, bio: "" }, saved)).toEqual({ bio: "" });
  });

  it("reads the years of a valid draft", () => {
    expect(yearsOf({ headline: "", bio: "", years: "12" })).toBe(12);
    expect(yearsOf({ headline: "", bio: "", years: "" })).toBeUndefined();
  });
});

describe("subjects and languages", () => {
  it("keeps names unique ignoring case, tidy and within the limits", () => {
    expect(addSubject(["Maths"], "  Physics  ").list).toEqual(["Maths", "Physics"]);
    expect(addSubject(["Maths"], "maths").problem).toBe("duplicate");
    expect(addSubject([], "   ").problem).toBe("empty");
    expect(addSubject([], "x".repeat(81)).problem).toBe("tooLong");
    expect(addSubject(Array.from({ length: 20 }, (_, i) => `S${i}`), "More").problem).toBe("tooMany");
    expect(removeSubject(["A", "B"], "A")).toEqual(["B"]);
    expect(addSubject([], "Art   history").list).toEqual(["Art history"]);
  });

  it("keeps a language once and at most ten", () => {
    const one = addLanguage([], "sw", "NATIVE").list;
    expect(one).toEqual([{ languageCode: "sw", proficiency: "NATIVE" }]);
    expect(addLanguage(one, "sw", "FLUENT").problem).toBe("duplicate");
    expect(addLanguage(one, " ", "FLUENT").problem).toBe("empty");
    expect(addLanguage(Array.from({ length: 10 }, (_, i) => ({ languageCode: `l${i}`, proficiency: "FLUENT" as const })), "x", "FLUENT").problem).toBe("tooMany");
    expect(removeLanguage(one, "sw")).toEqual([]);
  });
});

describe("qualifications", () => {
  it("needs a type and a title, and a four-digit year when one is given", () => {
    expect(qualificationProblems(EMPTY_QUALIFICATION)).toEqual({ type: "typeRequired", title: "titleRequired" });
    expect(qualificationProblems({ ...EMPTY_QUALIFICATION, type: "DEGREE", title: "BSc", year: "99" })).toEqual({ year: "yearInvalid" });
    expect(qualificationProblems({ ...EMPTY_QUALIFICATION, type: "DEGREE", title: "BSc", year: "1899" })).toEqual({ year: "yearInvalid" });
    expect(qualificationProblems({ ...EMPTY_QUALIFICATION, type: "DEGREE", title: "x".repeat(161) })).toEqual({ title: "titleLong" });
    expect(qualificationProblems({ ...EMPTY_QUALIFICATION, type: "DEGREE", title: "BSc", institution: "x".repeat(161) })).toEqual({ institution: "institutionLong" });
    expect(qualificationProblems({ ...EMPTY_QUALIFICATION, type: "DEGREE", title: "BSc", year: "2010" })).toEqual({});
  });

  it("builds the create body without empty fields", () => {
    expect(qualificationCreateBody({ type: "DEGREE", title: " BSc ", institution: "", year: "", documentMediaId: "" })).toEqual({ type: "DEGREE", title: "BSc" });
    expect(qualificationCreateBody({ type: "CERTIFICATE", title: "TEFL", institution: "School", year: "2020", documentMediaId: "m1" })).toEqual({
      type: "CERTIFICATE",
      title: "TEFL",
      institution: "School",
      yearAwarded: 2020,
      documentMediaId: "m1",
    });
  });

  it("sends an update with only the changes, and clears a removed document", () => {
    const q: TutorQualification = { id: "q", type: "DEGREE", title: "BSc", institution: "Uni", yearAwarded: 2010, documentMediaId: "m1" };
    const saved = qualificationDraftOf(q);
    expect(isEmptyPatch(qualificationUpdateBody(saved, saved))).toBe(true);
    expect(qualificationUpdateBody({ ...saved, title: "MSc", year: "2012" }, saved)).toEqual({ title: "MSc", yearAwarded: 2012 });
    expect(qualificationUpdateBody({ ...saved, documentMediaId: "" }, saved)).toEqual({ clearDocument: true });
    expect(qualificationUpdateBody({ ...saved, documentMediaId: "m2" }, saved)).toEqual({ documentMediaId: "m2" });
  });
});

describe("the reviewer's decisions", () => {
  it("lets only a request that waits for review be decided", () => {
    expect(awaitsDecision({ status: "PENDING_REVIEW" })).toBe(true);
    expect(awaitsDecision({ status: "NEEDS_INFO" })).toBe(false);
    expect(awaitsDecision({ status: "VERIFIED" })).toBe(false);
  });

  it("counts what is left to review", () => {
    const detail = {
      documents: [
        { requirementCode: "A", mandatory: true, status: "PENDING" as const },
        { requirementCode: "B", mandatory: true, status: "ACCEPTED" as const },
        { requirementCode: "C", mandatory: false, status: "REJECTED" as const },
      ],
      qualifications: [{ id: "q", status: "PENDING" as const }, { id: "r", status: "VERIFIED" as const }],
    };
    expect(itemsAwaiting(detail)).toBe(2);
    expect(mandatoryNotAccepted(detail)).toBe(1);
  });

  it("asks for a reason on NEEDS_INFO and REJECT but not on VERIFY, and bounds the internal note", () => {
    expect(requestDecisionBody("VERIFY", "", "")).toEqual({ ok: true, body: { decision: "VERIFY" } });
    expect(requestDecisionBody("VERIFY", "OTHER", "")).toEqual({ ok: true, body: { decision: "VERIFY" } });
    expect(requestDecisionBody("NEEDS_INFO", "", "")).toEqual({ ok: false, problems: { reason: "reasonRequired" } });
    expect(requestDecisionBody("REJECT", "MISMATCH", " check ")).toEqual({ ok: true, body: { decision: "REJECT", reasonCode: "MISMATCH", note: "check" } });
    expect(requestDecisionBody("NEEDS_INFO", "UNREADABLE", "x".repeat(501))).toEqual({ ok: false, problems: { note: "noteLong" } });
    expect(requestDecisionBody("NEEDS_INFO", "UNREADABLE", "x".repeat(500)).ok).toBe(true);
  });

  it("asks for a reason when an item is rejected", () => {
    expect(itemDecisionBody("ACCEPTED", "")).toEqual({ ok: true, body: { decision: "ACCEPTED" } });
    expect(itemDecisionBody("REJECTED", "")).toEqual({ ok: false, problem: "reasonRequired" });
    expect(itemDecisionBody("REJECTED", "EXPIRED")).toEqual({ ok: true, body: { decision: "REJECTED", reasonCode: "EXPIRED" } });
  });

  it("carries the issue date of a document only when it is accepted", () => {
    expect(itemDecisionBody("ACCEPTED", "", "2026-03-05")).toEqual({ ok: true, body: { decision: "ACCEPTED", issuedOn: "2026-03-05" } });
    expect(itemDecisionBody("REJECTED", "EXPIRED", "2026-03-05")).toEqual({ ok: true, body: { decision: "REJECTED", reasonCode: "EXPIRED" } });
    expect(parseIssueDate("2026-03-05")).toBe("2026-03-05");
    expect(parseIssueDate(" 2026-03-05 ")).toBe("2026-03-05");
    expect(parseIssueDate("")).toBeNull();
    expect(parseIssueDate("05/03/2026")).toBeNull();
    expect(parseIssueDate("2026-3-5")).toBeNull();
  });

  it("names the revision the reviewer read in a listing decision", () => {
    expect(listingDecisionBody(3, "APPROVE", "")).toEqual({ ok: true, body: { contentRev: 3, decision: "APPROVE" } });
    expect(listingDecisionBody(3, "REJECT", "")).toEqual({ ok: false, problem: "reasonRequired" });
    expect(listingDecisionBody(4, "REJECT", "INCOMPLETE")).toEqual({ ok: true, body: { contentRev: 4, decision: "REJECT", reasonCode: "INCOMPLETE" } });
  });

  it("offers suspend and reinstate by the profile status", () => {
    expect(canSuspend("VERIFIED")).toBe(true);
    expect(canSuspend("SUSPENDED")).toBe(false);
    expect(canSuspend(undefined)).toBe(false);
    expect(canReinstate("SUSPENDED")).toBe(true);
    expect(canReinstate("VERIFIED")).toBe(false);
  });
});

describe("knownOr", () => {
  it("falls back for a code the app does not know", () => {
    expect(knownOr("EXPIRED", ["EXPIRED", "OTHER"], "OTHER")).toBe("EXPIRED");
    expect(knownOr("NEW_CODE", ["EXPIRED", "OTHER"], "OTHER")).toBe("OTHER");
    expect(knownOr(undefined, ["EXPIRED", "OTHER"], "OTHER")).toBe("OTHER");
  });
});
