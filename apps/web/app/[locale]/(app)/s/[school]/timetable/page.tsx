import { getTranslations } from "next-intl/server";
import { Suspense } from "react";
import { TimetableView } from "@/components/timetable/timetable-view";
import { Skeleton } from "@/components/ui/skeleton";

export async function generateMetadata() {
  // Always the static name: a lesson, a class or a teacher never reaches the document title.
  const t = await getTranslations("nav");
  return { title: t("timetable") };
}

export default function TimetablePage({ searchParams }: PageProps<"/[locale]/s/[school]/timetable">) {
  // `?date=` comes from a notification ("a lesson changed"); it is runtime data, read inside Suspense (cacheComponents).
  return (
    <Suspense fallback={<Skeleton className="h-96 rounded-2xl" />}>
      <Timetable searchParams={searchParams} />
    </Suspense>
  );
}

async function Timetable({ searchParams }: { searchParams: PageProps<"/[locale]/s/[school]/timetable">["searchParams"] }) {
  const { date } = await searchParams;
  return <TimetableView initialDate={typeof date === "string" ? date : null} />;
}
