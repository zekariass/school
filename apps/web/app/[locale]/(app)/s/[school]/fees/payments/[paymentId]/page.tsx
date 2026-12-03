import { notFound } from "next/navigation";
import { Suspense } from "react";
import { PaymentDetail } from "@/components/fees/payment-detail";
import { Skeleton } from "@/components/ui/skeleton";
import { isUuid } from "@/lib/feed/ids";

export default function PaymentPage({ params }: PageProps<"/[locale]/s/[school]/fees/payments/[paymentId]">) {
  // `paymentId` is runtime data: read inside Suspense (cacheComponents).
  return (
    <Suspense fallback={<Skeleton className="h-96 rounded-2xl" />}>
      <Detail params={params} />
    </Suspense>
  );
}

async function Detail({ params }: { params: PageProps<"/[locale]/s/[school]/fees/payments/[paymentId]">["params"] }) {
  const { paymentId } = await params;
  if (!isUuid(paymentId)) notFound();
  return <PaymentDetail paymentId={paymentId} />;
}
