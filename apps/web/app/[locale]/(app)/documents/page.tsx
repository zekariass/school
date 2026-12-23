import { redirect } from "next/navigation";
import { getLocale, getTranslations } from "next-intl/server";
import { Suspense } from "react";
import { AppHeader } from "@/components/app-header";
import { StudentDocuments } from "@/components/reportcards/family-documents";
import { Skeleton } from "@/components/ui/skeleton";
import { isGuardianOnly } from "@/lib/family/guardian-only";
import { familyDocumentsPath } from "@/lib/reportcards/paths";
import { requireSession } from "@/lib/server/dal";

export async function generateMetadata() {
  const t = await getTranslations("family.reportcards");
  return { title: t("title") };
}

/** A student's own report cards and transcripts. The notification `SCHOOL_DOCUMENT_ISSUED` leads here. */
export default function DocumentsPage() {
  return (
    <Suspense fallback={<Skeleton className="m-4 h-96 rounded-2xl" />}>
      <Page />
    </Suspense>
  );
}

async function Page() {
  const me = await requireSession();
  const schools = me.memberships.filter((m) => m.type === "STUDENT" && m.studentId).map((m) => ({ schoolId: m.schoolId, schoolName: m.schoolName }));
  // A guardian (also one who works at a school) has no documents of their own: the family page shows their children's.
  if (isGuardianOnly(me) || (schools.length === 0 && me.memberships.some((m) => m.type === "GUARDIAN"))) {
    redirect(`/${await getLocale()}${familyDocumentsPath()}`);
  }
  return (
    <>
      <AppHeader me={me} />
      <main id="main" className="mx-auto flex w-full max-w-3xl flex-1 flex-col gap-6 px-3 md:px-8 py-6">
        <StudentDocuments schools={schools} />
      </main>
    </>
  );
}
