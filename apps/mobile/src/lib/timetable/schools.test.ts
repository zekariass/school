import { describe, expect, it } from 'vitest';

import { candidateSchools, childrenAt, chooseChild, chooseSchool, enabledSchools, schoolOfClass, toChildRefs, type ChildRef } from './schools';

const child = (over: Partial<ChildRef> & { studentId: string }): ChildRef => ({ name: over.studentId, canViewAcademics: true, schools: [], classes: [], ...over });
const caps = (enabled: boolean, timeZone = 'Africa/Nairobi', canManage = false) => ({ enabled, timeZone, canManage, generatorEnabled: false });

describe('candidate schools', () => {
  it('offers a guardian only the schools of children whose link allows academics', () => {
    const kids = [
      child({ studentId: 'a', schools: [{ id: 's1', name: 'One' }] }),
      child({ studentId: 'b', canViewAcademics: false, schools: [{ id: 's2', name: 'Two' }] }),
      child({ studentId: 'c', schools: [{ id: 's1', name: 'One' }, { id: 's3', name: 'Three' }] }),
    ];
    expect(candidateSchools('guardian', [{ schoolId: 'sx' }], kids).map((s) => s.id)).toEqual(['s1', 's3']);
  });

  it('offers everybody else the schools of their memberships, once each', () => {
    const memberships = [{ schoolId: 's1', schoolName: 'One' }, { schoolId: 's1', schoolName: 'One' }, { schoolId: 's2' }];
    expect(candidateSchools('other', memberships, [])).toEqual([
      { id: 's1', name: 'One' },
      { id: 's2', name: '' },
    ]);
  });
});

describe('enabled schools', () => {
  const candidates = [{ id: 's1', name: 'One' }, { id: 's2', name: 'Two' }, { id: 's3', name: 'Three' }];

  it('keeps only schools whose capabilities say enabled (off, unknown and failed ones are not offered)', () => {
    const map = new Map([
      ['s1', caps(true, 'Africa/Nairobi', true)],
      ['s2', caps(false)],
    ]);
    expect(enabledSchools(candidates, map)).toEqual([{ id: 's1', name: 'One', timeZone: 'Africa/Nairobi', canManage: true }]);
    expect(enabledSchools(candidates, new Map())).toEqual([]);
  });

  it('chooses the school asked for, else the first', () => {
    const schools = enabledSchools(candidates, new Map([['s1', caps(true)], ['s2', caps(true)]]));
    expect(chooseSchool(schools, 's2')?.id).toBe('s2');
    expect(chooseSchool(schools, 'zzz')?.id).toBe('s1');
    expect(chooseSchool([], 's1')).toBeNull();
  });
});

describe('children', () => {
  const kids = [
    child({ studentId: 'a', schools: [{ id: 's1', name: 'One' }] }),
    child({ studentId: 'b', canViewAcademics: false, schools: [{ id: 's1', name: 'One' }] }),
    child({ studentId: 'c', schools: [{ id: 's2', name: 'Two' }] }),
  ];

  it('lists the viewable children of a school', () => {
    expect(childrenAt(kids, 's1').map((c) => c.studentId)).toEqual(['a']);
    expect(childrenAt(kids, 's2').map((c) => c.studentId)).toEqual(['c']);
  });

  it('chooses the child asked for, else the first', () => {
    expect(chooseChild(kids, 'c')?.studentId).toBe('c');
    expect(chooseChild(kids, null)?.studentId).toBe('a');
    expect(chooseChild([], 'a')).toBeNull();
  });

  it('maps the API’s children', () => {
    const refs = toChildRefs([
      {
        studentId: 'a',
        givenName: '',
        displayName: 'Abebe K',
        permissions: { canViewAcademics: true },
        schools: [{ schoolId: 's1', schoolName: 'One', classes: [{ classId: 'k1' }] }],
      },
    ]);
    expect(refs).toEqual([{ studentId: 'a', name: 'Abebe K', canViewAcademics: true, schools: [{ id: 's1', name: 'One' }], classes: [{ classId: 'k1', schoolId: 's1' }] }]);
  });
});

describe('the school of a class', () => {
  it('finds it in the person’s own classes, then in a child’s', () => {
    const kids = [child({ studentId: 'a', classes: [{ classId: 'k2', schoolId: 's9' }] })];
    expect(schoolOfClass('k1', [{ id: 'k1', schoolId: 's1' }], kids)).toBe('s1');
    expect(schoolOfClass('k2', [{ id: 'k1', schoolId: 's1' }], kids)).toBe('s9');
    expect(schoolOfClass('k3', [], kids)).toBeNull();
  });
});
