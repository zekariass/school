import { getTranslations } from "next-intl/server";
import { LessonPlansView } from "@/components/lesson-plans/lesson-plans-view";

export async function generateMetadata() {
  // Always the static name: a plan's title or text never reaches the document title.
  const t = await getTranslations("nav");
  return { title: t("lessonPlans") };
}

export default function LessonPlansPage() {
  return <LessonPlansView />;
}
