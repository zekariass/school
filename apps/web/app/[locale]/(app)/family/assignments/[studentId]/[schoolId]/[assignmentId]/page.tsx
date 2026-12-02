import { notFound } from "next/navigation";
import { getTranslations } from "next-intl/server";
import { Suspense } from "react";
import { WorkAssignment } from "@/components/assignments/work-assignment";
import { FamilyShell } from "@/components/family/family-shell";
import { Skeleton } from "@/components/ui/skeleton";
import { familyWorkPath } from "@/lib/assignments/paths";
import { isUuid } from "@/lib/feed/ids";

export async function generateMetadata() {
  const t = await getTranslations("school.assignments");
  return { title: t("pageTitle") };
}

type Params = PageProps<"/[locale]/family/assignments/[studentId]/[schoolId]/[assignmentId]">["params"];

/** One assignment of one child, for a guardian. Only ids are in the path; the title is fixed. */
export default function ChildAssignmentPage({ params }: { params: Params }) {
  return (
    <FamilyShell>
      <Suspense fallback={<Skeleton className="h-96 rounded-2xl" />}>
        <Assignment params={params} />
      </Suspense>
    </FamilyShell>
  );
}

async function Assignment({ params }: { params: Params }) {
  const { studentId, schoolId, assignmentId } = await params;
  if (!isUuid(studentId) || !isUuid(schoolId) || !isUuid(assignmentId)) notFound();
  const t = await getTranslations("family.assignments");
  return <WorkAssignment schoolId={schoolId} assignmentId={assignmentId} studentId={studentId} forChild backHref={familyWorkPath(studentId)} backLabel={t("back")} />;
}
