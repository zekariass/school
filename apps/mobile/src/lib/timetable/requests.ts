import { api } from '@/lib/api';
import { request, unwrap } from '@/lib/api-error';

import type { TimetableCapabilities, TimetableWeek } from './lessons';

/**
 * One call per endpoint, typed from the generated client. All three are plain reads (no idempotency key); nothing here is
 * persisted. The API decides who may see what: a 404 or 403 is shown as the API's own sentence.
 */

export const fetchCapabilities = (schoolId: string): Promise<TimetableCapabilities> =>
  request(async () => unwrap(await api.GET('/api/v1/schools/{schoolId}/timetable/capabilities', { params: { path: { schoolId } } })));

/** The caller's own lessons between two school-local dates (a guardian names the child). */
export const fetchMyLessons = (schoolId: string, from: string, to: string, studentId: string | null): Promise<TimetableWeek> =>
  request(async () =>
    unwrap(
      await api.GET('/api/v1/schools/{schoolId}/timetable/my', {
        params: { path: { schoolId }, query: { from, to, ...(studentId ? { studentId } : {}) } },
      }),
    ),
  );

/** The Monday-to-Sunday week of a class that holds `date`. */
export const fetchClassWeek = (schoolId: string, classId: string, date: string): Promise<TimetableWeek> =>
  request(async () =>
    unwrap(await api.GET('/api/v1/schools/{schoolId}/classes/{classId}/timetable', { params: { path: { schoolId, classId }, query: { date } } })),
  );
