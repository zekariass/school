import { notFound, redirect } from "next/navigation";
import { getLocale, getTranslations } from "next-intl/server";
import { Suspense } from "react";
import { AppHeader } from "@/components/app-header";
import { FamilyAssignmentResolver } from "@/components/assignments/family-work";
import { WorkAssignment } from "@/components/assignments/work-assignment";
import { Skeleton } from "@/components/ui/skeleton";
import { STUDENT_WORK } from "@/lib/assignments/paths";
import { isUuid } from "@/lib/feed/ids";
import { schoolSlugOf } from "@/lib/notifications/deep-link";
import { isGuardianOnly } from "@/lib/family/guardian-only";
import { requireSession } from "@/lib/server/dal";

export async function generateMetadata() {
  const t = await getTranslations("school.assignments");
  return { title: t("pageTitle") };
}

type Params = PageProps<"/[locale]/assignments/[schoolId]/[assignmentId]">["params"];

/**
 * One assignment, opened from a student's list or from a notification (`NEW_ASSIGNMENT`, `ASSIGNMENT_RETURNED`,
 * `ASSIGNMENT_DUE_SOON`). Only ids are in the path and the title is fixed. A student sees their own work; a guardian picks
 * (or is given) the child; a teacher is sent to the workspace page. The API authorizes every read.
 */
export default function AssignmentPage({ params }: { params: Params }) {
  return (
    <Suspense fallback={<Skeleton className="m-4 h-96 rounded-2xl" />}>
      <Page params={params} />
    </Suspense>
  );
}

async function Page({ params }: { params: Params }) {
  const { schoolId, assignmentId } = await params;
  // Both ids go into API paths: only well-formed ids pass.
  if (!isUuid(schoolId) || !isUuid(assignmentId)) notFound();
  const me = await requireSession();
  const self = me.memberships.find((m) => m.type === "STUDENT" && m.schoolId === schoolId)?.studentId;
  if (!self && !isGuardianOnly(me)) {
    const slug = schoolSlugOf(me, schoolId);
    if (slug) redirect(`/${await getLocale()}/s/${encodeURIComponent(slug)}/assignments/${assignmentId}`);
  }
  const t = await getTranslations("family.assignments");
  return (
    <>
      <AppHeader me={me} />
      <main id="main" className="mx-auto flex w-full max-w-3xl flex-1 flex-col gap-6 px-3 md:px-8 py-6">
        {self ? (
          <WorkAssignment schoolId={schoolId} assignmentId={assignmentId} studentId={self} forChild={false} backHref={STUDENT_WORK} backLabel={t("student.back")} />
        ) : (
          <FamilyAssignmentResolver schoolId={schoolId} assignmentId={assignmentId} />
        )}
      </main>
    </>
  );
}
