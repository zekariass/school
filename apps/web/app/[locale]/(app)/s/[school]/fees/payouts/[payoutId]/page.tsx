import { notFound } from "next/navigation";
import { Suspense } from "react";
import { SchoolPayoutDetail } from "@/components/settlements/school-payouts";
import { Skeleton } from "@/components/ui/skeleton";
import { isUuid } from "@/lib/feed/ids";

export default function SchoolPayoutPage({ params }: PageProps<"/[locale]/s/[school]/fees/payouts/[payoutId]">) {
  // `payoutId` is runtime data: read inside Suspense (cacheComponents).
  return (
    <Suspense fallback={<Skeleton className="h-96 rounded-2xl" />}>
      <Detail params={params} />
    </Suspense>
  );
}

async function Detail({ params }: { params: PageProps<"/[locale]/s/[school]/fees/payouts/[payoutId]">["params"] }) {
  const { payoutId } = await params;
  if (!isUuid(payoutId)) notFound();
  return <SchoolPayoutDetail payoutId={payoutId} />;
}
