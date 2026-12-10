/**
 * Query keys of the tutor marketplace screens (M44): the learners a family added or is linked to (children's first names, ages and
 * grades), the tutors a family saved, the free times of a tutor and the tutor's own services. All of it stays in memory only:
 * nothing under this root is written to the phone, and `clearTutoringMemory()` removes it at sign-out.
 */

export const TUTORING_ROOT = 'tutoring';

export const learnersKey = [TUTORING_ROOT, 'learners'] as const;
export const savedKey = [TUTORING_ROOT, 'saved'] as const;
export const slotsKey = (tutorId: string, serviceId: string, duration: number, from: string) =>
  [TUTORING_ROOT, 'slots', tutorId, serviceId, duration, from] as const;
export const tutorCapabilitiesKey = [TUTORING_ROOT, 'tutor-capabilities'] as const;
export const ownProfileKey = [TUTORING_ROOT, 'own-profile'] as const;
export const ownServicesKey = [TUTORING_ROOT, 'own-services'] as const;
export const ownPreviewKey = [TUTORING_ROOT, 'own-preview'] as const;
export const timeOffKey = [TUTORING_ROOT, 'time-off'] as const;

export function isPersistableTutoringQuery(queryKey: readonly unknown[]): boolean {
  return queryKey[0] !== TUTORING_ROOT;
}

/** Short: a child's name and grade or a tutor's free times are not kept after the screen is left. */
export const TUTORING_GC_MS = 3 * 60_000;
/** Free times change when somebody books: a minute is the longest they are shown again without asking. */
export const SLOTS_STALE_MS = 60_000;
export const SAVED_STALE_MS = 60_000;
/** The saved list is read whole (at most 200 tutors) so every heart knows its state: this many cards a call, at most this many calls. */
export const SAVED_PAGE_SIZE = 50;
export const SAVED_MAX_PAGES = 4;
