import { getTranslations } from "next-intl/server";
import { StudentNumbersView } from "@/components/idcards/student-numbers-view";

export async function generateMetadata() {
  const t = await getTranslations("school.idcards.numbers");
  return { title: t("title") };
}

export default function StudentNumbersPage() {
  return <StudentNumbersView />;
}
