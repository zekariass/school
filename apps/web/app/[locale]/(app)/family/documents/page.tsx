import { getTranslations } from "next-intl/server";
import { FamilyShell } from "@/components/family/family-shell";
import { FamilyDocuments } from "@/components/reportcards/family-documents";

export async function generateMetadata() {
  const t = await getTranslations("family.reportcards");
  return { title: t("title") };
}

/** The report cards and transcripts the guardian may see of their children. */
export default function FamilyDocumentsPage() {
  return (
    <FamilyShell>
      <FamilyDocuments />
    </FamilyShell>
  );
}
