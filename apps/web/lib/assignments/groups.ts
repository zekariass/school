import type { AssignmentGroup, GroupMarkBody, GroupMember, RosterEntry, Submission } from "./types";

/** Pure helpers for group work. Who may form, mark or read a group is the API's decision. */

export const MAX_GROUP_NAME = 40;
export const MAX_SCORE = 99999.99;

export type GroupProblem = "nameRequired" | "nameTooLong" | "tooManyMembers";

export function groupProblems(state: { name: string; memberIds: readonly string[] }, max: number | undefined): GroupProblem[] {
  const out: GroupProblem[] = [];
  const name = state.name.trim();
  if (!name) out.push("nameRequired");
  else if ([...name].length > MAX_GROUP_NAME) out.push("nameTooLong");
  if (max !== undefined && state.memberIds.length > max) out.push("tooManyMembers");
  return out;
}

export interface Candidate {
  studentId: string;
  displayName: string;
  /** The label of the other group the student is already in: they cannot be picked. */
  otherGroup?: string;
}

/**
 * Who the teacher can put into a group: the class's students the assignment is addressed to, plus the members the group
 * already has (someone who left the class may stay listed). A student of another group is shown with its label.
 */
export function groupCandidates(
  roster: readonly { studentId: string; displayName: string }[],
  addressed: { assignedToAll?: boolean; targetStudentIds?: readonly string[] },
  groups: readonly AssignmentGroup[],
  groupId?: string,
): Candidate[] {
  const elsewhere = new Map<string, string>();
  for (const group of groups) {
    if (group.id === groupId) continue;
    for (const member of group.members) elsewhere.set(member.studentId, group.name);
  }
  const out: Candidate[] = roster
    .filter((s) => addressed.assignedToAll || (addressed.targetStudentIds ?? []).includes(s.studentId))
    .map((s) => ({ studentId: s.studentId, displayName: s.displayName, otherGroup: elsewhere.get(s.studentId) }));
  const listed = new Set(out.map((c) => c.studentId));
  for (const member of groups.find((g) => g.id === groupId)?.members ?? []) {
    if (!listed.has(member.studentId)) out.push({ studentId: member.studentId, displayName: member.displayName ?? "" });
  }
  return out;
}

/** A score as typed: 0 to 99999.99 with at most two decimals, else null. */
export function parseScore(raw: string): number | null {
  const text = raw.trim().replace(",", ".");
  if (!/^\d{1,5}(\.\d{1,2})?$/.test(text)) return null;
  const value = Number(text);
  return value <= MAX_SCORE ? value : null;
}

export interface MarkForm {
  score: string;
  /** Per member; empty means "the group's mark". */
  own: Record<string, string>;
}

export function markForm(group: Pick<AssignmentGroup, "mark">): MarkForm {
  const own: Record<string, string> = {};
  for (const adjustment of group.mark?.adjustments ?? []) own[adjustment.studentId] = String(adjustment.score);
  return { score: group.mark ? String(group.mark.score) : "", own };
}

/** The request, or null when a typed number is not a score. */
export function markBody(form: MarkForm, members: readonly GroupMember[]): GroupMarkBody | null {
  const score = parseScore(form.score);
  if (score === null) return null;
  const adjustments: NonNullable<GroupMarkBody["adjustments"]> = [];
  for (const member of members) {
    const typed = form.own[member.studentId]?.trim();
    if (!typed) continue;
    const value = parseScore(typed);
    if (value === null) return null;
    adjustments.push({ studentId: member.studentId, score: value });
  }
  return { score, adjustments };
}

/** Each group's latest handed-in attempt, read from the roster rows of its members (the API sends the same one to each). */
export function attemptsByGroup(entries: readonly RosterEntry[]): Map<string, Submission> {
  const out = new Map<string, Submission>();
  for (const entry of entries) if (entry.groupId && entry.latest) out.set(entry.groupId, entry.latest);
  return out;
}

export interface GroupSummary {
  total: number;
  handedIn: number;
  toReview: number;
  notStarted: number;
}

export function summarizeGroups(groups: readonly Pick<AssignmentGroup, "handInStatus">[]): GroupSummary {
  return {
    total: groups.length,
    handedIn: groups.filter((g) => ["SUBMITTED", "RETURNED", "RESUBMIT_REQUESTED"].includes(g.handInStatus)).length,
    toReview: groups.filter((g) => g.handInStatus === "SUBMITTED").length,
    notStarted: groups.filter((g) => g.handInStatus === "NOT_STARTED").length,
  };
}

/** The group of one child in the list the API sent (a guardian of two children gets both groups). */
export function groupOf(groups: readonly AssignmentGroup[] | undefined, studentId: string): AssignmentGroup | undefined {
  return groups?.find((g) => g.members.some((m) => m.studentId === studentId));
}
