import { describe, expect, it } from "vitest";
import { ApiRequestError } from "@/lib/api-error";
import type { InquiryCapabilities, InquiryMessage, InquirySummary, InquiryView } from "./types";
import {
  ageBandsFor,
  afterSent,
  charsLeft,
  checkCaseReason,
  checkStart,
  closedNote,
  counterpartLabel,
  inboxSides,
  inquiryGate,
  inquiryState,
  isDraftNotice,
  messageText,
  newSendDraft,
  newStartDraft,
  orderedMessages,
  pausedListing,
  prepareSend,
  sendProblem,
  showsContact,
  showsInquiryEntry,
  subjectChoices,
  withRole,
} from "./view";

const NOTICE = { versionId: "11111111-1111-4111-8111-111111111111", versionLabel: "2026-12-draft", languageCode: "en", title: "Before you contact a tutor", content: "Notice text" };
const caps = (over: Partial<InquiryCapabilities> = {}): InquiryCapabilities => ({
  mayInquire: true,
  isTutor: false,
  familyNotice: NOTICE,
  dailyNewInquiries: 5,
  firstMessageMaxChars: 1000,
  ageBands: ["PRIMARY", "LOWER_SECONDARY", "UPPER_SECONDARY", "ADULT"],
  ...over,
});
const TUTOR = "22222222-2222-4222-8222-222222222222";
let n = 0;
const ids = () => `00000000-0000-4000-8000-${String(++n).padStart(12, "0")}`;

describe("who sees the inquiries", () => {
  it("shows nothing for a 404 and one sentence for a person who has no side", () => {
    expect(inquiryGate(undefined)).toBe("loading");
    expect(inquiryGate(undefined, new ApiRequestError(500))).toBe("error");
    expect(inquiryGate(undefined, new ApiRequestError(404))).toBe("hidden");
    // A 404 wins over an answer still in memory: the person is no longer allowed.
    expect(inquiryGate(caps(), new ApiRequestError(404))).toBe("hidden");
    expect(inquiryGate(caps({ mayInquire: false, isTutor: false }))).toBe("closed");
    expect(inquiryGate(caps({ mayInquire: false, isTutor: true }))).toBe("open");
    expect(inquiryGate(caps())).toBe("open");
  });

  it("offers a way in only when the API gives this person a side", () => {
    expect(showsInquiryEntry(undefined)).toBe(false);
    expect(showsInquiryEntry(caps({ mayInquire: false }))).toBe(false);
    expect(showsInquiryEntry(caps())).toBe(true);
    expect(showsInquiryEntry(caps({ mayInquire: false, isTutor: true }))).toBe(true);
    expect(inboxSides(caps())).toEqual(["INQUIRER"]);
    expect(inboxSides(caps({ mayInquire: false, isTutor: true }))).toEqual(["TUTOR"]);
    expect(inboxSides(caps({ isTutor: true }))).toEqual(["INQUIRER", "TUTOR"]);
    expect(inboxSides(undefined)).toEqual([]);
  });

  it("draws Contact only for an adult the API lets start one, and a sentence for a paused tutor", () => {
    const open = { settings: { acceptingLearners: true } };
    const paused = { settings: { acceptingLearners: false } };
    expect(showsContact(caps(), open)).toBe(true);
    expect(showsContact(caps(), { settings: {} })).toBe(true);
    expect(showsContact(caps(), paused)).toBe(false);
    expect(pausedListing(caps(), paused)).toBe(true);
    expect(pausedListing(caps(), open)).toBe(false);
    expect(showsContact(caps({ mayInquire: false }), open)).toBe(false);
    expect(showsContact(caps({ isTutor: true }), open)).toBe(false);
    expect(showsContact(undefined, open)).toBe(false);
    expect(pausedListing(caps({ mayInquire: false }), paused)).toBe(false);
  });
});

