import { Suspense } from "react";
import { AppHeader } from "@/components/app-header";
import { Skeleton } from "@/components/ui/skeleton";
import { requireSession } from "@/lib/server/dal";
import { StudentOwnProgress } from "./student-own-progress";

/**
 * A signed-in student's own progress page. The session is read inside Suspense (cacheComponents). Students are recognised
 * by their STUDENT school memberships in `GET /me`; everybody else gets a friendly empty state.
 */
export function StudentOwnProgressPage() {
  return (
    <Suspense fallback={<Skeletons />}>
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
        <StudentOwnProgress schools={schools} />
      </main>
    </>
  );
}

function Skeletons() {
  return (
    <div className="flex min-h-dvh flex-col gap-4 p-4" aria-hidden>
      <Skeleton className="h-16 rounded-2xl" />
      <Skeleton className="h-64 rounded-2xl" />
    </div>
  );
}
