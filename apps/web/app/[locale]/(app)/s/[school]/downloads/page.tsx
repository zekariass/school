import { getTranslations } from "next-intl/server";
import { SchoolDownloadsView } from "@/components/reports/school-downloads-view";

export async function generateMetadata() {
  const t = await getTranslations("nav");
  // A fixed title: nothing about a report goes into it.
  return { title: t("downloads") };
}

export default function DownloadsPage() {
  return <SchoolDownloadsView />;
}
