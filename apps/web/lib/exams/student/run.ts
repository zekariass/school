import { ApiRequestError } from "@/lib/api-error";
import { draftFrom, entryFor, isAnswered, type AnswerDraft } from "@/lib/quizzes/student/answers";
import { clockFrom, remainingMs, type ServerClock } from "@/lib/quizzes/student/clock";
import type { AnswerEntry } from "@/lib/quizzes/student/types";
import type { QuizAnswer } from "@/lib/quizzes/types";

import { SequencedAutosave, type SaveStatus, type SchoolAnswers } from "./autosave";
import { classifySaveFailure, isAttemptChanged, isAttemptClosed, isDeviceChanged, isExamGone, isSignedOut, isUnconfirmed } from "./errors";
import { ENDING_POLL_MS, endAfterRefusal, endOfSession, LAST_FLUSH_MS, MAX_GRACE_MS, pagesHolding, requestTimeoutMs, serverNowMs, SIGNED_OUT_POLL_MS, type ExamEndReason } from "./model";
import { SignalOutbox } from "./signals";
import type { ExamPage, ExamSaved, ExamSession, ExamSignalEntry } from "./types";

/**
 * One running attempt of an exam, without any React: the paper page by page, what the student answered, saving, the server's
 * clock, another device, handing in and signals. Everything is in memory in this object and goes to the API only; the view
 * reads `getSnapshot()` and calls the methods. Tested with fake calls and timers.
 */
export interface ExamRunDeps {
  page: (index: number) => Promise<ExamPage>;
  save: (sequence: number, answers: AnswerEntry[], timeoutMs: number) => Promise<ExamSaved>;
  submit: () => Promise<ExamSession>;
  /** Binds the attempt to this tab again (with the access code when the exam has one). */
  start: (accessCode: string | undefined) => Promise<ExamSession>;
  signals: (batch: ExamSignalEntry[]) => Promise<void>;
  /** The monotonic clock in milliseconds. The computer's date is never read. */
  now: () => number;
  /** The API's own sentence for a failure, else the fallback. */
  message: (error: unknown, fallback: string) => string;
  texts: { saveFailed: string; pageFailed: string; submitFailed: string; submitUnconfirmed: string; signedOut: string };
  onEnded: (reason: ExamEndReason) => void;
  /** The run is over, ended or left: it holds nothing any more. */
  onClosed?: () => void;
  /** The student left an attempt that goes on. */
  onLeft?: () => void;
}

export interface ExamRunState {
  page: number;
  pages: Readonly<Record<number, ExamPage>>;
  drafts: Readonly<Record<string, AnswerDraft>>;
  /** Which questions of the pages read had an answer when they were read, and the API's count then. */
  initial: Readonly<Record<string, boolean>>;
  baseline: number;
  save: { status: SaveStatus; message?: string };
  /** Milliseconds left, rounded up to whole seconds; `null` without a deadline. */
  left: number | null;
  /** Another tab or device holds the attempt. */
  held: { detail?: string } | null;
  pageError: string | null;
  submitting: boolean;
  submitError: string | null;
  /** Handing in found answers that could not be saved: ask whether to hand in what was saved. */
  askUnsaved: boolean;
  /** Nobody is signed in: the answers wait here until the same student signs in again. */
  signedOut: boolean;
  /** Answers given elsewhere were kept instead of ones typed here. */
  keptOther: boolean;
  online: boolean;
  /** How the attempt ended, once it has. A screen shown again later still learns it. */
  ended: ExamEndReason | null;
  /** The run was given up without an end to tell (sign-out, or long past the deadline while hidden). */
  dropped: boolean;
}

/** The server's time is not asked for more often than this after returns to the page. */
const RESYNC_GAP_MS = 5000;

export class ExamRun {
  private state: ExamRunState;
  private readonly listeners = new Set<() => void>();
  private readonly autosave: SequencedAutosave;
  private readonly outbox: SignalOutbox;
  private clock: ServerClock;
  private ended = false;
  /** Raised by a hold and by a take-back: a page read that started before is ignored when it arrives. */
  private generation = 0;
  /** A hand in got no definitive answer: it may have arrived. */
  private handInTried = false;
  private asking = false;
  private probing = false;
  /** No screen shows the run. */
  private hidden = false;
  private flushedAtEnd = false;
  private lastProbe: number | null = null;
  private lastResync: number | null = null;
  private readonly loading = new Set<string>();

