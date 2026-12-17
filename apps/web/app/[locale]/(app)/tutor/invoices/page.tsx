import { getTranslations } from "next-intl/server";
import { InvoicesView } from "@/components/tutors/invoices-view";
import { TutorShell } from "@/components/tutors/tutor-shell";

export async function generateMetadata() {
  const t = await getTranslations("tutors.subscription.invoices");
  // The document title is fixed: it never carries a number, an amount or a date.
  return { title: t("title") };
}

/** The tutor's own invoices and receipts for the listing subscription. The API decides what is shown. */
export default function TutorInvoicesPage() {
  return (
    <TutorShell>
      <InvoicesView />
    </TutorShell>
  );
}
