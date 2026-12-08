import type { components } from "@school/api-client";

type S = components["schemas"];

export type AssignmentType = S["AssignmentView"]["assignmentType"];
export type AssignmentStatus = S["AssignmentView"]["status"];
export type SubmissionType = S["AssignmentView"]["submissionTypes"][number];
export type AssignmentMode = NonNullable<S["AssignmentRequest"]["mode"]>;

export type AssignmentFile = S["AssignmentFileView"];
export type Submission = S["SubmissionView"];
export type SubmissionStatus = Submission["status"];
export type SubmissionCapabilities = S["SubmissionCapabilities"];
export type RosterEntry = S["SubmissionRosterEntry"];
export type ReviewAction = S["SubmissionReviewRequest"]["action"];
export type MarkStatus = S["SubmissionMarkRequest"]["status"];
export type ObjectiveTag = S["CurriculumObjectiveTag"];
export type Objective = S["CurriculumObjective"];

export type AssignmentCapabilities = S["AssignmentCapabilities"];
export type Assignment = S["AssignmentView"];
export type StudentAssignmentEntry = S["StudentAssignmentEntry"];
export type AssignmentCreate = S["AssignmentRequest"];
export type AssignmentUpdate = S["AssignmentUpdateRequest"];

export type GradebookLink = S["GradingAssignmentLink"];
export type GradebookLinkRequest = S["GradingAssignmentLinkRequest"];
export type AssignmentDeadline = S["AssignmentDeadlineView"];
export type AssignmentGroup = S["AssignmentGroupView"];
export type GroupMember = S["AssignmentGroupMemberView"];
export type GroupMarkBody = S["AssignmentGroupMarkRequest"];
export type Extension = S["AssignmentExtensionView"];
export type ExtensionBody = S["AssignmentExtensionRequest"];
export type ExtensionReason = ExtensionBody["reasonCode"];
export type Contribution = S["SubmissionContributorView"];
