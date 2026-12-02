import { notFound } from "next/navigation";
import { getTranslations } from "next-intl/server";
import { Suspense } from "react";
import { FamilyShell } from "@/components/family/family-shell";
import { FamilyInvoice } from "@/components/fees/family-fees";
import { Skeleton } from "@/components/ui/skeleton";
import { isUuid } from "@/lib/feed/ids";

export async function generateMetadata() {
  const t = await getTranslations("family.fees");
  return { title: t("title") };
}

/** One invoice of a child. `invoiceId` is runtime data, so it is read inside Suspense (cacheComponents). */
export default function FamilyInvoicePage({ params }: PageProps<"/[locale]/family/fees/invoices/[invoiceId]">) {
  return (
    <FamilyShell>
      <Suspense fallback={<Skeleton className="h-96 rounded-2xl" />}>
        <Invoice params={params} />
      </Suspense>
    </FamilyShell>
  );
}

async function Invoice({ params }: { params: PageProps<"/[locale]/family/fees/invoices/[invoiceId]">["params"] }) {
  const { invoiceId } = await params;
  if (!isUuid(invoiceId)) notFound();
  return <FamilyInvoice invoiceId={invoiceId} />;
}
