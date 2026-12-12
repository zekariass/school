import { notFound } from "next/navigation";
import { getTranslations } from "next-intl/server";
import { Suspense } from "react";
import { OpsGroupDisputeDetail } from "@/components/console/groups-dispute-detail";
import { Skeleton } from "@/components/ui/skeleton";
import { isUuid } from "@/lib/feed/ids";

export async function generateMetadata() {
  const t = await getTranslations("console.nav");
  // The document title never carries an id, a status, an amount or the family's words.
  return { title: t("tutoringGroupDisputes") };
}

/** `disputeId` is runtime data, read inside Suspense. It is the only thing in the address. */
export default function OpsGroupDisputePage({ params }: PageProps<"/[locale]/platform/tutoring/group-disputes/[disputeId]">) {
  return (
    <Suspense fallback={<Skeleton className="h-96 rounded-2xl" />}>
      <Detail params={params} />
    </Suspense>
  );
}

async function Detail({ params }: { params: PageProps<"/[locale]/platform/tutoring/group-disputes/[disputeId]">["params"] }) {
  const { disputeId } = await params;
  if (!isUuid(disputeId)) notFound();
  return <OpsGroupDisputeDetail disputeId={disputeId} />;
}
