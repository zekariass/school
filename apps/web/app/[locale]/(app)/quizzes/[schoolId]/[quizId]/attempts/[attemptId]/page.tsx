import { notFound } from "next/navigation";
import { getTranslations } from "next-intl/server";
import { Suspense } from "react";
import { AttemptScreen } from "@/components/quizzes/student/attempt-view";
import { QuizPageFrame, QuizPageSkeleton, requireStudent } from "@/components/quizzes/student/quiz-page";
import { isUuid } from "@/lib/feed/ids";

export async function generateMetadata() {
  const t = await getTranslations("nav");
  return { title: t("quizzes") };
}

type Params = PageProps<"/[locale]/quizzes/[schoolId]/[quizId]/attempts/[attemptId]">["params"];

/** One attempt of the student. Only ids are in the path and the title is fixed: nothing of the quiz or the answers is. */
export default function QuizAttemptPage({ params }: { params: Params }) {
  return (
    <Suspense fallback={<QuizPageSkeleton />}>
      <Page params={params} />
    </Suspense>
  );
}

async function Page({ params }: { params: Params }) {
  const { schoolId, quizId, attemptId } = await params;
  // The ids go into API paths: only well-formed ids pass.
  if (!isUuid(schoolId) || !isUuid(quizId) || !isUuid(attemptId)) notFound();
  const { me } = await requireStudent(schoolId);
  return (
    <QuizPageFrame me={me}>
      <AttemptScreen key={attemptId} schoolId={schoolId} quizId={quizId} attemptId={attemptId} />
    </QuizPageFrame>
  );
}
