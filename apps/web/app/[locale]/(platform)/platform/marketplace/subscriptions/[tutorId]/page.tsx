import { notFound } from "next/navigation";
import { getTranslations } from "next-intl/server";
import { Suspense } from "react";
import { MarketplaceTutorHistory } from "@/components/console/marketplace-subscriptions";
import { Skeleton } from "@/components/ui/skeleton";
import { isUuid } from "@/lib/feed/ids";

export async function generateMetadata() {
  const t = await getTranslations("console.nav");
  // The document title never carries the tutor's id, a status or a note.
  return { title: t("marketplace") };
}

/** `tutorId` is runtime data, read inside Suspense. It is the only thing in the address. */
export default function MarketplaceTutorHistoryPage({ params }: PageProps<"/[locale]/platform/marketplace/subscriptions/[tutorId]">) {
  return (
    <Suspense fallback={<Skeleton className="h-96 rounded-2xl" />}>
      <History params={params} />
    </Suspense>
  );
}

async function History({ params }: { params: PageProps<"/[locale]/platform/marketplace/subscriptions/[tutorId]">["params"] }) {
  const { tutorId } = await params;
  if (!isUuid(tutorId)) notFound();
  return <MarketplaceTutorHistory tutorId={tutorId} />;
}
