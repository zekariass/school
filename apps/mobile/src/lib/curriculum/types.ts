import type { components } from '@school/api-client';

type S = components['schemas'];

/** What the school's curriculum switch says for the reader (`enabled` false while the feature is off). */
export type CurriculumCapabilities = S['CurriculumCapabilities'];

/** A teacher's decision: the student's current level on one objective (the newest decision). */
export type Mastery = S['CurriculumMastery'];
export type MasteryPage = S['CursorPageCurriculumMastery'];

/** A result, a quiz attempt or a portfolio item that touched an objective. Evidence is not mastery. */
export type Evidence = S['CurriculumEvidence'];
export type EvidencePage = S['CursorPageCurriculumEvidence'];

export type Objective = S['CurriculumObjective'];
export type ObjectivePage = S['CursorPageCurriculumObjective'];

export type MasteryLevel = S['RecordMasteryRequest']['level'];
export type EvidenceSource = Evidence['source'];

/** Text the API keeps per language (`{ en: '…', am: '…' }`). */
export type Texts = Readonly<Record<string, string>>;
