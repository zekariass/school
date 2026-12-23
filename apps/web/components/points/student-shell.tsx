import { getTranslations } from "next-intl/server";
import { Suspense } from "react";
import { AppHeader } from "@/components/app-header";
import { Skeleton } from "@/components/ui/skeleton";
import { requireSession } from "@/lib/server/dal";
import { StudentPointsTabs } from "./student-points-tabs";

/**
 * A signed-in student's own points page (School, Home, Badges and Attendance as tabs). The session is read inside Suspense (cacheComponents). Students are
 * recognised by their STUDENT school memberships in `GET /me`; everybody else gets a friendly empty state.
 */
export function StudentPointsPage() {
  return (
    <Suspense fallback={<StudentSkeleton />}>
      <Page />
    </Suspense>
  );
}

async function Page() {
  const me = await requireSession();
  const t = await getTranslations("family.points");
  const schools = me.memberships
    .filter((m) => m.type === "STUDENT" && m.studentId)
    .map((m) => ({ schoolId: m.schoolId, schoolName: m.schoolName, studentId: m.studentId! }));
  return (
    <>
      <AppHeader me={me} />
      <main id="main" className="mx-auto flex w-full max-w-4xl flex-1 flex-col gap-6 px-3 md:px-8 py-6">
        <header className="flex flex-col gap-1">
          <h1 className="text-3xl font-bold">{t("studentTitle")}</h1>
          <p className="text-muted-foreground">{t("studentSubtitle", { name: me.givenName || me.displayName })}</p>
        </header>
        <StudentPointsTabs schools={schools} />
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
