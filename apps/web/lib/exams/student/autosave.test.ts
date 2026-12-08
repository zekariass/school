import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { ApiRequestError } from "@/lib/api-error";
import type { QuizAnswer } from "@/lib/quizzes/types";
import { DEADLINE_MARGIN_MS, DETACHED_MAX_FAILURES, MAX_CATCH_UPS, MIN_RETRY_GAP_MS, SIGNED_OUT_RETRY_MS, SAVE_DELAY_MS, SequencedAutosave, type SaveStatus, type SequencedRequest } from "./autosave";
import { classifySaveFailure } from "./errors";
import type { ExamSaved } from "./types";

const saved = (sequence: number, over: Partial<ExamSaved> = {}): ExamSaved => ({ saved: 1, replayed: false, lastSequence: sequence, serverTime: "2026-03-01T08:00:00Z", ...over });
const problem = (status: number, code: string, retryAfter?: number) => new ApiRequestError(status, { code, status, title: code, detail: `detail of ${code}` } as never, retryAfter);
const entry = (questionId: string, text: string) => ({ questionId, answer: { text } });

function setup(over: { left?: () => number | null; lastSequence?: number } = {}) {
  const sent: SequencedRequest[] = [];
  const statuses: SaveStatus[] = [];
  const replies: ((request: SequencedRequest) => Promise<ExamSaved>)[] = [];
  const school = new Map<string, QuizAnswer | undefined>();
  const events = { replaced: [] as string[][], closed: [] as boolean[], device: 0, signedOut: 0, changed: 0, reads: [] as string[][] };
  const autosave = new SequencedAutosave({
    lastSequence: over.lastSequence ?? 0,
    timeLeftMs: over.left ?? (() => null),
    send: (request) => {
      sent.push(structuredClone(request));
      return (replies.shift() ?? ((r) => Promise.resolve(saved(r.sequence))))(request);
    },
    readSchool: async (ids) => {
      events.reads.push(ids);
      return new Map(ids.map((id) => [id, school.get(id)]));
    },
    classify: (error) => classifySaveFailure(error, "failed"),
    onStatus: (status) => statuses.push(status),
    onSaved: () => undefined,
    onReplaced: (ids) => events.replaced.push(ids),
    onClosed: (unavailable) => events.closed.push(unavailable),
    onDeviceChanged: () => (events.device += 1),
    onSignedOut: () => (events.signedOut += 1),
    onAttemptChanged: () => (events.changed += 1),
  });
  const fail = (error: unknown) => replies.push(() => Promise.reject(error));
  const replay = (lastSequence: number) => replies.push(() => Promise.resolve(saved(lastSequence, { saved: 0, replayed: true })));
  return { autosave, sent, statuses, replies, school, events, fail, replay };
}

// A timer of 0 ms set while another runs fires a tick later with fake timers.
const advance = (ms: number) => vi.advanceTimersByTimeAsync(ms || 5);

beforeEach(() => vi.useFakeTimers());
afterEach(() => vi.useRealTimers());

describe("the sequence", () => {
  it("starts above the session's last one, grows with each request and sends one at a time", async () => {
    const t = setup({ lastSequence: 4 });
    t.autosave.set(entry("a", "1"));
    t.autosave.set(entry("a", "12"));
    await advance(SAVE_DELAY_MS);
    t.autosave.set(entry("b", "x"));
    await advance(SAVE_DELAY_MS);
    expect(t.sent.map((r) => r.sequence)).toEqual([5, 6]);
    expect(t.sent[0]!.answers).toEqual([entry("a", "12")]);
    expect(t.statuses.at(-1)).toBe("saved");
    expect(t.autosave.unsaved()).toBe(false);
  });

  it("sends a request without a definitive answer again unchanged, with the same number; newer answers wait", async () => {
    const t = setup();
    t.fail(new TypeError("offline"));
    t.autosave.set(entry("a", "1"));
    await advance(SAVE_DELAY_MS);
    t.autosave.set(entry("a", "2"));
    expect(t.statuses.at(-1)).toBe("retrying");
    await advance(2000);
    await advance(SAVE_DELAY_MS);
    expect(t.sent.map((r) => [r.sequence, r.answers[0]!.answer?.text])).toEqual([
      [1, "1"],
      [1, "1"],
      [2, "2"],
    ]);
  });
});

