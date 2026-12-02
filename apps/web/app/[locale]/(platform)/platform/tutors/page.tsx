import { getTranslations } from "next-intl/server";
import { TutorsView } from "@/components/console/tutors-view";

export async function generateMetadata() {
  const t = await getTranslations("console.nav");
  // The title never carries a tutor's name or a status.
  return { title: t("tutors") };
}

export default function TutorsPage() {
  return <TutorsView />;
}