  constructor(
    private readonly deps: ExamRunDeps,
    readonly session: ExamSession,
    receivedAt: number,
  ) {
    this.clock = clockFrom(session, receivedAt);
    this.state = {
      page: 0,
      pages: {},
      drafts: {},
      initial: {},
      baseline: session.answeredCount,
      save: { status: "idle" },
      left: this.rounded(),
      held: null,
      pageError: null,
      submitting: false,
      submitError: null,
      askUnsaved: false,
      signedOut: false,
      keptOther: false,
      online: true,
      ended: null,
      dropped: false,
    };
    this.autosave = new SequencedAutosave({
      lastSequence: session.lastSequence,
      timeLeftMs: () => this.timeLeft(),
      send: (request) => deps.save(request.sequence, request.answers, requestTimeoutMs(this.timeLeft())),
      readSchool: (ids) => this.readSchool(ids),
      classify: (error) => classifySaveFailure(error, deps.texts.saveFailed),
      onStatus: (status, message) => this.update({ save: { status, ...(message ? { message } : {}) } }),
      onSaved: (saved) => {
        this.markSignedIn(true);
        this.setClock(saved);
      },
      onReplaced: (ids, school) => this.showSchools(ids, school),
      onClosed: (unavailable) => this.attemptOver(unavailable),
      onDeviceChanged: () => this.markHeld(undefined),
      onSignedOut: () => this.markSignedIn(false),
      onAttemptChanged: () => this.otherSignIn(),
    });
    this.outbox = new SignalOutbox({
      send: (batch) =>
        deps.signals(batch).catch((error: unknown) => {
          if (isSignedOut(error)) this.markSignedIn(false);
          else if (isAttemptChanged(error)) this.otherSignIn();
          throw error;
        }),
      // Signed out, signals wait like the answers do.
      classify: (error) => (isAttemptChanged(error) || isAttemptClosed(error) || isDeviceChanged(error) || isExamGone(error) ? "drop" : "retry"),
      now: () => new Date(serverNowMs(this.clock, deps.now())).toISOString(),
    });
  }

  readonly subscribe = (listener: () => void): (() => void) => {
    this.listeners.add(listener);
    return () => this.listeners.delete(listener);
  };

  readonly getSnapshot = (): ExamRunState => this.state;

  unsaved(): boolean {
    return this.autosave.unsaved();
  }

  /** Hidden and so far past the deadline that no answer is taken any more: there is nothing left to keep. */
  expired(): boolean {
    return !this.ended && this.hidden && this.clock.deadline !== null && serverNowMs(this.clock, this.deps.now()) - this.clock.deadline > MAX_GRACE_MS;
  }

  /** Gives the run up: nothing more is sent and nothing is kept. */
  abandon(): void {
    if (this.ended) return;
    this.autosave.discard();
    this.outbox.discard();
    this.update({ dropped: true });
    this.close();
  }

  /** The view is shown (again). */
  attach(): void {
    if (this.ended) return;
    this.hidden = false;
    this.outbox.start();
    this.autosave.resume();
    this.loadPage();
    if (this.lastResync !== null) this.resync();
    else this.lastResync = this.deps.now();
  }

  /** The view is hidden or gone (a move inside the app). What waits is sent; nothing is thrown away. */
  detach(): void {
    if (this.ended) return;
    this.hidden = true;
    this.autosave.detach();
    void this.outbox.stop();
  }

  goTo(index: number): void {
    if (index < 0 || index >= this.session.pageCount || index === this.state.page) return;
    this.update({ page: index, pageError: null, keptOther: false });
    this.loadPage();
  }

  retryPage(): void {
    this.update({ pageError: null });
    this.loadPage();
  }

  /** A page that was not read yet is asked for; one already here is not asked again. */
  private loadPage(): void {
    const index = this.state.page;
    const started = this.generation;
    const key = `${started}:${index}`;
    if (this.ended || this.state.held || this.state.pages[index] || this.loading.has(key)) return;
    this.loading.add(key);
    this.readPage(index)
      .then(
        (loaded) => {
          if (this.ended || started !== this.generation) return;
          this.setClock(loaded);
          this.showPage(index, loaded);
        },
        (error: unknown) => {
          if (this.ended || started !== this.generation) return;
          if (!this.handled(error) && this.state.page === index) {
            this.update({ pageError: isSignedOut(error) ? this.deps.texts.signedOut : this.deps.message(error, this.deps.texts.pageFailed) });
          }
        },
      )
      .finally(() => this.loading.delete(key));
  }

