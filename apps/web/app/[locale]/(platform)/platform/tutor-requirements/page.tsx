import { getTranslations } from "next-intl/server";
import { TutorRequirementsView } from "@/components/console/tutor-requirements-view";

export async function generateMetadata() {
  const t = await getTranslations("console.nav");
  return { title: t("tutorRequirements") };
}

export default function TutorRequirementsPage() {
  return <TutorRequirementsView />;
}
