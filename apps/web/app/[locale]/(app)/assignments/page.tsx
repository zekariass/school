import { getTranslations } from "next-intl/server";
import { Suspense } from "react";
import { AppHeader } from "@/components/app-header";
import { StudentWork } from "@/components/assignments/student-work";
import { Skeleton } from "@/components/ui/skeleton";
import { requireSession } from "@/lib/server/dal";

export async function generateMetadata() {
  const t = await getTranslations("nav");
  return { title: t("assignments") };
}

/** A student's own work in every school they belong to. The document title never carries an assignment's title. */
export default function AssignmentsPage() {
  return (
    <Suspense fallback={<StudentSkeleton />}>
      <Page />
    </Suspense>
  );
}

async function Page() {
  const me = await requireSession();
  const schools = me.memberships
    .filter((m) => m.type === "STUDENT" && m.studentId)
    .map((m) => ({ schoolId: m.schoolId, schoolName: m.schoolName, studentId: m.studentId! }));
  return (
    <>
      <AppHeader me={me} />
      <main id="main" className="mx-auto flex w-full max-w-3xl flex-1 flex-col gap-6 px-3 md:px-8 py-6">
        <StudentWork schools={schools} />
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
