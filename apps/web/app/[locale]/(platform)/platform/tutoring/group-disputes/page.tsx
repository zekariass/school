import { getTranslations } from "next-intl/server";
import { OpsGroupDisputesView } from "@/components/console/groups-disputes-view";

export async function generateMetadata() {
  const t = await getTranslations("console.nav");
  // The title never carries an id, a status or an amount.
  return { title: t("tutoringGroupDisputes") };
}

export default function OpsGroupDisputesPage() {
  return <OpsGroupDisputesView />;
}
