import { notFound } from "next/navigation";
import { Suspense } from "react";
import { CashSessionDetail } from "@/components/fees/cash-session-detail";
import { Skeleton } from "@/components/ui/skeleton";
import { isUuid } from "@/lib/feed/ids";

export default function CashSessionPage({ params }: PageProps<"/[locale]/s/[school]/fees/cash/[sessionId]">) {
  // `sessionId` is runtime data: read inside Suspense (cacheComponents).
  return (
    <Suspense fallback={<Skeleton className="h-96 rounded-2xl" />}>
      <Detail params={params} />
    </Suspense>
  );
}

async function Detail({ params }: { params: PageProps<"/[locale]/s/[school]/fees/cash/[sessionId]">["params"] }) {
  const { sessionId } = await params;
  if (!isUuid(sessionId)) notFound();
  return <CashSessionDetail sessionId={sessionId} />;
}
