import { getTranslations } from "next-intl/server";
import { FamilyShell } from "@/components/family/family-shell";
import { FamilyCredits } from "@/components/fees/family-credit";

export async function generateMetadata() {
  const t = await getTranslations("family.fees.credit");
  return { title: t("title") };
}

/** The credit the schools hold for the guardian's children. */
export default function FamilyCreditsPage() {
  return (
    <FamilyShell>
      <FamilyCredits />
    </FamilyShell>
  );
}
