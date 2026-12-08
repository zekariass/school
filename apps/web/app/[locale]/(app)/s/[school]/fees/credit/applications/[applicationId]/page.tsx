import { notFound } from "next/navigation";
import { Suspense } from "react";
import { CreditApplicationDetail } from "@/components/fees/credit-detail";
import { Skeleton } from "@/components/ui/skeleton";
import { isUuid } from "@/lib/feed/ids";

export default function CreditApplicationPage({ params }: PageProps<"/[locale]/s/[school]/fees/credit/applications/[applicationId]">) {
  // `applicationId` is runtime data: read inside Suspense (cacheComponents).
  return (
    <Suspense fallback={<Skeleton className="h-96 rounded-2xl" />}>
      <Detail params={params} />
    </Suspense>
  );
}

async function Detail({ params }: { params: PageProps<"/[locale]/s/[school]/fees/credit/applications/[applicationId]">["params"] }) {
  const { applicationId } = await params;
  if (!isUuid(applicationId)) notFound();
  return <CreditApplicationDetail applicationId={applicationId} />;
}
