"use client";

import { useSchool } from "@/components/school/school-context";
import { studentCredentialAccess } from "@/lib/attendance/access";
import { studentPath } from "@/lib/attendance/qr";
import { SP } from "@/lib/school/access";
import type { StudentView } from "@/lib/school/queries";
import { AttendanceCardPanel } from "./card-panel";
import { useLeadClassIds } from "./hooks";

/**
 * The "Attendance card" panel of the student page, for the people the API lets manage cards: credential managers, class
 * managers and the LEAD teacher of one of the student's classes. Nobody else sees it (and the API answers 403 to them).
 */
export function StudentCardSection({ student }: { student: StudentView }) {
  const { school, permissions, isTeacher } = useSchool();
  const broad = permissions.has(SP.attendanceCredentials) || permissions.has(SP.classManage);
  const lead = useLeadClassIds(isTeacher && !broad);
  const classIds = (student.classes ?? []).map((c) => c.id);
  if (!studentCredentialAccess(permissions, classIds, lead)) return null;
  return <AttendanceCardPanel subject={{ kind: "STUDENT", id: student.id }} name={student.displayName} backPath={studentPath(school.slug, student.id)} inactive={student.status !== undefined && student.status !== "ACTIVE"} />;
}
