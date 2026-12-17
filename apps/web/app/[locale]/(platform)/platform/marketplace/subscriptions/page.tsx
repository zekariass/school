import { getTranslations } from "next-intl/server";
import { MarketplaceSubscriptionsView } from "@/components/console/marketplace-subscriptions";

export async function generateMetadata() {
  const t = await getTranslations("console.nav");
  // The title is fixed: it never carries a tutor, a status or a date.
  return { title: t("marketplace") };
}

export default function MarketplaceSubscriptionsPage() {
  return <MarketplaceSubscriptionsView />;
}
