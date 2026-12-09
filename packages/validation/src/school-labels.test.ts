import { describe, expect, it } from 'vitest';
import { schoolLabelOf, schoolLabelsFor } from './school-labels';

const m = (schoolId: string, schoolName: string) => ({ schoolId, schoolName });

describe('schoolLabelsFor', () => {
  it('is empty for one school, however many roles point at it', () => {
    const labels = schoolLabelsFor({ memberships: [m('a', 'Alpha')], scopes: [{ schoolName: 'Alpha', scope: { schoolId: 'a' } }] });
    expect(labels.size).toBe(0);
    expect(schoolLabelOf(labels, 'a')).toBeNull();
  });

  it('names schools from memberships and grants when there are several', () => {
    const labels = schoolLabelsFor({
      memberships: [m('a', 'Alpha')],
      scopes: [{ schoolName: 'Beta', scope: { schoolId: 'b' } }],
    });
    expect(schoolLabelOf(labels, 'a')).toBe('Alpha');
    expect(schoolLabelOf(labels, 'b')).toBe('Beta');
    expect(schoolLabelOf(labels, 'zzz')).toBeNull();
    expect(schoolLabelOf(labels, undefined)).toBeNull();
  });

  it('copes with nothing', () => {
    expect(schoolLabelsFor(undefined).size).toBe(0);
    expect(schoolLabelsFor({}).size).toBe(0);
  });
});
