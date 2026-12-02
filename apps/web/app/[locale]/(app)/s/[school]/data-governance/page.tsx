import { getTranslations } from "next-intl/server";
import { DataGovernanceView } from "@/components/school/data-governance-view";

export async function generateMetadata() {
  const t = await getTranslations("nav");
  // A fixed title: nothing about a request, a hold or a person goes into it.
  return { title: t("dataGovernance") };
}

export default function DataGovernancePage() {
  return <DataGovernanceView />;
}
