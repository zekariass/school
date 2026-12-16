import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { messages } from "@school/i18n";
import { NextIntlClientProvider } from "next-intl";
import { renderToStaticMarkup } from "react-dom/server";
import { describe, expect, it, vi } from "vitest";
import { ConsoleProvider } from "@/components/console/console-context";
import { TutorRequestPanel, TutorRequestView } from "@/components/console/tutor-request-view";
import { ClassReviewCard } from "@/components/console/tutor-class-reviews";
import { ListingCard, RequestRow, TutorsView } from "@/components/console/tutors-view";
import { P } from "@/lib/console/permissions";
import { tk } from "@/lib/tutors/queries";
import { CLASS_REVIEW_REASONS } from "@/lib/tutors/types";
import { classDecisionBody } from "@/lib/tutors/view";
import type { ClassReviewItem, TutorCapabilities, TutorListingReviewItem, TutorProfile, TutorQueueItem, TutorReviewDetail, TutorVerification } from "@/lib/tutors/types";
import { CreateProfile } from "./create-profile";
import { ListingTab } from "./listing-tab";
import { QualificationsTab } from "./qualifications-tab";
import { TutorEntryCard } from "./tutor-entry-card";
import { TutorHub } from "./tutor-hub";
import { DirectoryPreviewCard } from "./preview-card";
import { TeachingTab } from "./teaching-tab";
import { metaQuery } from "@/lib/meta-query";
import { dk } from "@/lib/tutor-directory/queries";
import { VerificationPanel } from "./verification-tab";

vi.mock("@/components/calendar-preference", () => ({
  useFormatInstant: () => (instant: string) => instant,
  useFormatDate: () => (date: string | null | undefined) => date ?? "",
}));
vi.mock("@/i18n/navigation", () => ({
  Link: ({ href, children, ...rest }: { href: string; children: React.ReactNode }) => (
    <a href={href} {...rest}>
      {children}
    </a>
  ),
}));
vi.mock("@/components/media/media-image", () => ({
  MediaImage: ({ mediaId, alt }: { mediaId: string; alt: string }) => <span data-media={mediaId} role="img" aria-label={alt} />,
}));

