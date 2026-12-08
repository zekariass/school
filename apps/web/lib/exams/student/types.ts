import type { components } from "@school/api-client";

type S = components["schemas"];

/** What a student receives and sends while sitting an online exam: paper records only, never anything about a solution. */
export type ExamCard = S["ExamCard"];
export type ExamSession = S["ExamSession"];
export type ExamPage = S["ExamPage"];
export type ExamSaved = S["ExamSaved"];
export type ExamSignalEntry = S["ExamSignalEntry"];
export type ExamClientSignal = ExamSignalEntry["type"];
