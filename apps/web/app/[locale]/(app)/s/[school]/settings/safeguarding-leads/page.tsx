import { getTranslations } from "next-intl/server";
import { SafeguardingLeadsView } from "@/components/school/safeguarding-leads";

export async function generateMetadata() {
  const t = await getTranslations("school.leads");
  return { title: t("title") };
}

export default function SafeguardingLeadsPage() {
  return <SafeguardingLeadsView />;
}
