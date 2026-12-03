import { getTranslations } from "next-intl/server";
import { Suspense } from "react";
import { QuizPageFrame, QuizPageSkeleton, requireStudent } from "@/components/quizzes/student/quiz-page";
import { StudentQuizzes } from "@/components/quizzes/student/quiz-list";

export async function generateMetadata() {
  const t = await getTranslations("nav");
  return { title: t("quizzes") };
}

/** A student's quizzes in every school they belong to. The document title never carries a quiz's title. */
export default function QuizzesPage() {
  return (
    <Suspense fallback={<QuizPageSkeleton />}>
      <Page />
    </Suspense>
  );
}

async function Page() {
  const { me, schools } = await requireStudent();
  return (
    <QuizPageFrame me={me}>
      <StudentQuizzes schools={schools} />
    </QuizPageFrame>
  );
}
