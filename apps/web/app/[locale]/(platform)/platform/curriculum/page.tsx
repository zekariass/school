import { getTranslations } from "next-intl/server";
import { CurriculumView } from "@/components/curriculum/curriculum-view";

export async function generateMetadata() {
  const t = await getTranslations("console.nav");
  // The title is the fixed word: it never carries the name of a system or a version.
  return { title: t("curriculum") };
}

export default function CurriculumPage() {
  return <CurriculumView />;
}
