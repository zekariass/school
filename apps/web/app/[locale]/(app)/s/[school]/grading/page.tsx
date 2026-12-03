import { getTranslations } from "next-intl/server";
import { GradingAdminView } from "@/components/grading/grading-admin-view";

/** The title is the fixed word "Grading": a scheme's or a rubric's name never reaches it. */
export async function generateMetadata() {
  const t = await getTranslations("nav");
  return { title: t("grading") };
}

export default function GradingPage() {
  return <GradingAdminView />;
}