describe("the first message", () => {
  it("offers a child's age bands to a parent and ADULT only to a learner", () => {
    expect(ageBandsFor("PARENT", caps().ageBands)).toEqual(["PRIMARY", "LOWER_SECONDARY", "UPPER_SECONDARY"]);
    expect(ageBandsFor("LEARNER", caps().ageBands)).toEqual(["ADULT"]);
    expect(ageBandsFor("PARENT", ["PRIMARY"])).toEqual(["PRIMARY"]);
    const learner = withRole(newStartDraft(ids), "LEARNER", caps().ageBands);
    expect(learner.ageBand).toBe("ADULT");
    const back = withRole({ ...learner, ageBand: "ADULT" }, "PARENT", caps().ageBands);
    expect(back.ageBand).toBe("");
    expect(withRole({ ...newStartDraft(ids), ageBand: "PRIMARY" }, "PARENT", caps().ageBands).ageBand).toBe("PRIMARY");
  });

  it("takes the subjects of the tutor's own listing, each once", () => {
    expect(subjectChoices({ subjects: [{ name: "Maths" }, { name: " Maths " }, { name: "English" }, { name: "" }] })).toEqual(["Maths", "English"]);
    expect(subjectChoices(undefined)).toEqual([]);
  });

  it("keeps the form's own checks to what the person can fix", () => {
    const base = { ...newStartDraft(ids), ageBand: "PRIMARY" as const, body: "Hello", noticeSeenVersionId: NOTICE.versionId };
    expect(checkStart({ ...base, noticeSeenVersionId: null }, TUTOR, caps())).toEqual({ ok: false, problem: "noticeUnseen" });
    expect(checkStart(base, TUTOR, caps({ familyNotice: undefined }))).toEqual({ ok: false, problem: "noNotice" });
    expect(checkStart({ ...base, ageBand: "" }, TUTOR, caps())).toEqual({ ok: false, problem: "ageBand" });
    expect(checkStart({ ...base, body: "   " }, TUTOR, caps())).toEqual({ ok: false, problem: "empty" });
    expect(checkStart({ ...base, body: "x".repeat(1001) }, TUTOR, caps())).toEqual({ ok: false, problem: "tooLong" });
    // The limit is the API's, counted in characters a person sees.
    expect(checkStart({ ...base, body: "ሰ".repeat(1000) }, TUTOR, caps()).ok).toBe(true);
    expect(checkStart({ ...base, body: "x".repeat(21) }, TUTOR, caps({ firstMessageMaxChars: 20 }))).toEqual({ ok: false, problem: "tooLong" });
    expect(charsLeft("  abc ", 10)).toBe(7);
  });

  it("counts the tick only for the notice version that is in force", () => {
    const base = { ...newStartDraft(ids), ageBand: "PRIMARY" as const, body: "Hello", noticeSeenVersionId: NOTICE.versionId };
    const newer = caps({ familyNotice: { ...NOTICE, versionId: "99999999-9999-4999-8999-999999999999" } });
    // The version changed after the person ticked (a refetch while the dialog was open): the tick no longer counts.
    expect(checkStart(base, TUTOR, newer)).toEqual({ ok: false, problem: "noticeUnseen" });
    const ticked = checkStart({ ...base, noticeSeenVersionId: "99999999-9999-4999-8999-999999999999" }, TUTOR, newer);
    expect(ticked.ok && ticked.request.familyNoticeVersionId).toBe("99999999-9999-4999-8999-999999999999");
    // A tick on another version is another request: the id is renewed.
    const first = checkStart(base, TUTOR, caps(), ids);
    if (!first.ok) throw new Error("unexpected");
    const again = checkStart({ ...first.draft, noticeSeenVersionId: "99999999-9999-4999-8999-999999999999" }, TUTOR, newer, ids);
    if (!again.ok) throw new Error("unexpected");
    expect(again.request.clientRequestId).not.toBe(first.request.clientRequestId);
  });

  it("sends the notice version, the role, the band and a subject, never a name", () => {
    const draft = { ...newStartDraft(ids), ageBand: "LOWER_SECONDARY" as const, subject: "Maths", body: " Hello tutor ", noticeSeenVersionId: NOTICE.versionId };
    const check = checkStart(draft, TUTOR, caps());
    expect(check.ok).toBe(true);
    if (!check.ok) return;
    expect(Object.keys(check.request).sort()).toEqual(["ageBand", "body", "clientRequestId", "familyNoticeVersionId", "inquirerRole", "subjectName", "tutorId"]);
    expect(check.request).toMatchObject({ tutorId: TUTOR, inquirerRole: "PARENT", ageBand: "LOWER_SECONDARY", subjectName: "Maths", body: "Hello tutor", familyNoticeVersionId: NOTICE.versionId });
    const none = checkStart({ ...draft, subject: "" }, TUTOR, caps());
    expect(none.ok && "subjectName" in none.request).toBe(false);
  });

  it("keeps the request id for a retry of the same content and renews it when the content changed", () => {
    const draft = { ...newStartDraft(ids), ageBand: "PRIMARY" as const, body: "Hello", noticeSeenVersionId: NOTICE.versionId };
    const first = checkStart(draft, TUTOR, caps(), ids);
    if (!first.ok) throw new Error("unexpected");
    const retry = checkStart(first.draft, TUTOR, caps(), ids);
    if (!retry.ok) throw new Error("unexpected");
    expect(retry.request.clientRequestId).toBe(first.request.clientRequestId);
    const edited = checkStart({ ...retry.draft, body: "Hello again" }, TUTOR, caps(), ids);
    if (!edited.ok) throw new Error("unexpected");
    expect(edited.request.clientRequestId).not.toBe(first.request.clientRequestId);
  });
});

const summary = (over: Partial<InquirySummary> = {}): InquirySummary => ({
  id: "33333333-3333-4333-8333-333333333333",
  conversationId: "44444444-4444-4444-8444-444444444444",
  myRole: "INQUIRER",
  status: "OPEN",
  inquirerRole: "PARENT",
  ageBand: "PRIMARY",
  counterpart: { role: "TUTOR", tutorId: TUTOR, displayName: "Amina W." },
  unread: 0,
  createdAt: "2026-12-01T00:00:00Z",
  ...over,
});
const view = (over: Partial<InquiryView> = {}, s: Partial<InquirySummary> = {}): InquiryView => ({ summary: summary(s), canPost: true, canClose: true, canBlock: true, contactNoticeCount: 0, ...over });

