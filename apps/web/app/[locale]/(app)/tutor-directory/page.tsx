import { getTranslations } from "next-intl/server";
import { Suspense } from "react";
import { AppHeader } from "@/components/app-header";
import { SiteHeader } from "@/components/site-header";
import { DirectorySearch } from "@/components/tutor-directory/directory-search";
import { Skeleton } from "@/components/ui/skeleton";
import { requireSession } from "@/lib/server/dal";

export async function generateMetadata() {
  const t = await getTranslations("tutorDirectory");
  // The document title is fixed: it never carries a name or a search.
  return { title: t("title") };
}

/** "Find a tutor". The API decides who may use it; the address never carries a filter. */
export default function DirectoryPage() {
  return (
    <Suspense fallback={<SiteHeader />}>
      <Directory />
    </Suspense>
  );
}

async function Directory() {
  const me = await requireSession();
  return (
    <>
      <AppHeader me={me} />
      <main id="main" className="mx-auto flex w-full max-w-6xl flex-1 flex-col gap-6 px-3 md:px-8 py-8">
        <Suspense fallback={<Skeleton className="h-96 rounded-2xl" />}>
          <DirectorySearch />
        </Suspense>
      </main>
    </>
  );
}
