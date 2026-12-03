import { notFound } from "next/navigation";
import { getTranslations } from "next-intl/server";
import { Suspense } from "react";
import { QuizPageFrame, QuizPageSkeleton, requireStudent } from "@/components/quizzes/student/quiz-page";
import { ReviewScreen } from "@/components/quizzes/student/review-view";
import { isUuid } from "@/lib/feed/ids";

export async function generateMetadata() {
  const t = await getTranslations("nav");
  return { title: t("quizzes") };
}

type Params = PageProps<"/[locale]/quizzes/[schoolId]/[quizId]/review">["params"];

/** The released answers of one quiz. The API decides whether there is anything to see. */
export default function QuizReviewPage({ params }: { params: Params }) {
  return (
    <Suspense fallback={<QuizPageSkeleton />}>
      <Page params={params} />
    </Suspense>
  );
}

async function Page({ params }: { params: Params }) {
  const { schoolId, quizId } = await params;
  if (!isUuid(schoolId) || !isUuid(quizId)) notFound();
  const { me } = await requireStudent(schoolId);
  return (
    <QuizPageFrame me={me}>
      <ReviewScreen key={quizId} schoolId={schoolId} quizId={quizId} />
    </QuizPageFrame>
  );
}
