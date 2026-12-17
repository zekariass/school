import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { ApiRequestError } from "@/lib/api-error";
import { createLiveExams } from "./live";
import type { ExamEndReason } from "./model";
import { requestTimeoutMs } from "./model";
import { ExamRun, type ExamRunDeps } from "./run";
import type { ExamPage, ExamSession, ExamSignalEntry } from "./types";

const START = Date.parse("2026-03-01T08:00:00Z");
const iso = (ms: number) => new Date(ms).toISOString();
const problem = (status: number, code: string) => new ApiRequestError(status, { code, status, title: code, detail: `detail of ${code}` } as never);

/** `clock` is the monotonic clock of the page; the server's time is START plus it. */
function setup(over: { minutes?: number } = {}) {
  let clock = 0;
  const deadline = START + (over.minutes ?? 30) * 60_000;
  const server = new Map<string, string>();
  const calls = { pages: [] as number[], saves: [] as { sequence: number; ids: string[]; timeout: number }[], submits: 0, starts: [] as (string | undefined)[], signals: [] as ExamSignalEntry[] };
  const ends: ExamEndReason[] = [];
  const failures: { page?: unknown[]; save?: unknown[]; submit?: unknown[] } = {};
  const answers = (id: string) => (server.has(id) ? [{ questionId: id, answer: { text: server.get(id)! } }] : []);
  const page = (index: number): ExamPage => ({
    attemptId: "at",
    page: index,
    pageCount: 2,
    questions: [{ id: `q${index}`, type: "SHORT_TEXT", prompt: "?", options: [], targets: [], points: 1 } as never],
    answers: answers(`q${index}`),
    deadlineAt: iso(deadline),
    serverTime: iso(START + clock),
  });
  const session = (status: "IN_PROGRESS" | "SUBMITTED" = "IN_PROGRESS", lastSequence = 0): ExamSession => ({
    sittingId: "s",
    quizId: "qz",
    attemptId: "at",
    title: "Exam",
    status,
    startedAt: iso(START),
    deadlineAt: iso(deadline),
    serverTime: iso(START + clock),
    questionCount: 2,
    answeredCount: 0,
    pageCount: 2,
    questionsPerPage: 1,
    lastSequence,
  });
  const next = <T>(queue: unknown[] | undefined, value: () => T): Promise<T> => (queue?.length ? Promise.reject(queue.shift()) : Promise.resolve(value()));
  const deps: ExamRunDeps = {
    page: (index) => {
      calls.pages.push(index);
      return next(failures.page, () => page(index));
    },
    save: (sequence, entries, timeout) => {
      calls.saves.push({ sequence, ids: entries.map((e) => e.questionId), timeout });
      return next(failures.save, () => {
        for (const e of entries) server.set(e.questionId, e.answer?.text ?? "");
        return { saved: entries.length, replayed: false, lastSequence: sequence, serverTime: iso(START + clock), deadlineAt: iso(deadline) };
      });
    },
    submit: () => {
      calls.submits += 1;
      return next(failures.submit, () => ({ ...session("SUBMITTED"), autoSubmitted: false }));
    },
    start: async (code) => {
      calls.starts.push(code);
      return session("IN_PROGRESS", 5);
    },
    signals: async (batch) => void calls.signals.push(...batch),
    now: () => clock,
    message: (error, fallback) => (error instanceof ApiRequestError ? (error.problem?.detail ?? fallback) : fallback),
    texts: { saveFailed: "save failed", pageFailed: "page failed", submitFailed: "submit failed", submitUnconfirmed: "unconfirmed", signedOut: "signed out" },
    onEnded: (reason) => ends.push(reason),
  };
  const closed = { count: 0, left: 0 };
  deps.onClosed = () => (closed.count += 1);
  deps.onLeft = () => (closed.left += 1);
  const run = new ExamRun(deps, session(), 0);
  const advance = async (ms: number) => {
    for (let passed = 0; passed < ms; passed += 500) {
      clock += 500;
      run.tick();
      await vi.advanceTimersByTimeAsync(500);
    }
  };
  const type = (id: string, text: string) => run.change(id, { answer: { text } });
  return { run, deps, page, closed, calls, ends, failures, server, advance, type, state: () => run.getSnapshot() };
}

