import { EXAMS_ROOT } from '@/lib/exams/keys';

/**
 * Query keys of a guardian's view of a child's exams. The list (titles, times, states, two flags) is children's data: it lives in
 * memory only, under the existing `exams` root, which `isPersistableExamQuery` keeps out of the persisted cache.
 */
export const familyExamsKey = (schoolId: string, studentId: string) => [EXAMS_ROOT, 'family', schoolId, studentId] as const;
/** One cheap read that tells whether this child has any exam in this school. */
export const familyExamsProbeKey = (schoolId: string, studentId: string) => [EXAMS_ROOT, 'family-probe', schoolId, studentId] as const;