describe("a conversation", () => {
  it("is open, read-only (the API says the caller cannot post now) or closed", () => {
    expect(inquiryState(view())).toBe("open");
    expect(inquiryState(view({ canPost: false }))).toBe("readOnly");
    expect(inquiryState(view({ canPost: false }, { status: "CLOSED" }))).toBe("closed");
    expect(inquiryState(view({ canPost: true }, { status: "BLOCKED" }))).toBe("closed");
    expect(inquiryState(view({}, { status: "REPLIED" }))).toBe("open");
  });

  it("says only what the person did themselves when it is closed", () => {
    expect(closedNote({ myRole: "INQUIRER", closedReason: "INQUIRER" })).toBe("closedByYou");
    expect(closedNote({ myRole: "TUTOR", closedReason: "TUTOR" })).toBe("closedByYou");
    // The other side closed it, the tutor was suspended, or the person was blocked (no reason is sent): all just "closed".
    expect(closedNote({ myRole: "INQUIRER", closedReason: "TUTOR" })).toBe("closed");
    expect(closedNote({ myRole: "INQUIRER", closedReason: "LISTING_SUSPENDED" })).toBe("closed");
    expect(closedNote({ myRole: "INQUIRER" })).toBe("closed");
    expect(closedNote({ myRole: "TUTOR", closedReason: "BLOCKED" })).toBe("blockedByYou");
    expect(closedNote({ myRole: "INQUIRER", closedReason: "INACTIVE" })).toBe("closedInactive");
  });

  it("names the tutor for a family and only a role for a tutor", () => {
    expect(counterpartLabel(summary())).toEqual({ kind: "tutor", name: "Amina W." });
    expect(counterpartLabel(summary({ myRole: "TUTOR", counterpart: { role: "PARENT" } }))).toEqual({ kind: "role", role: "PARENT" });
    expect(counterpartLabel(summary({ myRole: "TUTOR", inquirerRole: "LEARNER", counterpart: { role: "LEARNER" } }))).toEqual({ kind: "role", role: "LEARNER" });
  });

  it("orders pages the API sends newest first into a conversation, once each", () => {
    const m = (id: string): InquiryMessage => ({ id, mine: false, senderRole: "TUTOR", status: "SENT", sentAt: "2026-12-01T00:00:00Z", safetyNotice: false, noticeKinds: [] });
    const pages = [{ items: [m("d"), m("c")], nextCursor: "x" }, { items: [m("c"), m("b"), m("a")] }];
    expect(orderedMessages(pages).map((x) => x.id)).toEqual(["a", "b", "c", "d"]);
    expect(orderedMessages(undefined)).toEqual([]);
  });

  it("shows a message as plain text and a hidden one as nothing", () => {
    expect(messageText({ status: "SENT", body: "Call me <b>now</b>‮ https://example.test" })).toBe("Call me <b>now</b> https://example.test");
    expect(messageText({ status: "HIDDEN", body: "secret" })).toBeNull();
    expect(messageText({ status: "SENT" })).toBeNull();
  });

  it("marks a draft notice by the API's own version label", () => {
    expect(isDraftNotice(NOTICE)).toBe(true);
    expect(isDraftNotice({ versionLabel: "2027-01" })).toBe(false);
    expect(isDraftNotice(undefined)).toBe(false);
  });
});

describe("writing a later message", () => {
  it("rejects only an empty or an overlong text and keeps the id for a retry of the same text", () => {
    expect(sendProblem("  ")).toBe("empty");
    expect(sendProblem("x".repeat(2001))).toBe("tooLong");
    expect(sendProblem("hello")).toBeNull();
    const first = prepareSend({ ...newSendDraft(ids), text: " hi " }, ids);
    expect(first.request.body).toBe("hi");
    const retry = prepareSend({ ...first.draft, text: "hi" }, ids);
    expect(retry.request.clientMessageId).toBe(first.request.clientMessageId);
    const changed = prepareSend({ ...retry.draft, text: "hi there" }, ids);
    expect(changed.request.clientMessageId).not.toBe(first.request.clientMessageId);
    expect(afterSent(ids).text).toBe("");
    expect(afterSent(ids).attempt).toBeNull();
  });
});

describe("the moderator's reason", () => {
  it("needs 10 to 300 characters", () => {
    expect(checkCaseReason("too short")).toEqual({ ok: false, problem: "short" });
    expect(checkCaseReason("  a reason that is long enough  ")).toEqual({ ok: true, reason: "a reason that is long enough" });
    expect(checkCaseReason("x".repeat(301))).toEqual({ ok: false, problem: "long" });
  });
});
