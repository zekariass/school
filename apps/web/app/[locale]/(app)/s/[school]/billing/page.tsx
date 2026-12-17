import { getTranslations } from "next-intl/server";
import { SchoolBillingView } from "@/components/school-billing/school-billing-view";

/** The title is the fixed words "Plan and billing": no amount, plan or number reaches it. */
export async function generateMetadata() {
  const t = await getTranslations("nav");
  return { title: t("billing") };
}

export default function SchoolBillingPage() {
  return <SchoolBillingView />;
}