beforeEach(() => vi.useFakeTimers());
afterEach(() => vi.useRealTimers());

describe("a running exam", () => {
  it("reads one page at a time, once, and saves what changed", async () => {
    const t = setup();
    t.run.attach();
    await t.advance(500);
    t.type("q0", "hello");
    await t.advance(2000);
    t.run.goTo(1);
    await t.advance(500);
    t.run.goTo(0);
    await t.advance(500);
    expect(t.calls.pages).toEqual([0, 1]);
    expect(t.calls.saves.map((s) => [s.sequence, s.ids])).toEqual([[1, ["q0"]]]);
    expect(t.state().save.status).toBe("saved");
  });

  it("holds everything when another device takes the attempt, and keeps the other device's answers", async () => {
    const t = setup();
    t.run.attach();
    await t.advance(500);
    t.failures.save = [problem(409, "exam.device_changed")];
    t.type("q0", "typed here");
    await t.advance(2000);
    expect(t.state().held).not.toBeNull();
    t.type("q0", "ignored while held");
    expect(t.state().drafts.q0?.answer.text).toBe("typed here");

    t.server.set("q0", "typed there");
    await t.run.takeBack("CODE");
    await t.advance(2000);
    expect(t.calls.starts).toEqual(["CODE"]);
    expect(t.calls.saves).toHaveLength(1);
    expect(t.state().drafts.q0?.answer.text).toBe("typed there");
    expect(t.state().keptOther).toBe(true);
    expect(t.state().held).toBeNull();
  });

  it("sends what waits near the end, then asks the API until the attempt is over", async () => {
    const t = setup({ minutes: 1 });
    t.run.attach();
    await t.advance(56_000);
    t.type("q0", "late");
    await t.advance(1000);
    expect(t.calls.saves).toHaveLength(1);
    expect(t.calls.saves[0]!.timeout).toBe(requestTimeoutMs(3000));
    t.failures.page = [problem(409, "exam.attempt_closed")];
    await t.advance(4000);
    expect(t.ends).toEqual(["timeUp"]);
    expect(t.calls.submits).toBe(0);
    expect(t.state().pages).toEqual({});
  });

  it("does not say the time ran out after a hand in that could not be confirmed", async () => {
    const t = setup();
    t.run.attach();
    await t.advance(500);
    t.failures.submit = [new TypeError("lost")];
    await t.run.handIn(false);
    expect(t.state().submitError).toBe("unconfirmed");
    t.type("q0", "after");
    t.failures.save = [problem(409, "exam.attempt_closed")];
    await t.advance(2000);
    expect(t.calls.submits).toBe(2);
    expect(t.ends).toEqual(["submitted"]);
  });

  it("asks before handing in when something cannot be saved", async () => {
    const t = setup();
    t.run.attach();
    await t.advance(500);
    t.type("q0", "x");
    t.failures.save = [new TypeError("offline")];
    await t.run.handIn(false);
    expect(t.state().askUnsaved).toBe(true);
    expect(t.calls.submits).toBe(0);
    await t.run.handIn(true);
    expect(t.ends).toEqual(["submitted"]);
  });

  it("reports leaving the front and losing the connection, with the server's time, and nothing twice", async () => {
    const t = setup();
    t.run.attach();
    await t.advance(10_000);
    t.run.focus(true);
    t.run.focus(false);
    t.run.focus(false);
    t.run.focus(true);
    await t.advance(3000);
    expect(t.calls.signals.map((s) => s.type)).toEqual(["FOCUS_LOST", "FOCUS_RETURNED"]);
    expect(Math.abs(Date.parse(t.calls.signals[0]!.clientTime!) - (START + 10_000))).toBeLessThanOrEqual(1000);
    t.run.connection(false);
    t.run.connection(true);
    await t.advance(3000);
    expect(t.calls.signals.slice(2).map((s) => s.type)).toEqual(["OFFLINE", "RECONNECTED"]);
  });

  it("never moves the server's time backwards for an answer that was long on its way", async () => {
    const t = setup();
    t.run.attach();
    await t.advance(500);
    const old = t.page(1);
    let release!: () => void;
    t.deps.page = () => new Promise((resolve) => (release = () => resolve(old)));
    t.run.goTo(1);
    await t.advance(20_000);
    const before = t.state().left!;
    release();
    await t.advance(500);
    expect(t.state().left!).toBeLessThanOrEqual(before);
    expect(t.state().pages[1]).toBeDefined();
  });

  it("tells a screen shown later how it ended, and lets go of itself", async () => {
    const t = setup();
    t.run.attach();
    await t.advance(500);
    t.run.detach();
    t.failures.save = [problem(409, "exam.attempt_closed")];
    t.type("q0", "x");
    await t.advance(2000);
    expect(t.state().ended).toBe("closed");
    expect(t.closed.count).toBe(1);
  });

  it("keeps unsaved answers when the screen is hidden and comes back", async () => {
    const t = setup();
    t.run.attach();
    await t.advance(500);
    t.failures.save = [new TypeError("offline")];
    t.type("q0", "kept");
    t.run.detach();
    await t.advance(10_000);
    t.run.attach();
    await t.advance(1000);
    expect(t.server.get("q0")).toBe("kept");
    expect(t.state().drafts.q0?.answer.text).toBe("kept");
  });
});

