import { getTranslations } from "next-intl/server";
import { SchoolPayoutsView } from "@/components/console/school-payouts-view";

export async function generateMetadata() {
  const t = await getTranslations("console.nav");
  return { title: t("schoolPayouts") };
}

export default function SchoolPayoutsPage() {
  return <SchoolPayoutsView />;
}
