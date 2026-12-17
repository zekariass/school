import { getTranslations } from "next-intl/server";
import { Suspense } from "react";
import { StudentExams } from "@/components/exams/student/exam-list";
import { QuizPageFrame, QuizPageSkeleton, requireStudent } from "@/components/quizzes/student/quiz-page";

export async function generateMetadata() {
  const t = await getTranslations("nav");
  return { title: t("exams") };
}

/** A student's online exams in every school they belong to. The document title never carries an exam's title. */
export default function ExamsPage() {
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
      <StudentExams userId={me.id} schools={schools} />
    </QuizPageFrame>
  );
}
