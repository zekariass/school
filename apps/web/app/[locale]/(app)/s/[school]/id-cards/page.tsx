import { getTranslations } from "next-intl/server";
import { IdCardsView } from "@/components/idcards/id-cards-view";

/** The title is the fixed word "ID cards": a name, a number or a class never reaches it. */
export async function generateMetadata() {
  const t = await getTranslations("nav");
  return { title: t("idcards") };
}

export default function IdCardsPage() {
  return <IdCardsView />;
}
