import type { components } from "@school/api-client";

type S = components["schemas"];

/** The teacher's side of question banks and online exams. A bank question's detail carries its solution: never a student screen. */
export type Bank = S["QuestionBank"];
export type BankRequest = S["QuestionBankRequest"];
export type BankUpdate = S["QuestionBankUpdateRequest"];
export type BankVisibility = Bank["visibility"];
export type BankQuestionSummary = S["BankQuestionSummary"];
export type BankQuestionDetail = S["BankQuestionDetail"];
export type BankQuestionRequest = S["BankQuestionRequest"];
export type BankQuestionStatus = BankQuestionSummary["status"];
export type ApproveItem = S["BankApproveItem"];
export type ImportResult = S["BankImportResult"];
export type ComposeRequest = S["ExamComposeRequest"];
export type ComposeResult = S["ExamComposeResult"];
export type Draw = S["ExamQuestionDraw"];

export type Sitting = S["ExamSittingDetail"];
export type SittingRequest = S["ExamSittingRequest"];
export type ResultsRelease = Sitting["resultsRelease"];
export type Accommodation = S["ExamAccommodation"];
export type AccommodationRequest = S["ExamAccommodationRequest"];
export type ReasonCode = Accommodation["reasonCode"];
export type LiveStatus = S["ExamLiveStatus"];
export type StudentStatus = S["ExamStudentStatus"];
export type Timeline = S["ExamTimeline"];
export type GradingItem = S["ExamGradingItem"];
