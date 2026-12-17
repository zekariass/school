import { notFound } from "next/navigation";
import { getTranslations } from "next-intl/server";
import { Suspense } from "react";
import { FamilyShell } from "@/components/family/family-shell";
import { ChildReviewScreen } from "@/components/quizzes/family/child-review";
import { Skeleton } from "@/components/ui/skeleton";
import { isUuid } from "@/lib/feed/ids";

export async function generateMetadata() {
  const t = await getTranslations("family.exams.guardian");
  return { title: t("title") };
}

type Params = PageProps<"/[locale]/family/quizzes/[studentId]/[schoolId]/[quizId]/review">["params"];

/** The released answers of one quiz or exam of a child. The API decides whether there is anything to see. */
export default function ChildQuizReviewPage({ params }: { params: Params }) {
  return (
    <FamilyShell>
      <Suspense fallback={<Skeleton className="h-64 rounded-2xl" />}>
        <Review params={params} />
      </Suspense>
    </FamilyShell>
  );
}

async function Review({ params }: { params: Params }) {
  const { studentId, schoolId, quizId } = await params;
  if (!isUuid(studentId) || !isUuid(schoolId) || !isUuid(quizId)) notFound();
  return <ChildReviewScreen key={`${studentId}:${quizId}`} studentId={studentId} schoolId={schoolId} quizId={quizId} />;
}
