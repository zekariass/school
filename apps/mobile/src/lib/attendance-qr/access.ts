import { staffAttendanceSchools, type StaffAccessInput } from '@/lib/attendance/staff/access';

/**
 * Who gets which QR entry point. Only what `GET /me` says; the API decides again on every call (a student's check-in is
 * refused for anybody who is not an ACTIVE student of the school, a staff code for anybody who is not ACTIVE staff, a staff
 * session for anybody without `school.staff_attendance.manage`). The client never decides who may check in.
 */

export interface MembershipLike {
  readonly schoolId: string;
  readonly schoolName?: string | undefined;
  readonly type: string;
  readonly campusId?: string | undefined;
  readonly timezone?: string | undefined;
}

export interface QrAccessInput extends StaffAccessInput {
  readonly memberships?: readonly MembershipLike[];
}

export interface QrSchool {
  readonly schoolId: string;
  readonly schoolName: string;
}

function schoolsOfType(me: QrAccessInput | undefined, types: readonly string[]): QrSchool[] {
  const byId = new Map<string, QrSchool>();
  for (const membership of me?.memberships ?? []) {
    if (!types.includes(membership.type) || byId.has(membership.schoolId)) continue;
    byId.set(membership.schoolId, { schoolId: membership.schoolId, schoolName: membership.schoolName ?? '' });
  }
  return [...byId.values()];
}

/** The schools where the person is a student: where "Scan the class code" may be tried. */
export const studentSchools = (me: QrAccessInput | undefined): QrSchool[] => schoolsOfType(me, ['STUDENT']);

/** The schools where the person is a teacher or other staff: where "Scan the staff code" may be tried. */
export const staffMemberSchools = (me: QrAccessInput | undefined): QrSchool[] => schoolsOfType(me, ['TEACHER', 'STAFF']);

/** The schools where the person may run staff attendance (open a staff code, scan staff cards). */
export function staffManagerSchools(me: QrAccessInput | undefined): QrSchool[] {
  return staffAttendanceSchools(me)
    .filter((school) => school.canManage)
    .map(({ schoolId, schoolName }) => ({ schoolId, schoolName }));
}

/** The campuses a manager may name for a staff code: those of the memberships the person holds at the school (the API checks). */
export function membershipCampusIds(me: QrAccessInput | undefined, schoolId: string): string[] {
  const ids = new Set<string>();
  for (const membership of me?.memberships ?? []) {
    if (membership.schoolId === schoolId && membership.campusId) ids.add(membership.campusId);
  }
  return [...ids];
}
