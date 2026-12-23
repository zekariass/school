import { notFound } from "next/navigation";
import { getTranslations } from "next-intl/server";
import { Suspense } from "react";
import { AppHeader } from "@/components/app-header";
import { SiteHeader } from "@/components/site-header";
import { DirectoryTutor } from "@/components/tutor-directory/directory-tutor";
import { Skeleton } from "@/components/ui/skeleton";
import { isUuid } from "@/lib/feed/ids";
import { requireSession } from "@/lib/server/dal";

export async function generateMetadata() {
  const t = await getTranslations("tutorDirectory");
  // The document title never carries the tutor's name.
  return { title: t("title") };
}

/** One tutor's public profile. `tutorId` is runtime data, read inside Suspense, and the only thing in the address. */
export default function DirectoryTutorPage({ params }: PageProps<"/[locale]/tutor-directory/[tutorId]">) {
  return (
    <Suspense fallback={<SiteHeader />}>
      <Tutor params={params} />
    </Suspense>
  );
}

async function Tutor({ params }: { params: PageProps<"/[locale]/tutor-directory/[tutorId]">["params"] }) {
  const [{ tutorId }, me] = await Promise.all([params, requireSession()]);
  if (!isUuid(tutorId)) notFound();
  return (
    <>
      <AppHeader me={me} />
      <main id="main" className="mx-auto flex w-full max-w-6xl flex-1 flex-col gap-6 px-3 md:px-8 py-8">
        <Suspense fallback={<Skeleton className="h-96 rounded-2xl" />}>
          <DirectoryTutor tutorId={tutorId} />
        </Suspense>
      </main>
    </>
  );
}
