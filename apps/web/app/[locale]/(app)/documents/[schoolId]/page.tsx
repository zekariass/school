import { notFound, redirect } from "next/navigation";
import { getLocale, getTranslations } from "next-intl/server";
import { Suspense } from "react";
import { AppHeader } from "@/components/app-header";
import { StudentDocuments } from "@/components/reportcards/family-documents";
import { Skeleton } from "@/components/ui/skeleton";
import { isGuardianOnly } from "@/lib/family/guardian-only";
import { isUuid } from "@/lib/feed/ids";
import { familyDocumentsPath } from "@/lib/reportcards/paths";
import { requireSession } from "@/lib/server/dal";

export async function generateMetadata() {
  const t = await getTranslations("family.reportcards");
  return { title: t("title") };
}

type Params = PageProps<"/[locale]/documents/[schoolId]">["params"];

/** The documents of one school (the school comes from the notification). Only the school's id is in the path. */
export default function SchoolDocumentsPage({ params }: { params: Params }) {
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
    if (isGuardianOnly(me) || me.memberships.some((m) => m.type === "GUARDIAN")) redirect(`/${await getLocale()}${familyDocumentsPath()}`);
    notFound();
  }
  return (
    <>
      <AppHeader me={me} />
      <main id="main" className="mx-auto flex w-full max-w-3xl flex-1 flex-col gap-6 px-3 md:px-8 py-6">
        <StudentDocuments schools={mine.map((m) => ({ schoolId: m.schoolId, schoolName: m.schoolName }))} />
      </main>
    </>
  );
}
