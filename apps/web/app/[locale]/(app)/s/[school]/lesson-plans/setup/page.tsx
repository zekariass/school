import { getTranslations } from "next-intl/server";
import { LessonPlanSetupView } from "@/components/lesson-plans/setup-view";

export async function generateMetadata() {
  // Always the static name: a format's name or a person's name never reaches the document title.
  const t = await getTranslations("nav");
  return { title: t("lessonPlans") };
}

export default function LessonPlanSetupPage() {
  return <LessonPlanSetupView />;
}
