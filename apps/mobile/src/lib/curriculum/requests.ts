import { api } from '@/lib/api';
import { request, unwrap } from '@/lib/api-error';

import { CURRICULUM_PAGE_SIZE } from './keys';
import type { CurriculumCapabilities, EvidencePage, Mastery, MasteryLevel, MasteryPage, ObjectivePage } from './types';

/**
 * One call per endpoint of curriculum progress that the phone uses, typed from the generated client. The API authorizes every
 * read: the student, their teachers and their guardians read a child's levels and evidence; everybody else gets the same 404
 * as for a child that does not exist.
 */

export const fetchCapabilities = (schoolId: string): Promise<CurriculumCapabilities> =>
  request(async () => unwrap(await api.GET('/api/v1/schools/{schoolId}/curriculum/capabilities', { params: { path: { schoolId } } })));

/** The child's current level on each objective, by objective (the API's order). */
export const fetchMastery = (schoolId: string, studentId: string, cursor?: string, limit: number = CURRICULUM_PAGE_SIZE): Promise<MasteryPage> =>
  request(async () =>
    unwrap(
      await api.GET('/api/v1/schools/{schoolId}/curriculum/students/{studentId}/mastery', {
        params: { path: { schoolId, studentId }, query: { limit, ...(cursor ? { cursor } : {}) } },
      }),
    ),
  );

/** The results, quiz attempts and portfolio items that touched an objective, newest first. Every read of it is audited by the API. */
export const fetchEvidence = (schoolId: string, studentId: string, cursor?: string): Promise<EvidencePage> =>
  request(async () =>
    unwrap(
      await api.GET('/api/v1/schools/{schoolId}/curriculum/students/{studentId}/evidence', {
        params: { path: { schoolId, studentId }, query: { limit: CURRICULUM_PAGE_SIZE, ...(cursor ? { cursor } : {}) } },
      }),
    ),
  );

/** Objectives a teacher may tag: the search the API offers staff (two characters at least). */
export const searchObjectives = (schoolId: string, q: string): Promise<ObjectivePage> =>
  request(async () => unwrap(await api.GET('/api/v1/schools/{schoolId}/curriculum/objectives/search', { params: { path: { schoolId }, query: { q, limit: CURRICULUM_PAGE_SIZE } } })));

/** A teacher's decision about one student on one objective. One `Idempotency-Key` per decision, made by the sheet. */
export const recordMastery = (
  schoolId: string,
  body: { studentId: string; objectiveId: string; level: MasteryLevel; basisNote?: string | undefined },
  { idempotencyKey }: { idempotencyKey: string },
): Promise<Mastery> =>
  request(async () =>
    unwrap(
      await api.POST('/api/v1/schools/{schoolId}/curriculum/mastery', {
        params: { path: { schoolId } },
        body: { studentId: body.studentId, objectiveId: body.objectiveId, level: body.level, ...(body.basisNote ? { basisNote: body.basisNote } : {}) },
        headers: { 'Idempotency-Key': idempotencyKey },
      }),
    ),
  );