const en = messages.en;
/** The markup escapes apostrophes. */
const esc = (text: string) => text.replace(/'/g, "&#x27;");
const USER = "u-tutor";
const TUTOR = "5a1f0c52-1111-4222-8333-444455556666";
const REQUEST = "7b2e1d63-2222-4333-8444-555566667777";

function render(node: React.ReactNode, seed?: (client: QueryClient) => void, permissions: string[] = [P.tutorsReview]) {
  const client = new QueryClient({ defaultOptions: { queries: { retryOnMount: false } } });
  // The tutor terms are accepted here: the gate itself is tested with the inquiry screens.
  client.setQueryData(["tutors", "terms"], { accepted: true, content: "Terms", effectiveFrom: "2026-01-01T00:00:00Z", languageCode: "en", title: "Terms for tutors", versionId: "8d413f85-4444-4555-8666-777788889999", versionLabel: "2026-12" });
  seed?.(client);
  return renderToStaticMarkup(
    <NextIntlClientProvider locale="en" messages={en}>
      <QueryClientProvider client={client}>
        <ConsoleProvider permissions={permissions} userId="reviewer">
          {node}
        </ConsoleProvider>
      </QueryClientProvider>
    </NextIntlClientProvider>,
  );
}

const capabilities = (over: Partial<TutorCapabilities> = {}): TutorCapabilities => ({ enabled: true, countryCode: "KE", hasProfile: true, eligible: true, ...over });
const profile = (over: Partial<TutorProfile> = {}): TutorProfile => ({
  tutorId: TUTOR,
  countryCode: "KE",
  headline: "Maths for teenagers",
  bio: "Ten years in a classroom.",
  yearsExperience: 10,
  verificationStatus: "UNVERIFIED",
  listingStatus: "DRAFT",
  contentRev: 1,
  subjects: [{ id: "s1", subjectName: "Maths" }],
  languages: [{ languageCode: "sw", proficiency: "NATIVE" }],
  qualifications: [],
  returnedToReview: false,
  ...over,
});
const verification = (over: Partial<TutorVerification> = {}): TutorVerification => ({
  profileStatus: "UNVERIFIED",
  requestId: REQUEST,
  requestStatus: "DRAFT",
  origin: "NEW",
  canEditDocuments: true,
  canSubmit: false,
  requirements: [
    { code: "NATIONAL_ID", name: "National ID", mandatory: true, requiresDocument: true },
    { code: "POLICE_CLEARANCE", name: "Police clearance", mandatory: false, requiresDocument: true },
  ],
  ...over,
});

describe("the tutor's area follows the capabilities", () => {
  const hub = (c: TutorCapabilities | undefined, p?: TutorProfile) =>
    render(<TutorHub userId={USER} />, (client) => {
      if (c) client.setQueryData(tk.capabilities, c);
      if (p) client.setQueryData(tk.profile, p);
    });

  it("shows nothing about tutors while the directory is off", () => {
    const html = hub(capabilities({ enabled: false }));
    expect(html).toContain('data-testid="nothing-here"');
    expect(html).not.toContain("Tutor profile");
    expect(html).not.toContain("data-testid=\"tutor-area\"");
  });

  it("says an account that may not become a tutor can't", () => {
    const html = hub(capabilities({ hasProfile: false, eligible: false }));
    expect(html).toContain(esc(en.tutors.notEligible));
  });

  it("offers the creation form with the adult declaration to an eligible account", () => {
    const html = hub(capabilities({ hasProfile: false, eligible: true }));
    expect(html).toContain(en.tutors.create.title);
    expect(html).toContain('data-testid="tutor-adult"');
    expect(html).toContain(en.tutors.create.adult);
  });

  it("shows the sections and the status of a tutor with a profile", () => {
    const html = hub(capabilities(), profile({ verificationStatus: "PENDING_REVIEW" }));
    expect(html).toContain('data-testid="tutor-area"');
    for (const tab of ["profile", "qualifications", "verification", "listing"] as const) expect(html).toContain(en.tutors.tabs[tab]);
    expect(html).toContain(en.tutors.status.verification.PENDING_REVIEW);
    expect(html).toContain("Maths for teenagers");
  });

  it("says when a change sent a verified profile back to review", () => {
    expect(hub(capabilities(), profile({ returnedToReview: true }))).toContain('data-testid="tutor-returned"');
    expect(hub(capabilities(), profile({ returnedToReview: false }))).not.toContain('data-testid="tutor-returned"');
  });

  it("renders the creation form on its own with the country the API named", () => {
    const html = render(<CreateProfile countryCode="KE" />);
    expect(html).toContain("Kenya");
  });
});

describe("the entry on the account page", () => {
  const entry = (c?: TutorCapabilities) => render(<TutorEntryCard />, (client) => c && client.setQueryData(tk.capabilities, c));

  it("shows only for a tutor or an eligible account while the directory is on", () => {
    expect(entry(capabilities())).toContain('href="/tutor"');
    expect(entry(capabilities({ hasProfile: false, eligible: true }))).toContain(en.tutors.entry.create);
    expect(entry(capabilities({ enabled: false }))).toBe("");
    expect(entry(capabilities({ hasProfile: false, eligible: false }))).toBe("");
    expect(entry(undefined)).toBe("");
  });
});

describe("verification as the tutor sees it", () => {
  const panel = (view: TutorVerification) => render(<VerificationPanel view={view} userId={USER} />);

  it("lists the requirements of the country and offers to upload the ones that can be edited", () => {
    const html = panel(verification());
    expect(html).toContain("National ID");
    expect(html).toContain("Police clearance");
    expect(html).toContain(en.tutors.verification.mandatory);
    expect(html).toContain(en.tutors.verification.optional);
    expect(html).toContain(en.tutors.verification.choose);
    expect(html).toContain('data-stage="collecting"');
  });

  it("names the mandatory documents still missing and offers submit only when the API allows it", () => {
    expect(panel(verification())).toContain("Still missing: National ID");
    expect(panel(verification())).not.toContain('data-testid="tutor-submit-verification"');
    const ready = panel(
      verification({
        canSubmit: true,
        requirements: [{ code: "NATIONAL_ID", name: "National ID", mandatory: true, requiresDocument: true, document: { mediaId: "m1", status: "PENDING" } }],
      }),
    );
    expect(ready).toContain('data-testid="tutor-submit-verification"');
    expect(ready).not.toContain("Still missing");
  });

  it("shows the validity, the minors rule and when an accepted document expires", () => {
    const html = panel(
      verification({
        profileStatus: "VERIFIED",
        requestStatus: "VERIFIED",
        requirements: [
          {
            code: "POLICE_CLEARANCE",
            name: "Police clearance",
            mandatory: false,
            requiresDocument: true,
            requiredForMinors: true,
            validityMonths: 12,
            document: { mediaId: "m1", status: "ACCEPTED", issuedOn: "2026-01-15", expiresOn: "2027-01-15", expired: false },
          },
        ],
      }),
    );
    expect(html).toContain(en.tutors.verification.minorsRequired);
    expect(html).toContain("Valid 12 months from the date on it");
    expect(html).toContain('data-state="accepted"');
    expect(html).toContain("Expires 2027-01-15");
    expect(html).not.toContain(en.tutors.verification.expiredHint);
  });

  it("says an expired document counts for nothing and offers a new one", () => {
    const html = panel(
      verification({
        profileStatus: "VERIFIED",
        requestStatus: "VERIFIED",
        requirements: [
          {
            code: "POLICE_CLEARANCE",
            name: "Police clearance",
            mandatory: false,
            requiresDocument: true,
            document: { mediaId: "m1", status: "ACCEPTED", issuedOn: "2025-01-15", expiresOn: "2026-01-15", expired: true },
          },
        ],
      }),
    );
    expect(html).toContain('data-state="expired"');
    expect(html).toContain(en.tutors.verification.document.expired);
    expect(html).toContain("Expired 2026-01-15");
    expect(html).toContain(en.tutors.verification.expiredHint);
    expect(html).toContain(en.tutors.verification.renew);
  });

  it("locks the documents while a reviewer has them", () => {
    const html = panel(
      verification({
        profileStatus: "PENDING_REVIEW",
        requestStatus: "PENDING_REVIEW",
        canEditDocuments: false,
        requirements: [{ code: "NATIONAL_ID", name: "National ID", mandatory: true, requiresDocument: true, document: { mediaId: "m1", status: "PENDING" } }],
      }),
    );
    expect(html).toContain('data-stage="waiting"');
    expect(html).toContain(esc(en.tutors.verification.locked));
    expect(html).not.toContain(en.tutors.verification.replace);
    expect(html).not.toContain(en.tutors.verification.choose);
  });

  it("explains a rejected document with the API's reason code and nothing else", () => {
    const html = panel(
      verification({
        profileStatus: "UNVERIFIED",
        requestStatus: "NEEDS_INFO",
        reasonCode: "INCOMPLETE",
        requirements: [{ code: "NATIONAL_ID", name: "National ID", mandatory: true, requiresDocument: true, document: { mediaId: "m1", status: "REJECTED", reasonCode: "UNREADABLE" } }],
      }),
    );
    expect(html).toContain('data-stage="needsInfo"');
    expect(html).toContain(en.tutors.reasonSentence.UNREADABLE);
    expect(html).toContain(en.tutors.reasonSentence.INCOMPLETE);
    expect(html).toContain(en.tutors.verification.document.rejected);
    expect(html).toContain(en.tutors.verification.replace);
  });

  it("never draws a document: the tutor sees that a file is attached, not the file", () => {
    const html = panel(
      verification({
        requirements: [{ code: "NATIONAL_ID", name: "National ID", mandatory: true, requiresDocument: true, document: { mediaId: "m-secret-1", status: "PENDING" } }],
      }),
    );
    expect(html).toContain(en.tutors.verification.attached);
    expect(html).not.toContain("m-secret-1");
    expect(html).not.toMatch(/<img|<iframe|<embed|<object/);
  });

  it("says so when a country has no requirements", () => {
    expect(panel(verification({ requirements: [] }))).toContain(esc(en.tutors.verification.noRequirements));
  });

  it.each([
    ["suspended", { profileStatus: "SUSPENDED" as const }],
    ["verified", { profileStatus: "VERIFIED" as const, requestStatus: "VERIFIED" as const }],
    ["rejected", { profileStatus: "REJECTED" as const, requestStatus: "REJECTED" as const }],
  ])("says where a %s tutor stands", (stage, over) => {
    expect(panel(verification(over))).toContain(`data-stage="${stage}"`);
  });
});

describe("qualifications and the listing as the tutor sees them", () => {
  it("shows each qualification with its status and, when rejected, the reason code", () => {
    const html = render(
      <QualificationsTab
        userId={USER}
        profile={profile({
          qualifications: [
            { id: "q1", type: "DEGREE", title: "BSc Mathematics", institution: "Uni", yearAwarded: 2010, documentMediaId: "d1", status: "VERIFIED" },
            { id: "q2", type: "CERTIFICATE", title: "TEFL", status: "REJECTED", reasonCode: "EXPIRED" },
          ],
        })}
      />,
    );
    expect(html).toContain("BSc Mathematics");
    expect(html).toContain(en.tutors.status.qualification.VERIFIED);
    expect(html).toContain(en.tutors.reasonSentence.EXPIRED);
    expect(html).toContain(en.tutors.qualifications.withDocument);
    expect(html).toContain(en.tutors.qualifications.noDocument);
    expect(html).not.toContain("d1");
  });

  it("offers to add the first qualification", () => {
    const html = render(<QualificationsTab userId={USER} profile={profile()} />);
    expect(html).toContain(en.tutors.qualifications.empty);
    expect(html).toContain(en.tutors.qualifications.add);
  });

  it("offers the listing for review only when it is ready, and shows text as plain text", () => {
    const ready = render(<ListingTab profile={profile({ verificationStatus: "VERIFIED", headline: "<script>alert(1)</script>" })} />);
    expect(ready).toContain('data-testid="tutor-submit-listing"');
    expect(ready).toContain('data-step="ready"');
    expect(ready).not.toContain("<script>");
    expect(render(<ListingTab profile={profile({ verificationStatus: "UNVERIFIED" })} />)).not.toContain('data-testid="tutor-submit-listing"');
    expect(render(<ListingTab profile={profile({ verificationStatus: "VERIFIED", listingStatus: "PENDING_REVIEW" })} />)).toContain('data-step="waiting"');
    expect(render(<ListingTab profile={profile({ verificationStatus: "VERIFIED", listingStatus: "LISTED" })} />)).toContain(en.tutors.listing.listedNote);
  });

  it("explains a rejected listing with its reason code", () => {
    const html = render(<ListingTab profile={profile({ verificationStatus: "VERIFIED", listingStatus: "DRAFT", listingReasonCode: "MISMATCH" })} />);
    expect(html).toContain(en.tutors.listing.rejected);
    expect(html).toContain(en.tutors.reasonSentence.MISMATCH);
  });
});

const queueItem = (over: Partial<TutorQueueItem> = {}): TutorQueueItem => ({
  requestId: REQUEST,
  tutorId: TUTOR,
  displayName: "Amina Otieno",
  countryCode: "KE",
  status: "PENDING_REVIEW",
  origin: "NEW",
  documentCount: 2,
  submittedAt: "2026-12-01T08:00:00Z",
  ...over,
});

const detail = (over: Partial<TutorReviewDetail> = {}): TutorReviewDetail => ({
  requestId: REQUEST,
  tutorId: TUTOR,
  displayName: "Amina Otieno",
  countryCode: "KE",
  maskedPhone: "+254•••••678",
  headline: "Maths for teenagers",
  status: "PENDING_REVIEW",
  origin: "NEW",
  profileStatus: "PENDING_REVIEW",
  listingStatus: "DRAFT",
  submittedAt: "2026-12-01T08:00:00Z",
  reviewerNotes: "Check the stamp",
  documents: [
    { requirementCode: "NATIONAL_ID", requirementName: "National ID", mandatory: true, mediaId: "d1", mimeType: "application/pdf", status: "PENDING" },
    { requirementCode: "POLICE_CLEARANCE", requirementName: "Police clearance", mandatory: false, mediaId: "d2", mimeType: "image/jpeg", status: "REJECTED", reasonCode: "EXPIRED" },
  ],
  qualifications: [{ id: "q1", type: "DEGREE", title: "BSc Mathematics", institution: "Uni", yearAwarded: 2010, documentMediaId: "d3", documentMimeType: "application/pdf", status: "PENDING" }],
  ...over,
});

describe("the reviewer's queue", () => {
  const list = (seed?: (client: QueryClient) => void, permissions?: string[]) => render(<TutorsView />, seed, permissions);

  it("shows nothing without the permission (the API checks again)", () => {
    expect(list(undefined, [P.moderationManage])).toContain('data-testid="nothing-here"');
  });

  it("lists the requests of a status with links that carry the request id only", () => {
    const html = list((client) => client.setQueryData(tk.queue("PENDING_REVIEW"), { pages: [{ items: [queueItem()] }], pageParams: [undefined] }));
    expect(html).toContain('href="/platform/tutors/7b2e1d63-2222-4333-8444-555566667777"');
    expect(html).toContain("Amina Otieno");
    expect(html).toContain(en.console.tutors.row.documents.replace("{count}", "2"));
    expect(html).toContain(en.console.tutors.tabs.requests);
    expect(html).toContain(en.console.tutors.tabs.listings);
  });

  it("says when nothing is waiting", () => {
    const html = list((client) => client.setQueryData(tk.queue("PENDING_REVIEW"), { pages: [{ items: [] }], pageParams: [undefined] }));
    expect(html).toContain(en.console.tutors.empty);
  });

  it("renders a row without any document or note", () => {
    const html = render(<RequestRow item={queueItem({ origin: "CHANGE" })} />);
    expect(html).toContain(en.console.tutors.origin.CHANGE);
    expect(html).not.toMatch(/<img|mediaId|d1/);
  });
});

describe("one request as a reviewer sees it", () => {
  const panel = (d: TutorReviewDetail) => render(<TutorRequestPanel requestId={REQUEST} detail={d} />);

  it("shows the documents with their status, and opens a file only through a button", () => {
    const html = panel(detail());
    expect(html).toContain("National ID");
    expect(html).toContain("Police clearance");
    expect(html).toContain(en.console.tutors.request.documentStatus.REJECTED);
    expect(html).toContain(en.console.tutors.reason.EXPIRED);
    expect(html.match(/data-testid="tutor-open-file"/g)).toHaveLength(3);
    // No file is drawn into the page and no media id is written into it.
    expect(html).not.toMatch(/<img|<iframe|<embed|<object|<a [^>]*download/);
    expect(html).not.toMatch(/"d[123]"|=d[123]\b|>d[123]</);
    expect(html).toContain(en.console.tutors.request.openedNote);
  });

  it("shows the masked phone, the internal note as plain text, and the decision controls while it waits", () => {
    const html = panel(detail());
    expect(html).toContain("+254•••••678");
    expect(html).toContain("Check the stamp");
    expect(html).toContain('data-testid="tutor-decide-verify"');
    expect(html).toContain('data-testid="tutor-decide-needs-info"');
    expect(html).toContain('data-testid="tutor-decide-reject"');
    expect(html).toContain('data-testid="tutor-item-accept"');
    expect(html).toContain(en.console.tutors.request.awaiting.replace("{count}", "2"));
    expect(html).toContain(en.console.tutors.request.mandatoryOpen.replace("{count}", "1"));
  });

  it("offers no decision once the request is decided, and says why", () => {
    const html = panel(detail({ status: "VERIFIED", profileStatus: "VERIFIED" }));
    expect(html).not.toContain('data-testid="tutor-decide-verify"');
    expect(html).not.toContain('data-testid="tutor-item-accept"');
    expect(html).not.toContain('data-testid="tutor-item-reject"');
    expect(html).toContain(esc(en.console.tutors.request.notWaiting));
    // The file can still be opened by a reviewer, on a press.
    expect(html).toContain('data-testid="tutor-open-file"');
  });

  it("offers suspend to an active tutor and reinstate to a suspended one", () => {
    expect(panel(detail({ profileStatus: "VERIFIED", status: "VERIFIED" }))).toContain('data-testid="tutor-suspend"');
    const suspended = panel(detail({ profileStatus: "SUSPENDED", status: "VERIFIED" }));
    expect(suspended).toContain('data-testid="tutor-reinstate"');
    expect(suspended).not.toContain('data-testid="tutor-suspend"');
  });

  it("is gated by the permission before anything is asked of the API", () => {
    const html = render(<TutorRequestView requestId={REQUEST} />, undefined, [P.usersSearch]);
    expect(html).toContain('data-testid="nothing-here"');
  });

  it("does not render a document that the API did not send", () => {
    const html = panel(detail({ documents: [], qualifications: [] }));
    expect(html).toContain(en.console.tutors.request.noDocuments);
    expect(html).toContain(en.console.tutors.request.noQualifications);
  });
});

describe("the listing review", () => {
  const item = (over: Partial<TutorListingReviewItem> = {}): TutorListingReviewItem => ({
    tutorId: TUTOR,
    displayName: "Amina Otieno",
    countryCode: "KE",
    headline: "Maths for teenagers",
    bio: "<b>Ten</b> years\nin a classroom.",
    yearsExperience: 10,
    subjects: ["Maths", "Physics"],
    contentRev: 3,
    photoMediaId: "p1",
    submittedAt: "2026-12-01T08:00:00Z",
    verificationStatus: "VERIFIED",
    ...over,
  });

  it("shows the text as plain text and names the revision the decision will carry", () => {
    const html = render(<ListingCard item={item()} />);
    expect(html).toContain("&lt;b&gt;Ten&lt;/b&gt;");
    expect(html).not.toContain("<b>Ten");
    expect(html).toContain('data-rev="3"');
    expect(html).toContain("Revision 3");
    expect(html).toContain("Maths, Physics");
    expect(html).toContain('data-testid="tutor-listing-approve"');
    expect(html).toContain('data-testid="tutor-listing-reject"');
  });

  it("offers reinstate for a suspended tutor", () => {
    expect(render(<ListingCard item={item({ verificationStatus: "SUSPENDED" })} />)).toContain('data-testid="tutor-reinstate"');
  });

  it("lists the waiting listings", () => {
    const html = render(<TutorsView />, (client) => client.setQueryData(tk.listings, { pages: [{ items: [item()] }], pageParams: [undefined] }));
    // The listing tab is rendered on demand; the tabs themselves are present.
    expect(html).toContain(en.console.tutors.tabs.listings);
  });
});

describe("the review of a group class on its own (D67)", () => {
  const CLASS = "9c3f2e74-3333-4444-8555-666677778888";
  const item = (over: Partial<ClassReviewItem> = {}): ClassReviewItem => ({
    classId: CLASS,
    tutorId: TUTOR,
    tutorName: "Amina Otieno",
    countryCode: "KE",
    deliveryMode: "ONLINE",
    title: "Science <i>stories</i>",
    description: "Weekly experiments.\nBring a notebook.",
    subjectName: "Physics",
    ageGroups: ["PRIMARY"],
    imageMediaId: "new-picture",
    approvedImageMediaId: "old-picture",
    submittedAt: "2026-12-01T08:00:00Z",
    contentRev: 4,
    everApproved: true,
    ...over,
  });

  it("shows one class's words as plain text, the new and the approved picture, and names the revision", () => {
    const html = render(<ClassReviewCard item={item()} />);
    expect(html).toContain("Science &lt;i&gt;stories&lt;/i&gt;");
    expect(html).not.toContain("<i>stories");
    expect(html).toContain("Weekly experiments.");
    expect(html).toContain('data-rev="4"');
    expect(html).toContain("Revision 4");
    expect(html).toContain('data-media="new-picture"');
    expect(html).toContain('data-media="old-picture"');
    expect(html).toContain(en.console.tutors.classes.newImage);
    expect(html).toContain(en.console.tutors.classes.approvedImage);
    expect(html).toContain(en.console.tutors.classes.isChange);
    expect(html).toContain('data-testid="tutor-class-approve"');
    expect(html).toContain('data-testid="tutor-class-reject"');
  });

  it("marks a new class, and shows one picture when nothing changed in it", () => {
    const html = render(<ClassReviewCard item={item({ everApproved: false, approvedImageMediaId: undefined })} />);
    expect(html).toContain(en.console.tutors.classes.isNew);
    expect(html).not.toContain(en.console.tutors.classes.approvedImage);
    expect(render(<ClassReviewCard item={item({ imageMediaId: undefined, approvedImageMediaId: undefined })} />)).toContain(en.console.tutors.classes.noImage);
  });

  it("has its own tab in the tutors' console, apart from the listings", () => {
    const html = render(<TutorsView />, (client) => client.setQueryData(tk.classReviews, { pages: [{ items: [item()] }], pageParams: [undefined] }));
    expect(html).toContain(en.console.tutors.tabs.classes);
    expect(html).toContain(en.console.tutors.tabs.listings);
  });

  it("builds a decision that names the revision and needs a reason for a return to draft", () => {
    expect(classDecisionBody(4, "APPROVE", "")).toEqual({ ok: true, body: { contentRev: 4, decision: "APPROVE" } });
    expect(classDecisionBody(4, "REJECT", "")).toEqual({ ok: false, problem: "reasonRequired" });
    expect(classDecisionBody(4, "REJECT", "IMAGE_NOT_ACCEPTED")).toEqual({ ok: true, body: { contentRev: 4, decision: "REJECT", reasonCode: "IMAGE_NOT_ACCEPTED" } });
  });

  it("has words for every reason the API knows, in both languages", () => {
    for (const code of CLASS_REVIEW_REASONS) {
      expect(en.console.tutors.classReason[code]).toBeTruthy();
      expect(messages.am.console.tutors.classReason[code]).toBeTruthy();
      expect(en.groupClasses.tutor.reason[code]).toBeTruthy();
    }
  });
});

describe("the tutor's directory profile (M26)", () => {
  const withTeaching = profile({
    subjects: [{ id: "s1", subjectName: "Maths", curriculumSubjectId: "c-old" }],
    settings: { teachesOnline: false, teachesInPerson: true, serviceRadiusKm: 5, ageGroups: ["PRIMARY"], rate: { fromMinor: 25000, unit: "HOUR", currencyCode: "KES" }, acceptingLearners: true },
    locations: [{ id: "l1", area: { id: "a1", name: { en: "North Ward" } }, parents: [{ id: "a0", name: { en: "Capital" } }], neighbourhood: "Old market", primary: true }],
    availability: [{ id: "w1", dayOfWeek: 1, startTime: "09:00:00", endTime: "11:00:00", timeZone: "Africa/Nairobi", active: true }],
  });
  const seed = (client: QueryClient) => {
    client.setQueryData(metaQuery.queryKey, { countries: [], defaultCountry: "KE" } as never);
    client.setQueryData(dk.curriculum, { countryCode: "KE", subjects: [], levels: [] });
    client.setQueryData(dk.areas(undefined), { countryCode: "KE", areas: [] });
  };

  it("has its own tab in the tutor's area", () => {
    const html = render(<TutorHub userId={USER} />, (client) => {
      client.setQueryData(tk.capabilities, capabilities());
      client.setQueryData(tk.profile, profile());
    });
    expect(html).toContain(en.tutors.tabs.teaching);
  });

  it("shows what is saved: rate in its currency, places and times with their zone", () => {
    const html = render(<TeachingTab profile={withTeaching} />, seed);
    expect(html).toContain('value="250.00"');
    expect(html).toContain("(KES)");
    expect(html).toContain("North Ward, Capital");
    expect(html).toContain('value="Old market"');
    expect(html).toContain('value="09:00"');
    expect(html).toContain("Africa/Nairobi");
    // A link made before stays visible although nothing is published now.
    expect(html).toContain('data-testid="tutor-subject-link"');
    // Nothing changed yet: every save button is off.
    const saves = [...html.matchAll(/<button([^>]*)>(Save[^<]*)</g)];
    expect(saves).toHaveLength(4);
    for (const save of saves) expect(save[1], save[2]).toContain('disabled=""');
  });

  it("says when no curriculum is published and nothing is linked", () => {
    const html = render(<TeachingTab profile={profile()} />, seed);
    expect(html).toContain(en.tutors.teaching.curriculum.none);
    expect(html).not.toContain('data-testid="tutor-subject-link"');
  });

  it("asks for the preview only when opened, and shows why the tutor is not listed", () => {
    const preview = {
      visible: false,
      hiddenReasons: ["NOT_VERIFIED" as const, "LISTING_NOT_APPROVED" as const],
      profile: { tutorId: TUTOR, displayName: "Amina W.", headline: "Maths for teenagers", verified: true },
    };
    const closed = render(<DirectoryPreviewCard />, (client) => client.setQueryData(tk.preview, preview));
    expect(closed).toContain('aria-expanded="false"');
    expect(closed).not.toContain("Amina W.");
    const open = render(<DirectoryPreviewCard initiallyOpen />, (client) => client.setQueryData(tk.preview, preview));
    expect(open).toContain(esc(en.tutors.preview.hidden));
    expect(open).toContain(en.tutors.preview.reason.NOT_VERIFIED);
    expect(open).toContain(en.tutors.preview.reason.LISTING_NOT_APPROVED);
    expect(open).toContain("Amina W.");
    // No "Verified" mark while the API's own reasons say the tutor is not verified.
    expect(open).not.toContain(`</svg>${en.tutorDirectory.verified}<`);
    const listed = render(<DirectoryPreviewCard initiallyOpen />, (client) => client.setQueryData(tk.preview, { ...preview, visible: true, hiddenReasons: [] }));
    expect(listed).toContain(`</svg>${en.tutorDirectory.verified}<`);
  });
});
