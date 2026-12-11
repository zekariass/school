import { getTranslations } from "next-intl/server";
import { MarketplaceReportsView } from "@/components/console/marketplace-reports";

export async function generateMetadata() {
  const t = await getTranslations("console.nav");
  // The title is fixed: it never carries a date, a country or a figure.
  return { title: t("marketplace") };
}

export default function MarketplaceReportsPage() {
  return <MarketplaceReportsView />;
}
