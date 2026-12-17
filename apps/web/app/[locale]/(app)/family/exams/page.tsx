import { getTranslations } from "next-intl/server";
import { FamilyExams } from "@/components/exams/family/family-exams";
import { FamilyShell } from "@/components/family/family-shell";

export async function generateMetadata() {
  const t = await getTranslations("family.exams.guardian");
  return { title: t("title") };
}

/** The online exams of the guardian's children: when, whether they sat them, and where the published marks are. */
export default function FamilyExamsPage() {
  return (
    <FamilyShell>
      <FamilyExams />
    </FamilyShell>
  );
}
