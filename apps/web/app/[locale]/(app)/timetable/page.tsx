import { getTranslations } from "next-intl/server";
import { Suspense } from "react";
import { AppHeader } from "@/components/app-header";
import { QuizPageSkeleton, requireStudent } from "@/components/quizzes/student/quiz-page";
import { StudentTimetable } from "@/components/timetable/student-timetable";
import { isIsoDate } from "@/lib/timetable/week";

export async function generateMetadata() {
  // The static name only: never a class's or a teacher's name.
  const t = await getTranslations("nav");
  return { title: t("timetable") };
}

/** A student's own lessons in every school of theirs that has the timetable on. `?date=` comes from a "lesson changed" notification. */
export default function TimetablePage({ searchParams }: PageProps<"/[locale]/timetable">) {
  return (
    <Suspense fallback={<QuizPageSkeleton />}>
      <Page searchParams={searchParams} />
    </Suspense>
  );
}

async function Page({ searchParams }: { searchParams: PageProps<"/[locale]/timetable">["searchParams"] }) {
  const { me, schools } = await requireStudent();
  const { date } = await searchParams;
  return (
    <>
      <AppHeader me={me} />
      <main id="main" className="mx-auto flex w-full max-w-5xl flex-1 flex-col gap-6 px-3 md:px-8 py-6">
        <StudentTimetable schools={schools} initialDate={typeof date === "string" && isIsoDate(date) ? date : null} />
      </main>
    </>
  );
}
