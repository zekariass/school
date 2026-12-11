import { getTranslations } from "next-intl/server";
import { MarketplaceSettingsView } from "@/components/console/marketplace-settings";

export async function generateMetadata() {
  const t = await getTranslations("console.nav");
  // The title is fixed: it never carries a value or a country.
  return { title: t("marketplace") };
}

export default function MarketplaceSettingsPage() {
  return <MarketplaceSettingsView />;
}
