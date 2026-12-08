import type { Assignment, AssignmentDeadline } from "./types";

/**
 * The deadline a family is shown: the one the API worked out for that child (`myDeadlines`, with their own or their group's
 * extension applied), never the assignment's `dueAt`, which is the teacher's. Null when the API sent none for the child: then
 * nothing about a date is said.
 */
export function familyDeadline(assignment: Pick<Assignment, "myDeadlines">, studentId: string): AssignmentDeadline | null {
  return assignment.myDeadlines?.find((d) => d.studentId === studentId) ?? null;
}
