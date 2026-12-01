import { getTranslations } from "next-intl/server";
import { HealthView } from "@/components/console/health-view";

export async function generateMetadata() {
  const t = await getTranslations("console.nav");
  return { title: t("health") };
}

export default function HealthPage() {
  return <HealthView />;
}
