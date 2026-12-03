import { notFound } from "next/navigation";
import { Suspense } from "react";
import { ReceiptDetail } from "@/components/fees/receipt-detail";
import { Skeleton } from "@/components/ui/skeleton";
import { isUuid } from "@/lib/feed/ids";

export default function ReceiptPage({ params }: PageProps<"/[locale]/s/[school]/fees/receipts/[receiptId]">) {
  // `receiptId` is runtime data: read inside Suspense (cacheComponents).
  return (
    <Suspense fallback={<Skeleton className="h-96 rounded-2xl" />}>
      <Detail params={params} />
    </Suspense>
  );
}

async function Detail({ params }: { params: PageProps<"/[locale]/s/[school]/fees/receipts/[receiptId]">["params"] }) {
  const { receiptId } = await params;
  if (!isUuid(receiptId)) notFound();
  return <ReceiptDetail receiptId={receiptId} />;
}
