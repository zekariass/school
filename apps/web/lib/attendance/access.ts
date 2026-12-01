import { SP } from "@/lib/school/access";

/**
 * What the attendance screens show to whom, derived from `/me` and the class (pure). Only decides which tabs,
 * menu items and buttons appear: the API still answers 403/404 for everything.
 */

export interface AttendanceClassLike {
  status: "ACTIVE" | "ARCHIVED";
  myMembership?: "STUDENT" | "TEACHER" | null;
  myTeacherRole?: "LEAD" | "CO_TEACHER" | "SUBJECT_TEACHER" | "ASSISTANT" | null;
}

export interface ClassAttendanceAbilities {
  /** The Attendance and Absences tabs: teachers of the class, class managers, attendance readers and managers. */
  canView: boolean;
  /** Take or correct the roll: teachers of the class (assistants while the school allows it), class managers, attendance managers. */
  canTake: boolean;
  /** Acknowledge or decline absence reports: lead, co and subject teachers and attendance managers. */
  canDecide: boolean;
  /** Reason and note of an absence report are visible to the deciders (and attendance managers); others see dates only. */
  seesAbsenceDetails: boolean;
}

export function classAttendanceAbilities(cls: AttendanceClassLike, permissions: ReadonlySet<string>): ClassAttendanceAbilities {
  const classManager = permissions.has(SP.classManage);
  const manager = permissions.has(SP.attendanceManage);
  const reader = permissions.has(SP.attendanceRead);
  const teaches = cls.myMembership === "TEACHER";
  const decidingTeacher = teaches && (cls.myTeacherRole === "LEAD" || cls.myTeacherRole === "CO_TEACHER" || cls.myTeacherRole === "SUBJECT_TEACHER");
  const canDecide = manager || decidingTeacher;
  return {
    canView: classManager || teaches || manager || reader,
    canTake: (classManager || teaches || manager) && cls.status === "ACTIVE",
    canDecide,
    seesAbsenceDetails: canDecide,
  };
}

export interface AttendancePageAccess {
  /** The page at all: students' attendance (below) or the staff tab. */
  canSee: boolean;
  /** The dashboard, the reports and the Periods tab: teachers (their classes) and attendance readers and managers. */
  canSeeStudents: boolean;
  /** The school-wide report (no class chosen) and a student filter without a class need `school.attendance.read|manage`. */
  canSeeSchoolWide: boolean;
  /** The Staff tab: `school.staff_attendance.read|manage`. Never a teacher, whatever else they hold. */
  canSeeStaff: boolean;
  /** Marking staff and correcting their records: `school.staff_attendance.manage`. */
  canManageStaff: boolean;
  /** The Cards tab (every credential of the school, the SUSPECTED_COPY alerts): `school.attendance.credentials.manage`. */
  canManageCredentials: boolean;
}

export function attendancePageAccess(permissions: ReadonlySet<string>, isTeacher: boolean): AttendancePageAccess {
  const canSeeSchoolWide = permissions.has(SP.attendanceRead) || permissions.has(SP.attendanceManage);
  const canManageStaff = permissions.has(SP.staffAttendanceManage);
  const canSeeStaff = canManageStaff || permissions.has(SP.staffAttendanceRead);
  const canSeeStudents = canSeeSchoolWide || isTeacher;
  const canManageCredentials = permissions.has(SP.attendanceCredentials);
  return { canSee: canSeeStudents || canSeeStaff || canManageCredentials, canSeeStudents, canSeeSchoolWide, canSeeStaff, canManageStaff, canManageCredentials };
}

// --- QR cards and codes (M7e) ------------------------------------------------------------------------------------

/**
 * Issuing, revoking and reissuing the cards (QR credentials) of a class's students: credential managers (administrators),
 * class managers, and the class's LEAD teacher. Other teachers, assistants, students and guardians never see a card.
 * Only decides which buttons appear: the API answers 403 before it says anything about the student.
 */
export function classCredentialAccess(cls: AttendanceClassLike, permissions: ReadonlySet<string>): boolean {
  if (permissions.has(SP.attendanceCredentials) || permissions.has(SP.classManage)) return true;
  return cls.myMembership === "TEACHER" && cls.myTeacherRole === "LEAD";
}

/**
 * The same for one student: allowed when the person may manage the cards of any class the student is in
 * (`leadClassIds` are the classes the caller leads, from their own class list).
 */
export function studentCredentialAccess(permissions: ReadonlySet<string>, studentClassIds: readonly string[], leadClassIds: ReadonlySet<string>): boolean {
  if (permissions.has(SP.attendanceCredentials) || permissions.has(SP.classManage)) return true;
  return studentClassIds.some((id) => leadClassIds.has(id));
}

/** A staff member's card: credential managers only (the API says the same). */
export const canManageStaffCredentials = (permissions: ReadonlySet<string>): boolean => permissions.has(SP.attendanceCredentials);

/** Opening a rotating code for a class: whoever may take the roll; the school's method setting decides whether it is on. */
export const canOpenClassCode = (abilities: Pick<ClassAttendanceAbilities, "canTake">): boolean => abilities.canTake;

/** Opening the staff code: staff attendance managers. */
export const canOpenStaffCode = (permissions: ReadonlySet<string>): boolean => permissions.has(SP.staffAttendanceManage);

/** Guardians see their child's attendance history only with `can_view_academics`. */
export const canSeeChildAttendance = (permissions: { canViewAcademics: boolean }): boolean => permissions.canViewAcademics;
