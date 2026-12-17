import type { ExamRun } from "./run";

/**
 * The exams running in this tab, held outside any screen: one run per account and sitting, so there is only ever one saver of an
 * attempt. A screen that comes back (or a new one for the same exam) takes the run that is there instead of starting another.
 *
 * While a run lives, closing or reloading the tab asks first if it still has answers to send, whether or not any screen shows
 * it. Small on purpose (types only from the run): sign-out imports it too.
 */
export interface LiveExam {
  userId: string;
  sittingId: string;
  accessCodeRequired: boolean;
  run: ExamRun;
}

type UnloadTarget = Pick<Window, "addEventListener" | "removeEventListener">;

export function createLiveExams(target: () => UnloadTarget) {
  const exams = new Map<string, LiveExam>();
  const keyOf = (userId: string, sittingId: string) => `${userId}:${sittingId}`;
  const unsaved = () => [...exams.values()].some((exam) => exam.run.unsaved());
  const guard = (event: BeforeUnloadEvent) => {
    sweep();
    if (unsaved()) event.preventDefault();
  };
  const unguardWhenEmpty = () => {
    if (exams.size === 0) target().removeEventListener("beforeunload", guard);
  };
  const drop = (which: (exam: LiveExam) => boolean) => {
    const gone = [...exams].filter(([, exam]) => which(exam));
    if (gone.length === 0) return;
    for (const [key, exam] of gone) {
      exams.delete(key);
      exam.run.abandon();
    }
    unguardWhenEmpty();
  };
  /** Lets go of runs that can deliver nothing any more. */
  function sweep(): void {
    drop((exam) => exam.run.expired());
  }
  return {
    get(userId: string, sittingId: string): LiveExam | undefined {
      sweep();
      return exams.get(keyOf(userId, sittingId));
    },
    /** The run that is there, else the one `create` makes. */
    open(userId: string, sittingId: string, create: () => LiveExam): LiveExam {
      sweep();
      const key = keyOf(userId, sittingId);
      const known = exams.get(key);
      if (known) return known;
      const made = create();
      if (exams.size === 0) target().addEventListener("beforeunload", guard);
      exams.set(key, made);
      return made;
    },
    /** The run is over (ended or left). */
    remove(userId: string, sittingId: string): void {
      if (exams.delete(keyOf(userId, sittingId))) unguardWhenEmpty();
    },
    sittings(): { userId: string; sittingId: string }[] {
      sweep();
      return [...exams.values()].map(({ userId, sittingId }) => ({ userId, sittingId }));
    },
    /** Whether any run still has answers to send. */
    unsaved(): boolean {
      sweep();
      return unsaved();
    },
    /** Sign-out: every run is given up. */
    abandonAll(): void {
      drop(() => true);
    },
    /** Sends what the runs still hold, waiting at most `withinMs`. */
    async send(withinMs: number): Promise<void> {
      sweep();
      const waiting = [...exams.values()].filter((exam) => exam.run.unsaved());
      if (waiting.length === 0) return;
      let timer: ReturnType<typeof setTimeout> | undefined;
      await Promise.race([
        Promise.allSettled(waiting.map((exam) => exam.run.saveNow())),
        new Promise<void>((resolve) => {
          timer = setTimeout(resolve, withinMs);
        }),
      ]);
      clearTimeout(timer);
    },
  };
}

export const liveExams = createLiveExams(() => window);
