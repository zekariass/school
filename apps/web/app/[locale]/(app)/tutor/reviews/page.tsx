import { getTranslations } from "next-intl/server";
import { Suspense } from "react";
import { SiteHeader } from "@/components/site-header";
import { TutorHub } from "@/components/tutors/tutor-hub";
import { Skeleton } from "@/components/ui/skeleton";
import { requireSession } from "@/lib/server/dal";

export async function generateMetadata() {
  const t = await getTranslations("tutors");
  // The document title is fixed: it never carries a name, a headline or a status.
  return { title: t("title") };
}

/**
 * The tutor's area opened on its Reviews tab: where a "new review" notification leads. The address names a page, not a tab
 * parameter, and never anything of the review.
 */
export default function TutorReviewsPage() {
  return (
    <Suspense fallback={<SiteHeader />}>
      <Tutor />
    </Suspense>
  );
}

async function Tutor() {
  const me = await requireSession();
  return (
    <>
      <SiteHeader user={{ name: me.displayName }} />
      <main id="main" className="mx-auto flex w-full max-w-4xl flex-1 flex-col gap-6 px-3 md:px-8 py-8">
        <Suspense fallback={<Skeleton className="h-96 rounded-2xl" />}>
          <TutorHub userId={me.id} initialTab="reviews" />
        </Suspense>
      </main>
    </>
  );
}
