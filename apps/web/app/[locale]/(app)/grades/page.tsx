import { redirect } from "next/navigation";
import { getLocale, getTranslations } from "next-intl/server";
import { Suspense } from "react";
import { AppHeader } from "@/components/app-header";
import { StudentResults } from "@/components/grading/student-results";
import { Skeleton } from "@/components/ui/skeleton";
import { isGuardianOnly } from "@/lib/family/guardian-only";
import { familyResultsPath } from "@/lib/grading/paths";
import { requireSession } from "@/lib/server/dal";

export async function generateMetadata() {
  const t = await getTranslations("nav");
  return { title: t("grades") };
}

/** A student's own published results in every school they belong to. The document title never carries a mark or a name. */
export default function GradesPage() {
  return (
    <Suspense fallback={<StudentSkeleton />}>
      <Page />
    </Suspense>
  );
}

async function Page() {
  const me = await requireSession();
  // A guardian has no results of their own: the family page shows their children's.
  if (isGuardianOnly(me)) redirect(`/${await getLocale()}${familyResultsPath()}`);
  const schools = me.memberships.filter((m) => m.type === "STUDENT" && m.studentId).map((m) => ({ schoolId: m.schoolId, schoolName: m.schoolName }));
  return (
    <>
      <AppHeader me={me} />
      <main id="main" className="mx-auto flex w-full max-w-3xl flex-1 flex-col gap-6 px-3 md:px-8 py-6">
        <StudentResults schools={schools} />
      </main>
    </>
  );
}

function StudentSkeleton() {
  return (
    <div className="flex min-h-dvh flex-col gap-4 p-4" aria-hidden>
      <Skeleton className="h-16 rounded-2xl" />
      <Skeleton className="h-64 rounded-2xl" />
    </div>
  );
}
