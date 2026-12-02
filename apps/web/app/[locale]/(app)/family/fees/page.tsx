import { getTranslations } from "next-intl/server";
import { FamilyShell } from "@/components/family/family-shell";
import { FamilyFees } from "@/components/fees/family-fees";

export async function generateMetadata() {
  const t = await getTranslations("family.fees");
  return { title: t("title") };
}

/** What the guardian's children's schools have billed: open balances and invoices. */
export default function FamilyFeesPage() {
  return (
    <FamilyShell>
      <FamilyFees />
    </FamilyShell>
  );
}
