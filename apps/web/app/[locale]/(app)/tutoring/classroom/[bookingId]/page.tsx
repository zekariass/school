import { notFound } from "next/navigation";
import { getTranslations } from "next-intl/server";
import { Suspense } from "react";
import { ClassroomView } from "@/components/lessons/classroom-view";
import { SiteHeader } from "@/components/site-header";
import { Skeleton } from "@/components/ui/skeleton";
import { isUuid } from "@/lib/feed/ids";
import { requireSession } from "@/lib/server/dal";

export async function generateMetadata() {
  const t = await getTranslations("lessons.classroom");
  // The document title is fixed: it never carries a name.
  return { title: t("pageTitle") };
}

type ClassroomPageProps = PageProps<"/[locale]/tutoring/classroom/[bookingId]">;

/**
 * The online classroom of one lesson, for the tutor and the family alike (so it is not inside the family's tutors area).
 * `bookingId` and the one word `watch=1` ("Watch the lesson") are the only things in the address; the seat's token is never
 * in it. The camera and the microphone are allowed on this page only (`lib/security-headers.ts`), and the provider's origins are
 * added to the page's policy only here (`lib/server/csp.ts`).
 */
export default function ClassroomPage({ params, searchParams }: ClassroomPageProps) {
  return (
    <Suspense fallback={<SiteHeader />}>
      <Classroom params={params} searchParams={searchParams} />
    </Suspense>
  );
}

async function Classroom({ params, searchParams }: { params: ClassroomPageProps["params"]; searchParams: ClassroomPageProps["searchParams"] }) {
  const [{ bookingId }, query, me] = await Promise.all([params, searchParams, requireSession()]);
  if (!isUuid(bookingId)) notFound();
  return (
    <>
      <SiteHeader user={{ name: me.displayName }} />
      <main id="main" className="mx-auto flex w-full max-w-5xl flex-1 flex-col gap-6 px-4 py-8">
        <Suspense fallback={<Skeleton className="h-96 rounded-2xl" />}>
          <ClassroomView bookingId={bookingId} watch={query.watch === "1"} />
        </Suspense>
      </main>
    </>
  );
}
