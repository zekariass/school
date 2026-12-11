import { getTranslations } from "next-intl/server";
import { MarketplacePayoutsView } from "@/components/console/marketplace-payouts";

export async function generateMetadata() {
  const t = await getTranslations("console.nav");
  // The title is fixed: it never carries an amount, an account or a reference.
  return { title: t("marketplace") };
}

export default function MarketplacePayoutsPage() {
  return <MarketplacePayoutsView />;
}
