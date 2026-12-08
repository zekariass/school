import { describe, expect, it } from 'vitest';

import { extensionBody, initialPick, pickAfter, pickProblem, shownDeadline } from './deadline';
import { changedByGroup, groupOf, pinDraft, rosterRows } from './groups';
import { rosterActions } from './model';
import type { AssignmentGroup, Extension, RosterEntry } from './types';

const assignment = {
  dueAt: '2027-01-10T12:00:00Z',
  myDeadlines: [{ studentId: 'one', dueAt: '2027-01-15T12:00:00Z', extended: true, accepting: true }],
};

describe('the deadline shown', () => {
  it('is the child’s own for a family, the assignment’s for a teacher, and nothing for a child not listed', () => {
    expect(shownDeadline(assignment, { teacher: false, studentId: 'one' })).toEqual({ dueAt: '2027-01-15T12:00:00Z', lateUntil: undefined, extended: true });
    expect(shownDeadline(assignment, { teacher: true })?.dueAt).toBe('2027-01-10T12:00:00Z');
    expect(shownDeadline(assignment, { teacher: false, studentId: 'two' })).toBeNull();
    expect(shownDeadline(assignment, { teacher: false })).toBeNull();
  });
});

describe('the extension sheet', () => {
  const zone = 'Africa/Nairobi';
  const now = Date.parse('2027-01-05T00:00:00Z');

  it('starts one day after the assignment’s date at the same school time, or tomorrow when that has passed', () => {
    expect(initialPick(assignment.dueAt, undefined, zone, now)).toEqual({ date: '2027-01-11', minutes: 15 * 60 });
    expect(pickAfter(assignment.dueAt, 1, zone, Date.parse('2027-02-01T09:00:00Z'))).toEqual({ date: '2027-02-02', minutes: 15 * 60 });
  });

  it('refuses a time that has passed or is not later', () => {
    expect(pickProblem({ date: '2027-01-04', minutes: 0 }, assignment.dueAt, zone, now)).toBe('past');
    expect(pickProblem({ date: '2027-01-10', minutes: 15 * 60 }, assignment.dueAt, zone, now)).toBe('notLater');
    expect(pickProblem({ date: '2027-01-11', minutes: 0 }, assignment.dueAt, zone, now)).toBeNull();
  });

  it('sends instants and keeps a late-until only while it is still later', () => {
    const existing = { dueAt: '2027-01-12T12:00:00Z', lateUntil: '2027-01-20T12:00:00Z', reasonCode: 'ILLNESS' } as Extension;
    expect(extensionBody({ studentId: 'one' }, { date: '2027-01-11', minutes: 15 * 60 }, zone, 'ABSENCE', existing)).toEqual({
      studentId: 'one',
      dueAt: '2027-01-11T12:00:00.000Z',
      reasonCode: 'ABSENCE',
      lateUntil: '2027-01-20T12:00:00Z',
    });
    expect(extensionBody({ groupId: 'g' }, { date: '2027-01-21', minutes: 0 }, zone, 'OTHER', existing)).not.toHaveProperty('lateUntil');
  });
});

describe('group work', () => {
  const entry = (studentId: string, groupId?: string): RosterEntry => ({ studentId, displayName: studentId, state: 'NOT_STARTED', groupId, groupName: groupId && 'Team' }) as RosterEntry;

  it('makes one row per group and offers no extension to a student without one', () => {
    const rows = rosterRows([entry('a', 'g'), entry('b', 'g'), entry('c')], true);
    expect(rows.map((row) => [row.key, row.name, row.members, row.target])).toEqual([
      ['g', 'Team', ['a', 'b'], { groupId: 'g' }],
      ['c', 'c', [], undefined],
    ]);
    expect(rosterRows([entry('a')], false)[0]!.target).toEqual({ studentId: 'a' });
  });

  it('never marks a single member missing or excused', () => {
    expect(rosterActions(entry('a', 'g'), true)).toEqual({ review: false, mark: false, unmark: false });
  });

  it('finds the child’s group and notices a teammate’s newer draft', () => {
    const groups = [{ id: 'g', members: [{ studentId: 'one' }] }] as AssignmentGroup[];
    expect(groupOf(groups, 'one')?.id).toBe('g');
    expect(groupOf(groups, 'two')).toBeUndefined();
    const base = pinDraft({ id: 's', version: 2, status: 'DRAFT' });
    expect(changedByGroup(base, { id: 's', version: 2 })).toBe(false);
    expect(changedByGroup(base, { id: 's', version: 3 })).toBe(true);
    expect(changedByGroup(null, { id: 's', version: 0 })).toBe(true);
    expect(changedByGroup(base, undefined)).toBe(false);
  });
});
