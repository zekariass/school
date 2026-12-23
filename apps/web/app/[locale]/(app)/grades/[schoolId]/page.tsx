import { notFound, redirect } from "next/navigation";
import { getLocale, getTranslations } from "next-intl/server";
import { Suspense } from "react";
import { AppHeader } from "@/components/app-header";
import { StudentResults } from "@/components/grading/student-results";
import { Skeleton } from "@/components/ui/skeleton";
import { isUuid } from "@/lib/feed/ids";
import { isGuardianOnly } from "@/lib/family/guardian-only";
import { familyResultsPath } from "@/lib/grading/paths";
import { requireSession } from "@/lib/server/dal";

export async function generateMetadata() {
  const t = await getTranslations("nav");
  return { title: t("grades") };
}

type Params = PageProps<"/[locale]/grades/[schoolId]">["params"];

/**
 * The target of the notification `RESULTS_PUBLISHED` (`/grades/{schoolId}`, the school comes from the notification). A student
 * sees their results in that school; a guardian is taken to the family page for their children. Only the school's id is in the
 * path, and the title is fixed.
 */
export default function SchoolGradesPage({ params }: { params: Params }) {
  return (
    <Suspense fallback={<Skeleton className="m-4 h-96 rounded-2xl" />}>
      <Page params={params} />
    </Suspense>
  );
}

async function Page({ params }: { params: Params }) {
  const { schoolId } = await params;
  // The id goes into API paths: only a well-formed id passes.
  if (!isUuid(schoolId)) notFound();
  const me = await requireSession();
  const mine = me.memberships.filter((m) => m.type === "STUDENT" && m.studentId && m.schoolId === schoolId);
  if (mine.length === 0) {
    if (isGuardianOnly(me)) redirect(`/${await getLocale()}${familyResultsPath()}`);
    notFound();
  }
  return (
    <>
      <AppHeader me={me} />
      <main id="main" className="mx-auto flex w-full max-w-3xl flex-1 flex-col gap-6 px-3 md:px-8 py-6">
        <StudentResults schools={mine.map((m) => ({ schoolId: m.schoolId, schoolName: m.schoolName }))} />
      </main>
    </>
  );
}