describe("a replayed answer", () => {
  it("is never counted as saved: the school is read, and what it does not have goes again under the next number", async () => {
    const t = setup();
    t.autosave.noteRead(["a"], []);
    t.replay(7);
    t.autosave.set(entry("a", "mine"));
    await advance(SAVE_DELAY_MS);
    await advance(0);
    expect(t.events.reads).toEqual([["a"]]);
    expect(t.sent.map((r) => r.sequence)).toEqual([1, 8]);
    expect(t.statuses.indexOf("saved")).toBe(t.statuses.length - 1);
    expect(t.statuses.filter((s) => s === "saved")).toHaveLength(1);
  });

  it("does not send over an answer the school got from elsewhere", async () => {
    const t = setup();
    t.autosave.noteRead(["a"], []);
    t.school.set("a", { text: "theirs" });
    t.replay(3);
    t.autosave.set(entry("a", "mine"));
    await advance(SAVE_DELAY_MS);
    await advance(0);
    expect(t.sent).toHaveLength(1);
    expect(t.events.replaced).toEqual([["a"]]);
    expect(t.autosave.unsaved()).toBe(false);
  });

  it("knows its own earlier sending: a newer edit still goes, the same value is not sent twice", async () => {
    const t = setup();
    t.school.set("a", { text: "first" });
    let release!: () => void;
    t.replies.push(() => new Promise((resolve) => (release = () => resolve(saved(1, { replayed: true, saved: 0 })))));
    t.autosave.set(entry("a", "first"));
    await advance(SAVE_DELAY_MS);
    t.autosave.set(entry("a", "second"));
    release();
    await advance(0);
    expect(t.sent.map((r) => r.answers[0]!.answer?.text)).toEqual(["first", "second"]);
    expect(t.events.replaced).toEqual([]);

    const same = setup();
    same.school.set("a", { text: "first" });
    same.replay(1);
    same.autosave.set(entry("a", "first"));
    await advance(SAVE_DELAY_MS);
    await advance(0);
    expect(same.sent).toHaveLength(1);
    expect(same.statuses.at(-1)).toBe("saved");
  });

  it("gives up after a few in a row until asked again", async () => {
    const t = setup();
    t.autosave.noteRead(["a"], []);
    for (let i = 0; i <= MAX_CATCH_UPS; i++) t.replay(100 + i * 10);
    t.autosave.set(entry("a", "mine"));
    await advance(SAVE_DELAY_MS);
    await advance(0);
    await advance(60_000);
    expect(t.sent).toHaveLength(MAX_CATCH_UPS + 1);
    expect(t.statuses.at(-1)).toBe("failed");
    expect(t.autosave.unsaved()).toBe(true);
    await expect(t.autosave.flush({ now: true })).resolves.toBe(true);
  });
});

describe("typing", () => {
  it("is saved even without a pause, and at once in the last moments", async () => {
    const t = setup();
    for (let i = 0; i < 12; i++) {
      t.autosave.set(entry("a", "x".repeat(i + 1)));
      await advance(1000);
    }
    expect(t.sent).toHaveLength(1);

    const late = setup({ left: () => 3000 });
    late.autosave.set(entry("a", "1"));
    await advance(0);
    expect(late.sent).toHaveLength(1);
  });
});

describe("the end of the time", () => {
  it("never lets a backoff or a Retry-After run past the deadline", async () => {
    const t = setup({ left: () => 3000 });
    t.fail(problem(429, "rate_limit.exceeded", 120));
    t.autosave.set(entry("a", "1"));
    await advance(SAVE_DELAY_MS);
    await advance(3000 - DEADLINE_MARGIN_MS);
    expect(t.sent).toHaveLength(2);
  });

  it("retries before the deadline even without a grace, and not in a burst", async () => {
    let left = 9000;
    const times: number[] = [];
    const t = setup({ left: () => left });
    for (let i = 0; i < 30; i++) {
      t.replies.push(() => {
        times.push(left);
        return Promise.reject(new TypeError("offline"));
      });
    }
    t.autosave.set(entry("a", "1"));
    while (left > 0) {
      left -= 100;
      await vi.advanceTimersByTimeAsync(100);
    }
    const inTime = times.filter((value) => value > 0);
    expect(inTime.at(-1)).toBeLessThanOrEqual(DEADLINE_MARGIN_MS);
    expect(inTime.at(-1)).toBeGreaterThan(0);
    expect(inTime.length).toBeLessThanOrEqual(10);
    for (let i = 1; i < inTime.length; i++) expect(inTime[i - 1]! - inTime[i]!).toBeGreaterThanOrEqual(MIN_RETRY_GAP_MS);
  });

  it("keeps a pending wait unless asked to send now", async () => {
    const t = setup();
    t.fail(problem(429, "rate_limit.exceeded", 20));
    t.autosave.set(entry("a", "1"));
    await advance(SAVE_DELAY_MS);
    t.autosave.set(entry("b", "2"));
    t.autosave.resume();
    await expect(t.autosave.flush()).resolves.toBe(false);
    expect(t.sent).toHaveLength(1);
    await expect(t.autosave.flush({ now: true })).resolves.toBe(true);
    expect(t.sent.map((r) => r.sequence)).toEqual([1, 1, 2]);
  });
});

