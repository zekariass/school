import { notFound } from "next/navigation";
import { getTranslations } from "next-intl/server";
import { InvoiceDetail } from "@/components/tutors/invoice-detail";
import { TutorShell } from "@/components/tutors/tutor-shell";
import { isUuid } from "@/lib/feed/ids";

export async function generateMetadata() {
  const t = await getTranslations("tutors.subscription.invoices");
  // The document title is fixed: it never carries a number, an amount or a date.
  return { title: t("detailTitle") };
}

/** `invoiceId` is runtime data, read inside Suspense (the shell has one). It is the only thing in the address. */
export default function TutorInvoicePage({ params }: PageProps<"/[locale]/tutor/invoices/[invoiceId]">) {
  return (
    <TutorShell>
      <Detail params={params} />
    </TutorShell>
  );
}

async function Detail({ params }: { params: PageProps<"/[locale]/tutor/invoices/[invoiceId]">["params"] }) {
  const { invoiceId } = await params;
  if (!isUuid(invoiceId)) notFound();
  return <InvoiceDetail invoiceId={invoiceId} />;
}
