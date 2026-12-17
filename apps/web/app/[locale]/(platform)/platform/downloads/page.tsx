import { getTranslations } from "next-intl/server";
import { PlatformDownloadsView } from "@/components/reports/platform-downloads-view";

export async function generateMetadata() {
  const t = await getTranslations("console.nav");
  return { title: t("downloads") };
}

export default function PlatformDownloadsPage() {
  return <PlatformDownloadsView />;
}