describe("a page that is no longer this student's", () => {
  it("keeps the answers on a 401, says so, and sends them once signed in again", async () => {
    const t = setup();
    t.run.attach();
    await t.advance(500);
    t.failures.save = [problem(401, "unauthorized"), problem(401, "unauthorized")];
    t.failures.submit = [problem(401, "unauthorized")];
    t.type("q0", "mine");
    await t.advance(2000);
    expect(t.state().signedOut).toBe(true);
    expect(t.state().save.status).toBe("signedOut");
    await t.run.handIn(false);
    expect([t.state().askUnsaved, t.state().submitError]).toEqual([false, "signed out"]);
    expect(t.ends).toEqual([]);
    expect(t.state().drafts.q0?.answer.text).toBe("mine");
    // Back from signing in in another tab.
    t.run.focus(false);
    t.run.focus(true);
    await t.advance(1000);
    expect(t.server.get("q0")).toBe("mine");
    expect([t.state().signedOut, t.state().submitError, t.calls.starts.length]).toEqual([false, null, 0]);
  });

  it("ends and sends nothing more when the next sign-in is somebody else's", async () => {
    const t = setup();
    t.run.attach();
    await t.advance(500);
    t.failures.save = [problem(401, "unauthorized"), problem(409, "exam.attempt_changed")];
    t.type("q0", "mine");
    await t.advance(60_000);
    expect(t.ends).toEqual(["signIn"]);
    expect(t.calls.saves).toHaveLength(2);
    expect(t.calls.submits).toBe(0);
    expect(t.state().pages).toEqual({});
  });

  it("reads a classmate without an attempt as another sign-in, not as an exam that is gone", async () => {
    const t = setup();
    t.run.attach();
    await t.advance(500);
    t.failures.page = [problem(404, "exam.attempt_not_found")];
    t.run.goTo(1);
    await t.advance(1000);
    expect(t.ends).toEqual(["signIn"]);
  });

  it("shows nothing of a page that belongs to another attempt", async () => {
    const t = setup();
    t.run.attach();
    await t.advance(500);
    const theirs = { ...t.page(1), attemptId: "other", answers: [{ questionId: "q1", answer: { text: "theirs" } }] };
    t.deps.page = async () => theirs;
    const seen: unknown[] = [];
    t.run.subscribe(() => seen.push(...Object.values(t.state().drafts).map((draft) => draft.answer.text)));
    t.run.goTo(1);
    await t.advance(1000);
    expect(t.ends).toEqual(["signIn"]);
    expect(seen).not.toContain("theirs");
  });

  it("ends when a hand in or a take-back is refused for another attempt", async () => {
    const submit = setup();
    submit.run.attach();
    await submit.advance(500);
    submit.failures.submit = [problem(409, "exam.attempt_changed")];
    await submit.run.handIn(false);
    expect(submit.ends).toEqual(["signIn"]);

    const takeBack = setup();
    takeBack.run.attach();
    await takeBack.advance(500);
    takeBack.failures.save = [problem(409, "exam.device_changed")];
    takeBack.type("q0", "mine");
    await takeBack.advance(2000);
    takeBack.deps.start = async () => Promise.reject(problem(409, "exam.attempt_changed"));
    await takeBack.run.takeBack(undefined);
    await takeBack.advance(5000);
    expect(takeBack.ends).toEqual(["signIn"]);
    expect(takeBack.calls.saves).toHaveLength(1);
  });

  it("says when the student left an attempt that goes on", async () => {
    const t = setup();
    t.run.attach();
    await t.advance(500);
    await t.run.leave();
    expect([t.closed.left, t.closed.count, t.ends.length]).toEqual([1, 1, 0]);
  });
});

