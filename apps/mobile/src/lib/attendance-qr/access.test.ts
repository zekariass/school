import { describe, expect, it } from 'vitest';

import { membershipCampusIds, staffManagerSchools, staffMemberSchools, studentSchools, type QrAccessInput } from './access';

const SCHOOL_A = 'aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa';
const SCHOOL_B = 'bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb';
const CAMPUS = 'cccccccc-cccc-4ccc-8ccc-cccccccccccc';

const me = (input: QrAccessInput): QrAccessInput => input;

describe('who gets which QR entry point (from /me only)', () => {
  it('a student checks in at the schools where they are a student', () => {
    const student = me({ memberships: [{ schoolId: SCHOOL_A, schoolName: 'A', type: 'STUDENT' }] });
    expect(studentSchools(student)).toEqual([{ schoolId: SCHOOL_A, schoolName: 'A' }]);
    expect(staffMemberSchools(student)).toEqual([]);
    expect(staffManagerSchools(student)).toEqual([]);
  });

  it('a teacher or other staff member scans the staff code; a guardian does neither', () => {
    const teacher = me({ memberships: [{ schoolId: SCHOOL_A, schoolName: 'A', type: 'TEACHER' }, { schoolId: SCHOOL_B, schoolName: 'B', type: 'STAFF' }] });
    expect(staffMemberSchools(teacher).map((school) => school.schoolId)).toEqual([SCHOOL_A, SCHOOL_B]);
    expect(studentSchools(teacher)).toEqual([]);
    const guardian = me({ memberships: [{ schoolId: SCHOOL_A, schoolName: 'A', type: 'GUARDIAN' }] });
    expect(studentSchools(guardian)).toEqual([]);
    expect(staffMemberSchools(guardian)).toEqual([]);
  });

  it('only a staff-attendance manager (school scope) shows the staff code and scans staff cards', () => {
    const manager = me({ scopes: [{ permissions: ['school.staff_attendance.manage'], schoolName: 'A', scope: { type: 'SCHOOL', schoolId: SCHOOL_A } }] });
    expect(staffManagerSchools(manager)).toEqual([{ schoolId: SCHOOL_A, schoolName: 'A' }]);
    const reader = me({ scopes: [{ permissions: ['school.staff_attendance.read'], schoolName: 'A', scope: { type: 'SCHOOL', schoolId: SCHOOL_A } }] });
    expect(staffManagerSchools(reader)).toEqual([]);
    const campusAdmin = me({ scopes: [{ permissions: ['school.staff_attendance.manage'], scope: { type: 'CAMPUS' } }] });
    expect(staffManagerSchools(campusAdmin)).toEqual([]);
  });

  it("names a campus only from the person's own memberships", () => {
    const staff = me({ memberships: [{ schoolId: SCHOOL_A, type: 'STAFF', campusId: CAMPUS }, { schoolId: SCHOOL_B, type: 'STAFF' }] });
    expect(membershipCampusIds(staff, SCHOOL_A)).toEqual([CAMPUS]);
    expect(membershipCampusIds(staff, SCHOOL_B)).toEqual([]);
    expect(membershipCampusIds(undefined, SCHOOL_A)).toEqual([]);
  });
});
