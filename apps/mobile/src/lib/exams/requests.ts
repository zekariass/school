import { api } from '@/lib/api';
import { assertOk, request, unwrap } from '@/lib/api-error';
import type { AnswerEntry } from '@/lib/quizzes/types';

import { EXAM_CARDS_PAGE_SIZE } from './keys';
import type { ExamCardPage, ExamPage, ExamSaved, ExamSession, ExamSignalEntry } from './types';

/**
 * The student's own exam calls, and only those: nothing of the teacher's side (the class's sitting settings) and no solution
 * endpoint. The device key and the access code travel in request bodies, never in a path or a query string. No call carries an
 * `Idempotency-Key`: starting resumes, saving is made safe by its sequence, handing in is idempotent.
 */

export const fetchExamCards = (schoolId: string, cursor?: string, limit: number = EXAM_CARDS_PAGE_SIZE): Promise<ExamCardPage> =>
  request(async () => unwrap(await api.GET('/api/v1/schools/{schoolId}/exams', { params: { path: { schoolId }, query: { limit, ...(cursor ? { cursor } : {}) } } })));

export const startExam = (schoolId: string, sittingId: string, deviceKey: string, accessCode?: string, attemptId?: string): Promise<ExamSession> =>
  request(async () =>
    unwrap(await api.POST('/api/v1/schools/{schoolId}/exams/{sittingId}/start', { params: { path: { schoolId, sittingId } }, body: { deviceKey, ...(accessCode ? { accessCode } : {}), ...(attemptId ? { attemptId } : {}) } })),
  );

export const fetchExamPage = (schoolId: string, sittingId: string, deviceKey: string, page: number): Promise<ExamPage> =>
  request(async () => unwrap(await api.POST('/api/v1/schools/{schoolId}/exams/{sittingId}/paper', { params: { path: { schoolId, sittingId } }, body: { deviceKey, page } })));

export const saveExamAnswers = (schoolId: string, sittingId: string, deviceKey: string, attemptId: string, sequence: number, answers: AnswerEntry[]): Promise<ExamSaved> =>
  request(async () => unwrap(await api.PUT('/api/v1/schools/{schoolId}/exams/{sittingId}/answers', { params: { path: { schoolId, sittingId } }, body: { deviceKey, attemptId, sequence, answers } })));

export const submitExam = (schoolId: string, sittingId: string, deviceKey: string, attemptId: string): Promise<ExamSession> =>
  request(async () => unwrap(await api.POST('/api/v1/schools/{schoolId}/exams/{sittingId}/submit', { params: { path: { schoolId, sittingId } }, body: { deviceKey, attemptId } })));

export const reportExamSignals = (schoolId: string, sittingId: string, deviceKey: string, attemptId: string, signals: ExamSignalEntry[]): Promise<void> =>
  request(async () => assertOk(await api.POST('/api/v1/schools/{schoolId}/exams/{sittingId}/signals', { params: { path: { schoolId, sittingId } }, body: { deviceKey, attemptId, signals } })));