  /** What a page showed goes into the drafts (what was typed here is newer) and into the saver's memory. */
  private showPage(index: number, loaded: ExamPage): void {
    const saved = new Map(loaded.answers.map((entry) => [entry.questionId, entry.answer]));
    const fresh = Object.fromEntries(loaded.questions.map((question) => [question.id, draftFrom(question.type, saved.get(question.id))]));
    this.autosave.noteRead(Object.keys(fresh), loaded.answers);
    this.update({
      drafts: { ...fresh, ...this.state.drafts },
      initial: { ...Object.fromEntries(Object.entries(fresh).map(([id, draft]) => [id, isAnswered(draft)])), ...this.state.initial },
      pages: { ...this.state.pages, [index]: loaded },
    });
  }

  change(questionId: string, draft: AnswerDraft): void {
    if (this.locked()) return;
    const before = this.state.drafts[questionId];
    this.update({ drafts: { ...this.state.drafts, [questionId]: draft }, keptOther: false });
    const entry = entryFor(questionId, draft);
    // Nothing is sent while the answer stays the same (a half-typed number, for example).
    if (!before || JSON.stringify(entryFor(questionId, before)) !== JSON.stringify(entry)) this.autosave.set(entry);
  }

  /** No more input: time is up, another device holds the attempt, or it is being handed in. */
  locked(): boolean {
    return this.ended || this.state.held !== null || this.state.submitting || this.timeLeft() === 0;
  }

  saveNow(): Promise<boolean> {
    return this.autosave.flush({ now: true });
  }

  /** Called twice a second by the view: the countdown and what the end of the time asks for. */
  tick(): void {
    if (this.ended) return;
    const left = this.timeLeft();
    const shown = this.rounded();
    if (shown !== this.state.left) this.update({ left: shown });
    if (left === null || left > LAST_FLUSH_MS) {
      this.flushedAtEnd = false;
      return;
    }
    if (!this.flushedAtEnd) {
      this.flushedAtEnd = true;
      void this.autosave.flush({ now: true });
    }
    const every = this.state.signedOut ? SIGNED_OUT_POLL_MS : ENDING_POLL_MS;
    if (left === 0 && !this.state.held && !this.state.submitting && (this.lastProbe === null || this.deps.now() - this.lastProbe >= every)) {
      void this.probe();
    }
  }

  /** Time is up by the server's clock: send what waits, then ask the API (it ends the attempt) until it has. */
  private async probe(): Promise<void> {
    if (this.probing) return;
    this.probing = true;
    this.lastProbe = this.deps.now();
    const started = this.generation;
    try {
      await this.autosave.flush({ now: true });
      if (this.ended) return;
      this.setClock(await this.readPage(this.state.page));
    } catch (error) {
      if (started === this.generation) this.handled(error);
    } finally {
      this.probing = false;
    }
  }

  /** The monotonic clock may stand still while the computer sleeps: read the server's time afresh (a page read). */
  private resync(): void {
    if (this.ended || this.state.held) return;
    const now = this.deps.now();
    if (this.lastResync !== null && now - this.lastResync < RESYNC_GAP_MS && now >= this.lastResync) return;
    this.lastResync = now;
    const started = this.generation;
    this.readPage(this.state.page).then(
      (loaded) => {
        if (!this.ended && started === this.generation) this.setClock(loaded);
      },
      (error: unknown) => {
        if (started === this.generation) this.handled(error);
      },
    );
  }

  /** The page lost or regained the front. */
  focus(focused: boolean): void {
    if (this.ended) return;
    this.outbox.focus(focused);
    if (focused) {
      this.autosave.resume();
      // Back from signing in (in another tab): try at once.
      if (this.state.signedOut) {
        this.lastResync = null;
        void this.autosave.flush({ now: true });
        if (this.state.pageError) this.retryPage();
      }
      this.resync();
    } else {
      void this.autosave.flush();
    }
  }

  connection(online: boolean): void {
    if (this.ended) return;
    this.outbox.connection(online);
    if (online !== this.state.online) this.update({ online });
    if (!online) return;
    void this.outbox.flush();
    // Near or past the deadline a pending retry is not waited for: only the grace is left.
    const left = this.timeLeft();
    if (this.autosave.unsaved()) void this.autosave.flush({ now: left !== null && left <= LAST_FLUSH_MS });
    this.resync();
  }

