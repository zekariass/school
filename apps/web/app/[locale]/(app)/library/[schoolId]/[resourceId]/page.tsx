import { notFound } from "next/navigation";
import { getTranslations } from "next-intl/server";
import { Suspense } from "react";
import { FamilyResource } from "@/components/library/family-library";
import { QuizPageFrame, QuizPageSkeleton, requireStudent } from "@/components/quizzes/student/quiz-page";
import { isUuid } from "@/lib/feed/ids";

export async function generateMetadata() {
  const t = await getTranslations("nav");
  return { title: t("library") };
}

type Params = PageProps<"/[locale]/library/[schoolId]/[resourceId]">["params"];

/** One library resource for a student. Only the two ids are in the path; the title is fixed. */
export default function StudentResourcePage({ params }: { params: Params }) {
  return (
    <Suspense fallback={<QuizPageSkeleton />}>
      <Page params={params} />
    </Suspense>
  );
}

async function Page({ params }: { params: Params }) {
  const { schoolId, resourceId } = await params;
  // The ids go into API paths: only well-formed ones pass.
  if (!isUuid(schoolId) || !isUuid(resourceId)) notFound();
  const { me } = await requireStudent(schoolId);
  return (
    <QuizPageFrame me={me}>
      <FamilyResource audience="student" schoolId={schoolId} resourceId={resourceId} />
    </QuizPageFrame>
  );
}
