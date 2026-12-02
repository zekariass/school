import { getTranslations } from "next-intl/server";
import { Suspense } from "react";
import { FamilyShell } from "@/components/family/family-shell";
import { FamilyTimetable } from "@/components/timetable/family-timetable";
import { Skeleton } from "@/components/ui/skeleton";
import { isUuid } from "@/lib/feed/ids";

export async function generateMetadata() {
  // The static name only: never a child's or a class's name.
  const t = await getTranslations("nav");
  return { title: t("timetable") };
}

export default function FamilyTimetablePage({ searchParams }: PageProps<"/[locale]/family/timetable">) {
  // `?date=` comes from a "lesson changed" notification; runtime data, read inside Suspense (cacheComponents).
  return (
    <FamilyShell>
      <Suspense fallback={<Skeleton className="h-96 rounded-2xl" />}>
        <Timetable searchParams={searchParams} />
      </Suspense>
    </FamilyShell>
  );
}

async function Timetable({ searchParams }: { searchParams: PageProps<"/[locale]/family/timetable">["searchParams"] }) {
  const { date, child } = await searchParams;
  return <FamilyTimetable initialDate={typeof date === "string" ? date : null} studentId={typeof child === "string" && isUuid(child) ? child : null} />;
}