describe("the live runs of a tab", () => {
  function registry() {
    const listeners = new Set<(event: BeforeUnloadEvent) => void>();
    const exams = createLiveExams(() => ({
      addEventListener: (_type: string, listener: never) => void listeners.add(listener),
      removeEventListener: (_type: string, listener: never) => void listeners.delete(listener),
    }));
    /** Whether closing the tab now would ask first. */
    const asks = () => {
      let asked = false;
      for (const listener of listeners) listener({ preventDefault: () => (asked = true) } as unknown as BeforeUnloadEvent);
      return asked;
    };
    return { exams, listeners, asks };
  }
  const live = (run: ExamRun) => ({ userId: "u", sittingId: "s", accessCodeRequired: false, run });

  it("drops a hidden run once no answer could be taken any more, and stops asking", async () => {
    const t = setup({ minutes: 1 });
    const { exams, listeners, asks } = registry();
    exams.open("u", "s", () => live(t.run));
    t.run.attach();
    await t.advance(500);
    t.deps.save = () => Promise.reject(new TypeError("offline"));
    t.type("q0", "never sent");
    t.run.detach();
    await t.advance(100_000);
    expect(asks()).toBe(true);
    await t.advance(30_000);
    expect(asks()).toBe(false);
    expect(listeners.size).toBe(0);
    expect(exams.get("u", "s")).toBeUndefined();
    expect([t.state().dropped, t.run.unsaved()]).toEqual([true, false]);
  });

  it("hands the same run to whoever opens the exam again", () => {
    const { exams, listeners } = registry();
    const first = exams.open("u", "s", () => live(setup().run));
    const again = exams.open("u", "s", () => {
      throw new Error("a second saver");
    });
    expect(again).toBe(first);
    expect(exams.get("u", "s")).toBe(first);
    expect(exams.get("other", "s")).toBeUndefined();
    expect(exams.sittings()).toEqual([{ userId: "u", sittingId: "s" }]);
    expect(listeners.size).toBe(1);
    exams.remove("u", "s");
    expect(listeners.size).toBe(0);
  });

  it("asks before the tab closes while answers wait, with no screen showing the exam", async () => {
    const t = setup();
    const { exams, asks } = registry();
    exams.open("u", "s", () => live(t.run));
    t.run.attach();
    await t.advance(500);
    expect(asks()).toBe(false);
    t.failures.save = [new TypeError("offline"), new TypeError("offline")];
    t.type("q0", "waiting");
    t.run.detach();
    await t.advance(500);
    expect(asks()).toBe(true);
    await exams.send(5000);
    await exams.send(5000);
    expect(t.server.get("q0")).toBe("waiting");
    expect(asks()).toBe(false);
  });
});