  async handIn(savedOnly: boolean): Promise<void> {
    if (this.ended || this.state.submitting) return;
    // From here the hand in alone says how the attempt ended: a save refused as "closed" meanwhile is not a verdict.
    this.update({ submitting: true, submitError: null, askUnsaved: false });
    let holding = false;
    try {
      // A saver that found the attempt closed has nothing to send: the hand in below asks the API what happened.
      if (!savedOnly && !(await this.autosave.flush({ now: true })) && !this.autosave.isClosed()) {
        if (this.ended || this.state.held) return;
        if (this.state.signedOut) this.update({ submitError: this.deps.texts.signedOut });
        else this.update({ askUnsaved: true });
        return;
      }
      this.autosave.hold();
      holding = true;
      await this.autosave.settle();
      this.endWith(await this.deps.submit());
    } catch (error) {
      if (isSignedOut(error)) {
        this.markSignedIn(false);
        this.update({ submitError: this.deps.texts.signedOut });
      } else if (isAttemptChanged(error)) {
        this.otherSignIn();
      } else if (isAttemptClosed(error) || isExamGone(error)) {
        this.finish(endAfterRefusal(isExamGone(error), this.timeLeft() === 0));
      } else if (isDeviceChanged(error)) {
        holding = false; // the saver stays held until the attempt is taken back
        this.markHeld(this.deps.message(error, ""));
      } else if (isUnconfirmed(error)) {
        this.handInTried = true;
        this.update({ submitError: this.deps.texts.submitUnconfirmed });
      } else {
        this.update({ submitError: this.deps.message(error, this.deps.texts.submitFailed) });
      }
    } finally {
      if (!this.ended) {
        if (holding) this.autosave.release();
        this.update({ submitting: false });
      }
    }
  }

  dismissUnsaved(): void {
    this.update({ askUnsaved: false, submitError: null });
  }

  /**
   * Continue here after another device took the attempt: a new start, then the school's answers are looked at before anything
   * of this screen is sent. Failures are thrown to the view (a wrong code, no connection) and leave everything held.
   */
  async takeBack(accessCode: string | undefined): Promise<void> {
    if (this.ended) return;
    try {
      this.autosave.hold();
      await this.autosave.settle();
      const restarted = await this.deps.start(accessCode);
      if (restarted.attemptId !== this.session.attemptId) {
        this.otherSignIn();
        return;
      }
      this.markSignedIn(true);
      this.setClock(restarted);
      const again: [number, ExamPage][] = [];
      for (const index of pagesHolding(this.state.pages, this.autosave.unsavedQuestionIds())) again.push([index, await this.readPage(index)]);
      if (this.ended) return;
      this.generation += 1;
      const replaced = this.autosave.reopen(restarted.lastSequence, schoolAnswers(again.map(([, page]) => page)));
      const kept = new Set(this.autosave.unsavedQuestionIds());
      // Everything shown from here on is the school's, except what still waits to be sent.
      this.update({
        drafts: Object.fromEntries(Object.entries(this.state.drafts).filter(([id]) => kept.has(id))),
        initial: {},
        pages: {},
        pageError: null,
        baseline: restarted.answeredCount,
      });
      for (const [index, page] of again) this.showPage(index, page);
      this.update({ held: null, keptOther: replaced.length > 0 });
      this.loadPage();
    } catch (error) {
      if (isAttemptChanged(error)) {
        this.otherSignIn();
        return;
      }
      if (this.ended) return;
      if (isSignedOut(error)) this.markSignedIn(false);
      if (isAttemptClosed(error) || isExamGone(error)) {
        this.attemptOver(isExamGone(error));
        return;
      }
      throw error;
    }
  }

  /** The student leaves on purpose (and was warned): one last try, then nothing sends itself after they are gone. */
  async leave(): Promise<void> {
    await this.autosave.flush({ now: true }).catch(() => false);
    // The last try may have found the attempt over: that end stands.
    if (this.ended) return;
    this.autosave.discard();
    await this.outbox.stop().catch(() => undefined);
    if (this.ended) return;
    this.close();
    this.deps.onLeft?.();
  }

  /** A page of the paper, only ever of this run's attempt. */
  private async readPage(index: number): Promise<ExamPage> {
    let page: ExamPage;
    try {
      page = await this.deps.page(index);
    } catch (error) {
      if (isSignedOut(error)) this.markSignedIn(false);
      else if (isAttemptChanged(error)) this.otherSignIn();
      throw error;
    }
    if (page.attemptId !== this.session.attemptId) {
      this.otherSignIn();
      throw new ApiRequestError(409, { code: "exam.attempt_changed", status: 409 } as never);
    }
    this.markSignedIn(true);
    return page;
  }

  /** The answer to a hand in, only ever believed for this run's attempt. */
  private endWith(result: ExamSession): void {
    if (result.attemptId !== this.session.attemptId) this.otherSignIn();
    else this.finish(endOfSession(result));
  }

  /** Whether the API still knows who this is. Signed out, everything is kept and tried again. */
  private markSignedIn(signedIn: boolean): void {
    if (!this.ended && this.state.signedOut === signedIn) this.update({ signedOut: !signedIn, ...(signedIn ? { submitError: null } : {}) });
  }

