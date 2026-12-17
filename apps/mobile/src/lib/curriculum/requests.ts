import { api } from '@/lib/api';
import { request, unwrap } from '@/lib/api-error';

import { CURRICULUM_PAGE_SIZE } from './keys';
import type {
  BrowseLevel,
  BrowseSubject,
  BrowseTopicPage,
  BrowseVersion,
  CurriculumCapabilities,
  EvidencePage,
  Mastery,
  MasteryLevel,
  MasteryPage,
  ObjectivePage,
  ProgressAvailability,
} from './types';

/**
 * One call per endpoint of curriculum progress that the phone uses, typed from the generated client. The API authorizes every
 * read: the student, their teachers and their guardians read a child's levels and evidence; everybody else gets the same 404
 * as for a child that does not exist.
 */

export const fetchCapabilities = (schoolId: string): Promise<CurriculumCapabilities> =>
  request(async () => unwrap(await api.GET('/api/v1/schools/{schoolId}/curriculum/capabilities', { params: { path: { schoolId } } })));

/** Whether the child's school shows curriculum progress: the one fact a guardian may read before asking for levels (404 for anybody else). */
export const fetchProgressAvailability = (schoolId: string, studentId: string): Promise<ProgressAvailability> =>
  request(async () => unwrap(await api.GET('/api/v1/schools/{schoolId}/curriculum/students/{studentId}/progress-availability', { params: { path: { schoolId, studentId } } })));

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

// --- the browse tree of the objective picker (reference data: staff of a school with the feature on) ----------------------------

/** The versions the school may browse (ACTIVE ones); the tree offers those in force today. At most a handful, so no paging. */
export const fetchBrowseVersions = (schoolId: string): Promise<BrowseVersion[]> =>
  request(async () => unwrap(await api.GET('/api/v1/schools/{schoolId}/curriculum/versions', { params: { path: { schoolId }, query: { includeRetired: false } } })));

/** The subjects of a version (at most 200: the API's own bound). */
export const fetchBrowseSubjects = (schoolId: string, versionId: string): Promise<BrowseSubject[]> =>
  request(async () => unwrap(await api.GET('/api/v1/schools/{schoolId}/curriculum/versions/{versionId}/subjects', { params: { path: { schoolId, versionId } } })));

/** The grades of a version in teaching order (at most 200: the API's own bound). */
export const fetchBrowseLevels = (schoolId: string, versionId: string): Promise<BrowseLevel[]> =>
  request(async () => unwrap(await api.GET('/api/v1/schools/{schoolId}/curriculum/versions/{versionId}/levels', { params: { path: { schoolId, versionId } } })));

/** The topics of a subject and grade: the top-level ones, or the children of `parentTopicId`. */
export const fetchBrowseTopics = (
  schoolId: string,
  scope: { versionId: string; subjectId: string; levelId: string; parentTopicId?: string | undefined },
  cursor?: string,
): Promise<BrowseTopicPage> =>
  request(async () =>
    unwrap(
      await api.GET('/api/v1/schools/{schoolId}/curriculum/versions/{versionId}/topics', {
        params: {
          path: { schoolId, versionId: scope.versionId },
          query: {
            subjectId: scope.subjectId,
            levelId: scope.levelId,
            limit: CURRICULUM_PAGE_SIZE,
            ...(scope.parentTopicId ? { parentTopicId: scope.parentTopicId } : {}),
            ...(cursor ? { cursor } : {}),
          },
        },
      }),
    ),
  );

/** The objectives directly under one topic. */
export const fetchBrowseObjectives = (schoolId: string, versionId: string, topicId: string, cursor?: string): Promise<ObjectivePage> =>
  request(async () =>
    unwrap(
      await api.GET('/api/v1/schools/{schoolId}/curriculum/versions/{versionId}/objectives', {
        params: { path: { schoolId, versionId }, query: { topicId, limit: CURRICULUM_PAGE_SIZE, ...(cursor ? { cursor } : {}) } },
      }),
    ),
  );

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
