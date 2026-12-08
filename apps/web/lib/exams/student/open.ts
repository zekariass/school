import { errorMessage } from "@/lib/console/errors";

import { examDeviceKeys } from "./device-keys";
import { liveExams, type LiveExam } from "./live";
import { fetchExamPage, reportExamSignals, saveExamAnswers, startExam, submitExam } from "./queries";
import { ExamRun, type ExamRunDeps } from "./run";
import type { ExamSession } from "./types";

/**
 * The run of an attempt that has just started or been resumed, wired to the API and registered as the tab's live one. If this
 * exam already has a live run, that one is returned and keeps its answers.
 */
export function openExamRun({
  userId,
  schoolId,
  sittingId,
  deviceKey,
  session,
  receivedAt,
  accessCodeRequired,
  texts,
}: {
  userId: string;
  schoolId: string;
  sittingId: string;
  deviceKey: string;
  session: ExamSession;
  /** The monotonic clock when `session` arrived. */
  receivedAt: number;
  accessCodeRequired: boolean;
  texts: ExamRunDeps["texts"];
}): LiveExam {
  return liveExams.open(userId, sittingId, () => ({
    userId,
    sittingId,
    accessCodeRequired,
    run: new ExamRun(
      {
        page: (index) => fetchExamPage(schoolId, sittingId, deviceKey, index),
        // Every write names the attempt this screen shows: the API refuses it for anybody else who is signed in by then.
        save: (sequence, answers, timeoutMs) => saveExamAnswers(schoolId, sittingId, deviceKey, session.attemptId, sequence, answers, timeoutMs),
        submit: () => submitExam(schoolId, sittingId, deviceKey, session.attemptId),
        start: (accessCode) => startExam(schoolId, sittingId, deviceKey, accessCode, session.attemptId),
        signals: (batch) => reportExamSignals(schoolId, sittingId, deviceKey, session.attemptId, batch),
        now: () => performance.now(),
        message: errorMessage,
        texts,
        // The attempt is over for this tab, or somebody else is signed in: no more use for the device key (an exam only
        // unavailable to us keeps it).
        onEnded: (reason) => {
          if (reason !== "unavailable") examDeviceKeys().discard(userId, sittingId);
        },
        onClosed: () => liveExams.remove(userId, sittingId),
        onLeft: () => examDeviceKeys().keep(userId, sittingId),
      },
      session,
      receivedAt,
    ),
  }));
}