  /** Somebody else is signed in: the run ends here, sends nothing more and shows nothing of what they would read. */
  private otherSignIn(): void {
    if (this.ended) return;
    this.outbox.discard();
    this.finish("signIn");
  }

  private async readSchool(ids: string[]): Promise<SchoolAnswers> {
    const pages: ExamPage[] = [];
    for (const index of pagesHolding(this.state.pages, ids)) pages.push(await this.readPage(index));
    return schoolAnswers(pages);
  }

  private showSchools(ids: string[], school: SchoolAnswers): void {
    const drafts = { ...this.state.drafts };
    const questions = Object.values(this.state.pages).flatMap((page) => page.questions);
    for (const id of ids) {
      const question = questions.find((q) => q.id === id);
      if (question && school.has(id)) drafts[id] = draftFrom(question.type, school.get(id) as QuizAnswer | undefined);
    }
    this.update({ drafts, keptOther: true });
  }

  /** Closed, gone or another device: what to do. `false` for any other failure. */
  private handled(error: unknown): boolean {
    if (isAttemptChanged(error)) this.otherSignIn();
    else if (isAttemptClosed(error) || isExamGone(error)) this.attemptOver(isExamGone(error));
    else if (isDeviceChanged(error)) this.markHeld(this.deps.message(error, ""));
    else return false;
    return true;
  }

  private markHeld(detail: string | undefined): void {
    if (this.ended) return;
    this.generation += 1;
    this.autosave.hold();
    this.update({ held: { ...this.state.held, ...(detail ? { detail } : {}) }, pageError: null });
  }

  /**
   * The API takes no more answers (or the exam is gone), seen by a save, a page read or the time. While the student is handing
   * in, the hand in tells what happened. After a hand in that could not be confirmed, ask the API again (handing in a finished
   * attempt changes nothing), so that a student who did hand in never reads that the time ran out.
   */
  private attemptOver(unavailable: boolean): void {
    if (this.ended || this.state.submitting || this.asking) return;
    if (!unavailable && this.handInTried) {
      this.asking = true;
      this.deps
        .submit()
        .then(
          (result) => this.endWith(result),
          (error: unknown) => {
            // Signed out, the question is asked again later (the attempt's own end is not known).
            if (isSignedOut(error)) this.markSignedIn(false);
            else if (isAttemptChanged(error)) this.otherSignIn();
            else this.finish(endAfterRefusal(false, this.timeLeft() === 0));
          },
        )
        .finally(() => {
          this.asking = false;
        });
      return;
    }
    this.finish(endAfterRefusal(unavailable, this.timeLeft() === 0));
  }

  private finish(reason: ExamEndReason): void {
    if (this.ended) return;
    this.autosave.discard();
    void this.outbox.stop();
    this.update({ ended: reason });
    this.close();
    this.deps.onEnded(reason);
  }

  /** The paper and the answers leave memory. */
  private close(): void {
    this.ended = true;
    this.update({ pages: {}, drafts: {}, initial: {}, held: null, askUnsaved: false });
    this.deps.onClosed?.();
  }

  private timeLeft(): number | null {
    return remainingMs(this.clock, Math.max(this.deps.now(), this.clock.at));
  }

  private rounded(): number | null {
    const left = this.timeLeft();
    return left === null ? null : Math.ceil(left / 1000) * 1000;
  }

  /**
   * The server's clock came with an answer. The estimate of the server's time only moves forward (an answer that was long on
   * its way carries an old time); the deadline is always the one just told.
   */
  private setClock(value: { serverTime: string; deadlineAt?: string }): void {
    const now = this.deps.now();
    const next = clockFrom(value, now);
    const forward = next.server >= serverNowMs(this.clock, now);
    this.clock = { server: forward ? next.server : this.clock.server, at: forward ? next.at : this.clock.at, deadline: next.deadline ?? this.clock.deadline };
    const shown = this.rounded();
    if (this.state && shown !== this.state.left) this.update({ left: shown });
  }

  private update(patch: Partial<ExamRunState>): void {
    this.state = { ...this.state, ...patch };
    for (const listener of this.listeners) listener();
  }
}

/** What the school holds for every question of these pages. */
function schoolAnswers(pages: readonly ExamPage[]): SchoolAnswers {
  return new Map(
    pages.flatMap((page) => {
      const saved = new Map(page.answers.map((entry) => [entry.questionId, entry.answer]));
      return page.questions.map((question) => [question.id, saved.get(question.id)] as const);
    }),
  );
}
