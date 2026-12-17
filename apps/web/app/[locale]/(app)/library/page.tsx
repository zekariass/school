import { getTranslations } from "next-intl/server";
import { Suspense } from "react";
import { StudentLibrary } from "@/components/library/family-library";
import { QuizPageFrame, QuizPageSkeleton, requireStudent } from "@/components/quizzes/student/quiz-page";

export async function generateMetadata() {
  // The fixed word: a resource's title or a search never reaches the tab title.
  const t = await getTranslations("nav");
  return { title: t("library") };
}

/** A student's library: the published resources of their schools where the library is on. */
export default function StudentLibraryPage() {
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
      <StudentLibrary schools={schools} />
    </QuizPageFrame>
  );
}
