import { getTranslations } from "next-intl/server";
import { FamilyProgress } from "@/components/curriculum/family-progress";
import { FamilyShell } from "@/components/family/family-shell";

export async function generateMetadata() {
  const t = await getTranslations("family.progress");
  return { title: t("title") };
}

/** What each of the guardian's children has reached (the API shows what this guardian may see). */
export default function FamilyProgressPage() {
  return (
    <FamilyShell>
      <FamilyProgress />
    </FamilyShell>
  );
}
