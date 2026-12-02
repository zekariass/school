import { notFound } from "next/navigation";
import { getTranslations } from "next-intl/server";
import { Suspense } from "react";
import { TeacherAssignment } from "@/components/assignments/teacher-assignment";
import { Skeleton } from "@/components/ui/skeleton";
import { isUuid } from "@/lib/feed/ids";

export async function generateMetadata() {
  const t = await getTranslations("school.assignments");
  return { title: t("pageTitle") };
}

/** One assignment inside the school workspace (the teachers who set the work). The title never carries the assignment's title; `assignmentId` is runtime data, read inside Suspense. */
export default function WorkspaceAssignmentPage({ params }: PageProps<"/[locale]/s/[school]/assignments/[assignmentId]">) {
  return (
    <Suspense fallback={<Skeleton className="h-96 rounded-2xl" />}>
      <Assignment params={params} />
    </Suspense>
  );
}

async function Assignment({ params }: { params: PageProps<"/[locale]/s/[school]/assignments/[assignmentId]">["params"] }) {
  const { assignmentId } = await params;
  if (!isUuid(assignmentId)) notFound();
  return <TeacherAssignment assignmentId={assignmentId} />;
}
