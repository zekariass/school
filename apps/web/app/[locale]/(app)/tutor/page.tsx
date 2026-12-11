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

/** The signed-in adult's own tutor area (profile, qualifications, verification, listing). The API decides what is offered. */
export default function TutorPage({ searchParams }: PageProps<"/[locale]/tutor">) {
  return (
    <Suspense fallback={<SiteHeader />}>
      <Tutor searchParams={searchParams} />
    </Suspense>
  );
}

async function Tutor({ searchParams }: { searchParams: PageProps<"/[locale]/tutor">["searchParams"] }) {
  const [me, query] = await Promise.all([requireSession(), searchParams]);
  // `?tab=lessons` is where the classroom sends a tutor back to (a tab name of the hub, nothing else).
  const tab = typeof query.tab === "string" ? query.tab : undefined;
  return (
    <>
      <SiteHeader user={{ name: me.displayName }} />
      <main id="main" className="mx-auto flex w-full max-w-4xl flex-1 flex-col gap-6 px-4 py-8">
        <Suspense fallback={<Skeleton className="h-96 rounded-2xl" />}>
          <TutorHub userId={me.id} initialTab={tab} />
        </Suspense>
      </main>
    </>
  );
}
