import { getTranslations } from "next-intl/server";
import { FamilyNav } from "@/components/family/family-nav";
import { StudentNav } from "@/components/student/student-nav";
import { SiteHeader } from "@/components/site-header";
import { isGuardianOnly } from "@/lib/family/guardian-only";
import { isStudentAccount } from "@/lib/student/student-account";
import type { Me } from "@/lib/server/dal";

/**
 * The top bar of a signed-in page that serves several kinds of people: a guardian gets the family navigation pills and the
 * "Parent" label under their name, a student the student pills and "Student"; everybody else the plain bar. The navigation
 * only decides which links are shown: the API decides what each page may read.
 */
export async function AppHeader({ me }: { me: Pick<Me, "displayName" | "memberships" | "scopes"> }) {
  const guardian = isGuardianOnly(me);
  const student = !guardian && isStudentAccount(me);
  const t = await getTranslations("roles");
  return (
    <SiteHeader
      user={{ name: me.displayName, ...(guardian ? { detail: t("guardian") } : student ? { detail: t("student") } : {}) }}
      nav={guardian ? <FamilyNav /> : student ? <StudentNav schools={studentSchools(me)} /> : undefined}
    />
  );
}

/** The student's (school, student) pairs: what the navigation asks about assignments. */
function studentSchools(me: Pick<Me, "memberships">): { schoolId: string; studentId: string }[] {
  return me.memberships.flatMap((m) => (m.type === "STUDENT" && m.studentId ? [{ schoolId: m.schoolId, studentId: m.studentId }] : []));
}
