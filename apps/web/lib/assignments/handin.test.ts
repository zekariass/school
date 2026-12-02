import { describe, expect, it } from "vitest";
import { createOpTracker, emptyHandIn, fileFieldKind, handInFromDraft, handInProblems, toBody, type HandInIntent } from "./handin";
import type { Submission } from "./types";

const intent = (over: Partial<HandInIntent> = {}): HandInIntent => ({ assignmentId: "a1", studentId: "", text: "My answer", mediaIds: [], mode: "SUBMIT", ...over });
const ids = () => {
  let n = 0;
  return () => `op-${++n}`;
};

describe("one hand-in is one operation", () => {
  it("keeps the same clientOpId while the same hand-in is retried", () => {
    const tracker = createOpTracker(ids());
    const first = tracker.begin(intent());
    expect(tracker.begin(intent()).clientOpId).toBe(first.clientOpId);
    expect(tracker.begin(intent({ text: "  My answer  " })).clientOpId).toBe(first.clientOpId);
  });

  it("starts a new operation for a different hand-in", () => {
    const tracker = createOpTracker(ids());
    const first = tracker.begin(intent());
    expect(tracker.begin(intent({ text: "Another" })).clientOpId).not.toBe(first.clientOpId);
    expect(tracker.begin(intent({ mode: "DRAFT", text: "Another" })).clientOpId).not.toBe(first.clientOpId);
  });

  it("starts a new operation after one that worked", () => {
    const tracker = createOpTracker(ids());
    const first = tracker.begin(intent());
    tracker.succeeded();
    expect(tracker.begin(intent()).clientOpId).not.toBe(first.clientOpId);
  });

  it("tells a different child apart", () => {
    const tracker = createOpTracker(ids());
    expect(tracker.begin(intent({ studentId: "k1" })).clientOpId).not.toBe(tracker.begin(intent({ studentId: "k2" })).clientOpId);
  });
});

describe("the request body", () => {
  it("names the child only for a guardian and leaves out empty text", () => {
    expect(toBody(intent({ studentId: "k1", text: "  " }), "op")).toEqual({ studentId: "k1", clientOpId: "op", mediaIds: [], mode: "SUBMIT" });
    expect(toBody(intent(), "op")).toEqual({ clientOpId: "op", textContent: "My answer", mediaIds: [], mode: "SUBMIT" });
  });
});

describe("what is wrong with a hand-in before it is sent", () => {
  const textOnly = { submissionTypes: ["TEXT" as const] };

  it("refuses an empty hand-in only when handing in, not when saving a draft", () => {
    expect(handInProblems(textOnly, { text: "  ", files: [] }, true)).toEqual(["empty"]);
    expect(handInProblems(textOnly, { text: "", files: [] }, false)).toEqual([]);
  });

  it("refuses work the assignment does not take", () => {
    expect(handInProblems(textOnly, { text: "", files: [{}] }, true)).toContain("typeNotAccepted");
    expect(handInProblems({ submissionTypes: ["PHOTO"] }, { text: "words", files: [{}] }, true)).toContain("typeNotAccepted");
  });

  it("checks the sizes", () => {
    expect(handInProblems(textOnly, { text: "x".repeat(20001), files: [] }, true)).toContain("textTooLong");
    expect(handInProblems({ submissionTypes: ["PHOTO"] }, { text: "", files: Array.from({ length: 11 }, () => ({})) }, true)).toContain("tooManyFiles");
  });
});

describe("the editor's starting point", () => {
  it("is empty without a draft and the draft's own text and files with one", () => {
    expect(handInFromDraft(undefined)).toEqual(emptyHandIn());
    const draft = { textContent: "half done", files: [{ mediaId: "m", kind: "IMAGE" }] } as unknown as Submission;
    expect(handInFromDraft(draft)).toEqual({ text: "half done", files: [{ mediaId: "m", kind: "IMAGE" }] });
  });

  it("names the kind of file the field offers", () => {
    expect(fileFieldKind(["TEXT"])).toBeNull();
    expect(fileFieldKind(["PHOTO"])).toBe("photo");
    expect(fileFieldKind(["FILE"])).toBe("file");
    expect(fileFieldKind(["TEXT", "PHOTO", "FILE"])).toBe("both");
  });
});
