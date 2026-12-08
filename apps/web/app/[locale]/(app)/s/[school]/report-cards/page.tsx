import { getTranslations } from "next-intl/server";
import { ReportCardsView } from "@/components/reportcards/report-cards-view";

/** The title is the fixed words: a student's name or a serial number never reaches it. */
export async function generateMetadata() {
  const t = await getTranslations("nav");
  return { title: t("reportCards") };
}

export default function ReportCardsPage() {
  return <ReportCardsView />;
}
