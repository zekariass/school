import { notFound } from "next/navigation";
import { getTranslations } from "next-intl/server";
import { Suspense } from "react";
import { ExamScreen } from "@/components/exams/student/exam-screen";
import { QuizPageSkeleton, requireStudent } from "@/components/quizzes/student/quiz-page";
import { isUuid } from "@/lib/feed/ids";

export async function generateMetadata() {
  const t = await getTranslations("nav");
  return { title: t("exams") };
}

type Params = PageProps<"/[locale]/exams/[schoolId]/[sittingId]">["params"];

/**
 * One exam of the student. Only ids are in the path and the title is fixed. There is no site header here on purpose: nothing
 * but the exam's own buttons leads away while it runs.
 */
export default function ExamPage({ params }: { params: Params }) {
  return (
    <Suspense fallback={<QuizPageSkeleton />}>
      <Page params={params} />
    </Suspense>
  );
}

async function Page({ params }: { params: Params }) {
  const { schoolId, sittingId } = await params;
  // The ids go into API paths: only well-formed ids pass.
  if (!isUuid(schoolId) || !isUuid(sittingId)) notFound();
  const { me } = await requireStudent(schoolId);
  return (
    <main id="main" className="mx-auto flex w-full max-w-3xl flex-1 flex-col gap-6 px-3 md:px-8 py-4">
      <ExamScreen key={sittingId} userId={me.id} schoolId={schoolId} sittingId={sittingId} />
    </main>
  );
}
