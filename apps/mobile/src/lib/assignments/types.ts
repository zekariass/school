import type { components } from '@school/api-client';

type S = components['schemas'];

export type Assignment = S['AssignmentView'];
export type AssignmentCapabilities = S['AssignmentCapabilities'];
export type AssignmentStatus = Assignment['status'];
export type AssignmentType = Assignment['assignmentType'];
export type SubmissionType = Assignment['submissionTypes'][number];
export type AssignmentFile = S['AssignmentFileView'];
export type Submission = S['SubmissionView'];
export type SubmissionStatus = Submission['status'];
export type SubmissionCapabilities = S['SubmissionCapabilities'];
export type StudentEntry = S['StudentAssignmentEntry'];
export type StudentEntryPage = S['CursorPageStudentAssignmentEntry'];
export type ClassPage = S['CursorPageAssignmentView'];
export type RosterEntry = S['SubmissionRosterEntry'];
export type RosterPage = S['CursorPageSubmissionRosterEntry'];
export type SubmissionRequest = S['SubmissionRequest'];
export type ReviewAction = S['SubmissionReviewRequest']['action'];
export type MarkStatus = S['SubmissionMarkRequest']['status'];
export type AssignmentGroup = S['AssignmentGroupView'];
export type Extension = S['AssignmentExtensionView'];
export type ExtensionPage = S['CursorPageAssignmentExtensionView'];
export type ExtensionBody = S['AssignmentExtensionRequest'];
export type ExtensionReason = ExtensionBody['reasonCode'];
export type ExtensionTarget = { studentId: string } | { groupId: string };
export type Contribution = S['SubmissionContributorView'];
