import { getTranslations } from "next-intl/server";
import { MarketplaceOverview } from "@/components/console/marketplace-overview";

export async function generateMetadata() {
  const t = await getTranslations("console.nav");
  // The title is fixed: it never carries an id, an amount or a code.
  return { title: t("marketplace") };
}

export default function MarketplacePage() {
  return <MarketplaceOverview />;
}
