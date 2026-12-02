import { notFound } from "next/navigation";
import { getTranslations } from "next-intl/server";
import { Suspense } from "react";
import { TutorRequestView } from "@/components/console/tutor-request-view";
import { Skeleton } from "@/components/ui/skeleton";
import { isUuid } from "@/lib/feed/ids";

export async function generateMetadata() {
  const t = await getTranslations("console.nav");
  // The document title never carries the tutor's name or what was submitted.
  return { title: t("tutors") };
}

/** `requestId` is runtime data, read inside Suspense. It is the only thing in the address. */
export default function TutorRequestPage({ params }: PageProps<"/[locale]/platform/tutors/[requestId]">) {
  return (
    <Suspense fallback={<Skeleton className="h-96 rounded-2xl" />}>
      <Detail params={params} />
    </Suspense>
  );
}

async function Detail({ params }: { params: PageProps<"/[locale]/platform/tutors/[requestId]">["params"] }) {
  const { requestId } = await params;
  if (!isUuid(requestId)) notFound();
  return <TutorRequestView requestId={requestId} />;
}
