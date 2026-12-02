import { getTranslations } from "next-intl/server";
import { StudentOwnProgressPage } from "@/components/curriculum/student-own-page";

export async function generateMetadata() {
  const t = await getTranslations("school.curriculum.own");
  // The title is fixed: it never carries an objective, a level or a note.
  return { title: t("title") };
}

/** A student's own learning progress. */
export default function ProgressPage() {
  return <StudentOwnProgressPage />;
}
