import { notFound } from "next/navigation";
import { getTranslations } from "next-intl/server";
import { Suspense } from "react";
import { FamilyShell } from "@/components/family/family-shell";
import { FamilyReceipt } from "@/components/fees/family-receipts";
import { Skeleton } from "@/components/ui/skeleton";
import { isUuid } from "@/lib/feed/ids";

export async function generateMetadata() {
  const t = await getTranslations("family.fees.receiptList");
  return { title: t("title") };
}

/** One receipt of a child. `receiptId` is runtime data, so it is read inside Suspense (cacheComponents). */
export default function FamilyReceiptPage({ params }: PageProps<"/[locale]/family/fees/receipts/[receiptId]">) {
  return (
    <FamilyShell>
      <Suspense fallback={<Skeleton className="h-96 rounded-2xl" />}>
        <Receipt params={params} />
      </Suspense>
    </FamilyShell>
  );
}

async function Receipt({ params }: { params: PageProps<"/[locale]/family/fees/receipts/[receiptId]">["params"] }) {
  const { receiptId } = await params;
  if (!isUuid(receiptId)) notFound();
  return <FamilyReceipt receiptId={receiptId} />;
}
