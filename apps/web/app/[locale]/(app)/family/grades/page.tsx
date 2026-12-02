import { getTranslations } from "next-intl/server";
import { FamilyShell } from "@/components/family/family-shell";
import { FamilyResults } from "@/components/grading/student-results";

export async function generateMetadata() {
  const t = await getTranslations("family.grading");
  return { title: t("title") };
}

/** Everything the guardian may see of their children's published results. */
export default function FamilyGradesPage() {
  return (
    <FamilyShell>
      <FamilyResults />
    </FamilyShell>
  );
}
