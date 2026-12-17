import { getTranslations } from "next-intl/server";
import { ReconciliationView } from "@/components/console/reconciliation-view";

export async function generateMetadata() {
  const t = await getTranslations("console.nav");
  return { title: t("reconciliation") };
}

export default function ReconciliationPage() {
  return <ReconciliationView />;
}
