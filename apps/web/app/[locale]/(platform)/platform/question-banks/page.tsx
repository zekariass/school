import { getTranslations } from "next-intl/server";
import { PlatformQuestionBanksView } from "@/components/console/question-banks-view";

export async function generateMetadata() {
  const t = await getTranslations("console.nav");
  return { title: t("questionBanks") };
}

export default function PlatformQuestionBanksPage() {
  return <PlatformQuestionBanksView />;
}
