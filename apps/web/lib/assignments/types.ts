import type { components } from "@school/api-client";

type S = components["schemas"];

/**
 * The assignment views, written by hand from the API's records (`AssignmentModels.java`).
 *
 * Why not the generated ones: the fee module also has records named `AssignmentView` and `AssignmentRequest`, OpenAPI
 * schema names must be unique and the generated `schema.ts` keeps the fee version for both names (and has no
 * `AssignmentCapabilities`), so `components["schemas"]["AssignmentView"]` is the wrong shape for this module. The
 * submission side (`SubmissionView`, `SubmissionRequest`, `SubmissionCapabilities`, `AssignmentFileView`, ...) is
 * generated correctly and used as it is. When the backend gives the fee records their own schema names, replace the
 * types below with `S["AssignmentView"]` etc. and delete the casts in `queries.ts`.
 */
export type AssignmentType = "HOMEWORK" | "CLASSWORK" | "PROJECT" | "REVISION" | "OTHER";
export type AssignmentStatus = "DRAFT" | "SCHEDULED" | "PUBLISHED" | "CLOSED" | "ARCHIVED";
export type SubmissionType = "TEXT" | "PHOTO" | "FILE";
export type AssignmentMode = "DRAFT" | "PUBLISH";

export type AssignmentFile = S["AssignmentFileView"];
export type Submission = S["SubmissionView"];
export type SubmissionStatus = Submission["status"];
export type SubmissionCapabilities = S["SubmissionCapabilities"];
export type RosterEntry = S["SubmissionRosterEntry"];
export type ReviewAction = S["SubmissionReviewRequest"]["action"];
export type MarkStatus = S["SubmissionMarkRequest"]["status"];
export type ObjectiveTag = S["CurriculumObjectiveTag"];
export type Objective = S["CurriculumObjective"];

export interface AssignmentCapabilities {
  canEdit: boolean;
  canPublish: boolean;
  canClose: boolean;
  canArchive: boolean;
  canDelete: boolean;
  canReview: boolean;
  canSubmit: boolean;
}

export interface Assignment {
  id: string;
  schoolId: string;
  classId: string;
  className?: string;
  subjectId?: string;
  subjectName?: string;
  academicPeriodId?: string;
  assignmentType: AssignmentType;
  title: string;
  instructions?: string;
  submissionTypes: SubmissionType[];
  publishAt?: string;
  dueAt?: string;
  allowLate: boolean;
  lateUntil?: string;
  maxAttempts: number;
  assignedToAll: boolean;
  status: AssignmentStatus;
  publishedAt?: string;
  closedAt?: string;
  createdBy: string;
  createdAt: string;
  files: AssignmentFile[];
  /** Only for the class's teachers, and only when the assignment is not for the whole class. */
  targetStudentIds?: string[];
  acceptingSubmissions: boolean;
  capabilities: AssignmentCapabilities;
}

export interface StudentAssignmentEntry {
  assignment: Assignment;
  latest?: Submission;
  attempts: number;
  canStartAttempt: boolean;
}

export interface AssignmentCreate {
  classId: string;
  subjectId?: string;
  assignmentType: AssignmentType;
  title: string;
  instructions?: string;
  submissionTypes?: SubmissionType[];
  publishAt?: string;
  dueAt?: string;
  allowLate?: boolean;
  lateUntil?: string;
  maxAttempts?: number;
  targetStudentIds?: string[];
  mediaIds?: string[];
  mode?: AssignmentMode;
}

export interface AssignmentUpdate {
  assignmentType?: AssignmentType;
  subjectId?: string;
  title?: string;
  instructions?: string;
  submissionTypes?: SubmissionType[];
  publishAt?: string;
  dueAt?: string;
  clearDueAt?: boolean;
  allowLate?: boolean;
  lateUntil?: string;
  clearLateUntil?: boolean;
  maxAttempts?: number;
  targetStudentIds?: string[];
  assignToAll?: boolean;
  mediaIds?: string[];
}

export interface Page<T> {
  items: T[];
  nextCursor?: string | null;
}
