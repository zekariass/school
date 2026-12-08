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
  const guard = (event: BeforeUnloadEvent) => {
    if ([...exams.values()].some((exam) => exam.run.unsaved())) event.preventDefault();
  };
  return {
    get: (userId: string, sittingId: string): LiveExam | undefined => exams.get(keyOf(userId, sittingId)),
    /** The run that is there, else the one `create` makes. */
    open(userId: string, sittingId: string, create: () => LiveExam): LiveExam {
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
      if (exams.delete(keyOf(userId, sittingId)) && exams.size === 0) target().removeEventListener("beforeunload", guard);
    },
    sittings: (): { userId: string; sittingId: string }[] => [...exams.values()].map(({ userId, sittingId }) => ({ userId, sittingId })),
    /** Sends what the runs still hold, waiting at most `withinMs`. */
    async send(withinMs: number): Promise<void> {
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
