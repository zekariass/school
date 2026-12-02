import { notFound } from "next/navigation";
import { Suspense } from "react";
import { InvoiceDetail } from "@/components/fees/invoice-detail";
import { Skeleton } from "@/components/ui/skeleton";
import { isUuid } from "@/lib/feed/ids";

export default function InvoicePage({ params }: PageProps<"/[locale]/s/[school]/fees/invoices/[invoiceId]">) {
  // `invoiceId` is runtime data: read inside Suspense (cacheComponents).
  return (
    <Suspense fallback={<Skeleton className="h-96 rounded-2xl" />}>
      <Detail params={params} />
    </Suspense>
  );
}

async function Detail({ params }: { params: PageProps<"/[locale]/s/[school]/fees/invoices/[invoiceId]">["params"] }) {
  const { invoiceId } = await params;
  if (!isUuid(invoiceId)) notFound();
  return <InvoiceDetail invoiceId={invoiceId} />;
}