describe("another device, a closed attempt, a refusal", () => {
  it("stops on another device and, after taking back, sends only what the school has not changed", async () => {
    const t = setup();
    t.autosave.noteRead(["a", "b", "c"], [{ questionId: "c", answer: { text: "old" } }]);
    t.fail(problem(409, "exam.device_changed"));
    t.autosave.set(entry("a", "mine a"));
    t.autosave.set(entry("b", "mine b"));
    t.autosave.set(entry("c", "mine c"));
    await advance(SAVE_DELAY_MS);
    await advance(60_000);
    expect(t.events.device).toBe(1);
    expect(t.sent).toHaveLength(1);

    // The other device answered b; c could not be looked at again.
    const replaced = t.autosave.reopen(9, new Map([["a", undefined], ["b", { text: "theirs" }]]));
    expect(replaced).toEqual(["b", "c"]);
    await advance(0);
    expect(t.sent[1]).toEqual({ sequence: 10, answers: [entry("a", "mine a")] });
  });

  it("forgets everything when the attempt is closed, and says so when the exam is gone", async () => {
    const closed = setup();
    closed.fail(problem(409, "exam.attempt_closed"));
    closed.autosave.set(entry("a", "1"));
    await advance(SAVE_DELAY_MS);
    expect(closed.events.closed).toEqual([false]);
    expect(closed.autosave.unsaved()).toBe(false);

    const gone = setup();
    gone.fail(problem(404, "exam.sitting_not_found"));
    gone.autosave.set(entry("a", "1"));
    await advance(SAVE_DELAY_MS);
    expect(gone.events.closed).toEqual([true]);
  });

  it("sends nothing more once somebody else is signed in", async () => {
    const t = setup();
    t.fail(problem(409, "exam.attempt_changed"));
    t.autosave.set(entry("a", "1"));
    await advance(SAVE_DELAY_MS);
    t.autosave.set(entry("a", "2"));
    await advance(120_000);
    await t.autosave.flush({ now: true });
    expect(t.events.changed).toBe(1);
    expect(t.sent).toHaveLength(1);
    expect(t.autosave.unsaved()).toBe(false);
  });

  it("keeps the answers while signed out, retries slowly and sends them after signing in again", async () => {
    const t = setup();
    for (let i = 0; i < 3; i++) t.fail(problem(401, "unauthorized"));
    t.autosave.set(entry("a", "1"));
    await advance(SAVE_DELAY_MS);
    expect(t.statuses.at(-1)).toBe("signedOut");
    t.autosave.set(entry("b", "2"));
    await advance(SIGNED_OUT_RETRY_MS - 100);
    expect(t.sent).toHaveLength(1);
    await advance(SIGNED_OUT_RETRY_MS * 7);
    await advance(SAVE_DELAY_MS);
    expect(t.sent.map((r) => r.sequence)).toEqual([1, 1, 1, 1, 2]);
    expect(t.autosave.unsaved()).toBe(false);
    expect(t.events.changed).toBe(0);
  });

  it("does not stop waiting for a sign-in while the screen is hidden", async () => {
    const t = setup();
    for (let i = 0; i < DETACHED_MAX_FAILURES + 5; i++) t.fail(problem(401, "unauthorized"));
    t.autosave.set(entry("a", "1"));
    t.autosave.detach();
    await advance(60 * 60_000);
    expect(t.autosave.unsaved()).toBe(false);
  });

  it("keeps refused answers and waits for a change or a retry", async () => {
    const t = setup();
    t.fail(problem(403, "exam.network_not_allowed"));
    t.autosave.set(entry("a", "1"));
    await advance(SAVE_DELAY_MS);
    await advance(60_000);
    expect(t.sent).toHaveLength(1);
    expect(t.statuses.at(-1)).toBe("failed");
    expect(t.autosave.unsavedQuestionIds()).toEqual(["a"]);
  });
});

describe("a screen that is not shown", () => {
  it("sends at once and keeps trying, but not for ever", async () => {
    const t = setup();
    for (let i = 0; i < 60; i++) t.fail(new TypeError("offline"));
    t.autosave.set(entry("a", "1"));
    t.autosave.detach();
    await advance(0);
    expect(t.sent).toHaveLength(1);
    await advance(60 * 60_000);
    expect(t.sent).toHaveLength(DETACHED_MAX_FAILURES + 1);
    expect(t.autosave.unsaved()).toBe(true);
    t.autosave.resume();
    await advance(30_000);
    expect(t.sent.length).toBeGreaterThan(DETACHED_MAX_FAILURES + 1);
  });
});
