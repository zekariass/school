import { getTranslations } from "next-intl/server";
import { FamilyShell } from "@/components/family/family-shell";
import { FamilyReceipts } from "@/components/fees/family-receipts";

export async function generateMetadata() {
  const t = await getTranslations("family.fees.receiptList");
  return { title: t("title") };
}

/** The receipts of the guardian's children. */
export default function FamilyReceiptsPage() {
  return (
    <FamilyShell>
      <FamilyReceipts />
    </FamilyShell>
  );
}
