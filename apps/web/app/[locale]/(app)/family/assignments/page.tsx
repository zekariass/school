import { getTranslations } from "next-intl/server";
import { FamilyWork } from "@/components/assignments/family-work";
import { FamilyShell } from "@/components/family/family-shell";

export async function generateMetadata() {
  const t = await getTranslations("family.assignments");
  return { title: t("title") };
}

/** Everything the guardian may see of their children's work. */
export default function FamilyAssignmentsPage() {
  return (
    <FamilyShell>
      <FamilyWork />
    </FamilyShell>
  );
}
