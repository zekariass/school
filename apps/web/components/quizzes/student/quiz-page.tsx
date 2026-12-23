import { notFound } from "next/navigation";
import { AppHeader } from "@/components/app-header";
import { Skeleton } from "@/components/ui/skeleton";
import { requireSession, type Me } from "@/lib/server/dal";

/** The student's memberships of the signed-in account; everybody else has no quizzes of their own. */
export async function requireStudent(schoolId?: string): Promise<{ me: Me; schools: { schoolId: string; schoolName: string }[] }> {
  const me = await requireSession();
  const schools = me.memberships
    .filter((m) => m.type === "STUDENT" && m.studentId && (schoolId === undefined || m.schoolId === schoolId))
    .map((m) => ({ schoolId: m.schoolId, schoolName: m.schoolName }));
  if (schools.length === 0) notFound();
  return { me, schools };
}

export function QuizPageFrame({ me, children }: { me: Me; children: React.ReactNode }) {
  return (
    <>
      <AppHeader me={me} />
      <main id="main" className="mx-auto flex w-full max-w-3xl flex-1 flex-col gap-6 px-3 md:px-8 py-6">
        {children}
      </main>
    </>
  );
}

export function QuizPageSkeleton() {
  return (
    <div className="flex min-h-dvh flex-col gap-4 p-4" aria-hidden>
      <Skeleton className="h-16 rounded-2xl" />
      <Skeleton className="h-64 rounded-2xl" />
    </div>
  );
}
