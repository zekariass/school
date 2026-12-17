import { getTranslations } from "next-intl/server";
import { QuestionBanksView } from "@/components/exams/staff/question-banks-view";

/** The title is the fixed words "Question banks": a bank's name or a question never reaches it. */
export async function generateMetadata() {
  const t = await getTranslations("nav");
  return { title: t("questionBanks") };
}

export default function QuestionBanksPage() {
  return <QuestionBanksView />;
}
