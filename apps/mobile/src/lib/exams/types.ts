import type { components } from '@school/api-client';

type S = components['schemas'];

/** What a student receives of an exam: the card (no question), the session of an attempt, one page of the paper, a save's answer. */
export type ExamCard = S['ExamCard'];
export type ExamCardPage = S['CursorPageExamCard'];
export type ExamSession = S['ExamSession'];
export type ExamPage = S['ExamPage'];
export type ExamSaved = S['ExamSaved'];
export type ExamSignalEntry = S['ExamSignalEntry'];
export type ExamClientSignal = ExamSignalEntry['type'];
