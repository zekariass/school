/**
 * Handing the PDF of a lesson plan to the system (save to Files, print, send), and nothing more. Pure orchestration (the device
 * calls are injected), so the order and the clean-up are tested:
 *
 * 1. the PDF is asked for only on a tap, from the API, with the person's own session (the API records every print);
 * 2. it goes to a temporary place under a name made from the plan's id: never a title, a class, a school or a person;
 * 3. the system's share sheet opens it;
 * 4. the temporary file is disposed of whatever happened.
 *
 * Nothing is kept by the app: the bytes are never put in a query, a state, a log or a route, and the file is gone once the sheet
 * is closed (a leftover of a killed app is removed at the next start, at sign-out and when the session ends). What the system
 * does with the file the person chose to save or send (a copy in Files, an e-mail, a print job) is the system's and the person's.
 */

export interface PlanShareDeps {
  /** Whether the device can share a file at all. */
  available: () => Promise<boolean>;
  /** The PDF's bytes (an `ApiRequestError` when the API refuses). */
  fetchPdf: (schoolId: string, planId: string, language: string) => Promise<ArrayBuffer>;
  /** Puts the bytes in a temporary file and answers its local uri. */
  save: (bytes: ArrayBuffer, fileName: string) => Promise<string>;
  /** Opens the system's share sheet for the local file; resolves when it is closed. */
  share: (uri: string) => Promise<void>;
  /** Removes the temporary file (called once after it was saved, in every case). */
  dispose: (uri: string) => void | Promise<void>;
}

export type PlanShareOutcome = 'shared' | 'unavailable';

/** A file name made of the plan's id only (letters, digits and dashes), never of its text. */
export function planFileName(planId: string): string {
  const safe = planId.replace(/[^A-Za-z0-9-]+/g, '').slice(0, 40);
  return `lesson-plan${safe ? `-${safe}` : ''}.pdf`;
}

export async function sharePlanPdf(schoolId: string, planId: string, language: string, deps: PlanShareDeps): Promise<PlanShareOutcome> {
  // Asked first, so a device that cannot share never costs a download (or an audited print).
  if (!(await deps.available())) return 'unavailable';
  const bytes = await deps.fetchPdf(schoolId, planId, language);
  const uri = await deps.save(bytes, planFileName(planId));
  try {
    await deps.share(uri);
    return 'shared';
  } finally {
    await deps.dispose(uri);
  }
}
