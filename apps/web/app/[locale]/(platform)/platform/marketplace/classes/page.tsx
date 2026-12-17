import { getTranslations } from "next-intl/server";
import { MarketplaceClassesView } from "@/components/console/marketplace-classes";

export async function generateMetadata() {
  const t = await getTranslations("console.nav");
  // The title is fixed: it never carries an id or a status.
  return { title: t("marketplace") };
}

export default function MarketplaceClassesPage() {
  return <MarketplaceClassesView />;
}
