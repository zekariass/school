import { notFound } from "next/navigation";
import { Suspense } from "react";
import { CreditReturnDetail } from "@/components/fees/credit-detail";
import { Skeleton } from "@/components/ui/skeleton";
import { isUuid } from "@/lib/feed/ids";

export default function CreditReturnPage({ params }: PageProps<"/[locale]/s/[school]/fees/credit/returns/[returnId]">) {
  // `returnId` is runtime data: read inside Suspense (cacheComponents).
  return (
    <Suspense fallback={<Skeleton className="h-96 rounded-2xl" />}>
      <Detail params={params} />
    </Suspense>
  );
}

async function Detail({ params }: { params: PageProps<"/[locale]/s/[school]/fees/credit/returns/[returnId]">["params"] }) {
  const { returnId } = await params;
  if (!isUuid(returnId)) notFound();
  return <CreditReturnDetail returnId={returnId} />;
}
