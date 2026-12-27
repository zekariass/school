import type { CertificateView } from './types';

/**
 * Which holders of a class sheet are printed: all of them, unless the teacher switched one off. The switch is kept as the set of
 * student ids that are OFF, so a refetch of the sheet (a new holder appears) keeps the teacher's choices and shows the newcomer
 * as on. Ids only: no name is kept here.
 */

export function toggleOff(off: ReadonlySet<string>, studentId: string): ReadonlySet<string> {
  const next = new Set(off);
  if (!next.delete(studentId)) next.add(studentId);
  return next;
}

/** The certificates to print, in the API's order. */
export function selectedCertificates(all: readonly CertificateView[], off: ReadonlySet<string>): CertificateView[] {
  return all.filter((view) => !off.has(view.studentId));
}

export function allOn(off: ReadonlySet<string>, all: readonly CertificateView[]): boolean {
  return all.every((view) => !off.has(view.studentId));
}
