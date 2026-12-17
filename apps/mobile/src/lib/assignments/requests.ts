import { api } from '@/lib/api';
import { assertOk, request, unwrap } from '@/lib/api-error';

import { ASSIGNMENTS_PAGE_SIZE } from './keys';
import type {
  Assignment,
  AssignmentGroup,
  AssignmentStatus,
  ClassPage,
  Extension,
  ExtensionBody,
  ExtensionPage,
  MarkStatus,
  ReviewAction,
  RosterPage,
  StudentEntryPage,
  Submission,
  SubmissionRequest,
} from './types';

/**
 * One call per endpoint of the assignments, typed from the generated client. Nothing here carries an `Idempotency-Key`: the
 * hand-in is made idempotent by its `clientOpId` (the API answers a replay before any other rule).
 */

const page = (cursor: string | undefined, limit: number = ASSIGNMENTS_PAGE_SIZE) => ({ limit, ...(cursor ? { cursor } : {}) });
const one = (schoolId: string, assignmentId: string) => ({ params: { path: { schoolId, assignmentId } } });

// --- reading ---------------------------------------------------------------------------------------------------------

export const fetchStudentList = (schoolId: string, studentId: string, cursor?: string, limit?: number): Promise<StudentEntryPage> =>
  request(async () =>
    unwrap(await api.GET('/api/v1/schools/{schoolId}/students/{studentId}/assignments', { params: { path: { schoolId, studentId }, query: page(cursor, limit) } })),
  );

export const fetchClassList = (schoolId: string, classId: string, status: AssignmentStatus | null, cursor?: string, limit?: number): Promise<ClassPage> =>
  request(async () =>
    unwrap(
      await api.GET('/api/v1/schools/{schoolId}/classes/{classId}/assignments', {
        params: { path: { schoolId, classId }, query: { ...page(cursor, limit), ...(status ? { status } : {}) } },
      }),
    ),
  );

export const fetchAssignment = (schoolId: string, assignmentId: string): Promise<Assignment> =>
  request(async () => unwrap(await api.GET('/api/v1/schools/{schoolId}/assignments/{assignmentId}', one(schoolId, assignmentId))));

/** The attempts of one student at one assignment that the caller may read (an empty list when there is none). */
export const fetchAttempts = (schoolId: string, assignmentId: string, studentId: string): Promise<Submission[]> =>
  request(async () =>
    unwrap(await api.GET('/api/v1/schools/{schoolId}/assignments/{assignmentId}/students/{studentId}/submissions', { params: { path: { schoolId, assignmentId, studentId } } })),
  );

/** The roster of a reviewing teacher: every addressed student with the latest handed-in attempt, or NOT_STARTED. */
export const fetchRoster = (schoolId: string, assignmentId: string, cursor?: string): Promise<RosterPage> =>
  request(async () =>
    unwrap(
      await api.GET('/api/v1/schools/{schoolId}/assignments/{assignmentId}/submissions', {
        params: { path: { schoolId, assignmentId }, query: page(cursor, 50) },
      }),
    ),
  );

// --- handing in (idempotent by clientOpId) -----------------------------------------------------------------------------

export const createSubmission = (schoolId: string, assignmentId: string, body: SubmissionRequest): Promise<Submission> =>
  request(async () => unwrap(await api.POST('/api/v1/schools/{schoolId}/assignments/{assignmentId}/submissions', { ...one(schoolId, assignmentId), body })));

export const updateSubmission = (schoolId: string, assignmentId: string, submissionId: string, body: { textContent?: string; mediaIds?: string[]; expectedVersion?: number }): Promise<Submission> =>
  request(async () =>
    unwrap(await api.PATCH('/api/v1/schools/{schoolId}/assignments/{assignmentId}/submissions/{submissionId}', { params: { path: { schoolId, assignmentId, submissionId } }, body })),
  );

export const submitSubmission = (schoolId: string, assignmentId: string, submissionId: string): Promise<Submission> =>
  request(async () =>
    unwrap(await api.POST('/api/v1/schools/{schoolId}/assignments/{assignmentId}/submissions/{submissionId}/submit', { params: { path: { schoolId, assignmentId, submissionId } } })),
  );

// --- a reviewing teacher -----------------------------------------------------------------------------------------------

export const reviewSubmission = (schoolId: string, assignmentId: string, submissionId: string, action: ReviewAction, feedback: string | undefined): Promise<Submission> =>
  request(async () =>
    unwrap(
      await api.POST('/api/v1/schools/{schoolId}/assignments/{assignmentId}/submissions/{submissionId}/review', {
        params: { path: { schoolId, assignmentId, submissionId } },
        body: { action, ...(feedback ? { feedback } : {}) },
      }),
    ),
  );

export const markStudent = (schoolId: string, assignmentId: string, studentId: string, status: MarkStatus): Promise<Submission> =>
  request(async () =>
    unwrap(
      await api.PUT('/api/v1/schools/{schoolId}/assignments/{assignmentId}/students/{studentId}/mark', {
        params: { path: { schoolId, assignmentId, studentId } },
        body: { status },
      }),
    ),
  );

export const unmarkStudent = (schoolId: string, assignmentId: string, studentId: string): Promise<void> =>
  request(async () =>
    assertOk(await api.DELETE('/api/v1/schools/{schoolId}/assignments/{assignmentId}/students/{studentId}/mark', { params: { path: { schoolId, assignmentId, studentId } } })),
  );

// --- group work and individual deadlines -------------------------------------------------------------------------------

/** The groups as the caller may read them: their own (a student), their child's with that child only (a guardian). */
export const fetchGroups = (schoolId: string, assignmentId: string): Promise<AssignmentGroup[]> =>
  request(async () => unwrap(await api.GET('/api/v1/schools/{schoolId}/assignments/{assignmentId}/groups', one(schoolId, assignmentId))));

export const fetchExtensions = (schoolId: string, assignmentId: string): Promise<ExtensionPage> =>
  request(async () =>
    unwrap(await api.GET('/api/v1/schools/{schoolId}/assignments/{assignmentId}/extensions', { params: { path: { schoolId, assignmentId }, query: page(undefined, 100) } })),
  );

export const putExtension = (schoolId: string, assignmentId: string, body: ExtensionBody): Promise<Extension> =>
  request(async () => unwrap(await api.PUT('/api/v1/schools/{schoolId}/assignments/{assignmentId}/extensions', { ...one(schoolId, assignmentId), body })));

export const deleteExtension = (schoolId: string, assignmentId: string, extensionId: string): Promise<void> =>
  request(async () =>
    assertOk(await api.DELETE('/api/v1/schools/{schoolId}/assignments/{assignmentId}/extensions/{extensionId}', { params: { path: { schoolId, assignmentId, extensionId } } })),
  );
