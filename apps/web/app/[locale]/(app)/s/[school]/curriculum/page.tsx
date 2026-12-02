import { getTranslations } from "next-intl/server";
import { SchoolCurriculumView } from "@/components/curriculum/school-curriculum-view";

export async function generateMetadata() {
  const t = await getTranslations("nav");
  return { title: t("curriculum") };
}

export default function SchoolCurriculumPage() {
  return <SchoolCurriculumView />;
}
