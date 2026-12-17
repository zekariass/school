/**
 * Group work, from what the API sends. Pure.
 */
import type { AssignmentGroup, ExtensionTarget, RosterEntry, Submission } from './types';

/** The group of one child among those sent (a guardian of two children gets both). */
export const groupOf = (groups: readonly AssignmentGroup[] | undefined, studentId: string | undefined): AssignmentGroup | undefined =>
  groups?.find((group) => group.members.some((member) => member.studentId === studentId));

export interface RosterRow {
  key: string;
  /** The row the actions and the state come from (a group's members all carry the same shared attempt). */
  entry: RosterEntry;
  /** The group's label, or the student's name. */
  name: string | undefined;
  /** The members' names of a group row. */
  members: string[];
  /** Whom an extension of this row is for; none for a student without a group in group work. */
  target: ExtensionTarget | undefined;
}

/** The roster as a teacher works through it: one row per student, or in group work one row per group. */
export function rosterRows(entries: readonly RosterEntry[], groupWork: boolean): RosterRow[] {
  const rows: RosterRow[] = [];
  const byGroup = new Map<string, RosterRow>();
  for (const entry of entries) {
    const student = entry.displayName?.trim() || undefined;
    if (!groupWork) {
      rows.push({ key: entry.studentId, entry, name: student, members: [], target: { studentId: entry.studentId } });
      continue;
    }
    if (!entry.groupId) {
      rows.push({ key: entry.studentId, entry, name: student, members: [], target: undefined });
      continue;
    }
    const known = byGroup.get(entry.groupId);
    if (known) {
      if (student) known.members.push(student);
      continue;
    }
    const row: RosterRow = { key: entry.groupId, entry, name: entry.groupName, members: student ? [student] : [], target: { groupId: entry.groupId } };
    byGroup.set(entry.groupId, row);
    rows.push(row);
  }
  return rows;
}

/** The draft a form was filled from: its id and the version an edit of a group's shared work must name. */
export const pinDraft = (draft: Pick<Submission, 'id' | 'version' | 'status'> | undefined): DraftPin | null =>
  draft && draft.status === 'DRAFT' ? { id: draft.id, version: draft.version ?? 0 } : null;

export interface DraftPin {
  id: string;
  version: number;
}

/** A teammate wrote since the form was filled. */
export function changedByGroup(base: DraftPin | null, draft: Pick<Submission, 'id' | 'version'> | undefined): boolean {
  return !!draft && (draft.id !== base?.id || (draft.version ?? 0) > base.version);
}
