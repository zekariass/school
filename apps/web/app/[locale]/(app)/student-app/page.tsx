import { getTranslations } from "next-intl/server";
import { Suspense } from "react";
import { AppHeader } from "@/components/app-header";
import { SiteHeader } from "@/components/site-header";
import { StudentHome } from "@/components/student/student-home";
import { requireSession } from "@/lib/server/dal";

export async function generateMetadata() {
  const t = await getTranslations("school.studentApp");
  return { title: t("title") };
}

/** Managed students sign in on the web with their class code (D41) and land here: their home, the class feed; the rest is in the navigation. */
export default function StudentAppPage() {
  return (
    <Suspense fallback={<SiteHeader />}>
      <StudentApp />
    </Suspense>
  );
}

async function StudentApp() {
  const me = await requireSession();
  const schools = me.memberships
    .filter((m) => m.type === "STUDENT" && m.studentId)
    .map((m) => ({ schoolId: m.schoolId, schoolName: m.schoolName, studentId: m.studentId! }));
  return (
    <>
      <AppHeader me={me} />
      <main id="main" className="mx-auto flex w-full max-w-6xl flex-1 flex-col gap-8 px-3 md:px-8 py-8">
        <StudentHome hasSchool={schools.length > 0} name={me.givenName || me.displayName} />
      </main>
    </>
  );
}
