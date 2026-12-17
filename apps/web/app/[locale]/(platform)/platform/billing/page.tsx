import { getTranslations } from "next-intl/server";
import { BillingView } from "@/components/console/billing-view";

export async function generateMetadata() {
  const t = await getTranslations("console.nav");
  // The title is fixed: it never carries an amount, an invoice number or a tutor.
  return { title: t("billing") };
}

export default function BillingPage() {
  return <BillingView />;
}
