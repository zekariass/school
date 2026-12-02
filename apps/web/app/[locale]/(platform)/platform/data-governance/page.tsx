import { getTranslations } from "next-intl/server";
import { DataGovernanceConsoleView } from "@/components/console/data-governance-view";

export async function generateMetadata() {
  const t = await getTranslations("console.nav");
  // A fixed title: nothing about a request, a hold or a person goes into it.
  return { title: t("dataGovernance") };
}

export default function DataGovernancePage() {
  return <DataGovernanceConsoleView />;
}
