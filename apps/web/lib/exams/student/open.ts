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
        save: (sequence, answers, timeoutMs) => saveExamAnswers(schoolId, sittingId, deviceKey, sequence, answers, timeoutMs),
        submit: () => submitExam(schoolId, sittingId, deviceKey),
        start: (accessCode) => startExam(schoolId, sittingId, deviceKey, accessCode),
        signals: (batch) => reportExamSignals(schoolId, sittingId, deviceKey, batch),
        now: () => performance.now(),
        message: errorMessage,
        texts,
        // The attempt is over: this tab has no more use for the device key (an exam only unavailable to us keeps it).
        onEnded: (reason) => {
          if (reason !== "unavailable") examDeviceKeys().discard(userId, sittingId);
        },
        onClosed: () => liveExams.remove(userId, sittingId),
      },
      session,
      receivedAt,
    ),
  }));
}
