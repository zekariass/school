import { getTranslations } from "next-intl/server";
import { FamilyShell } from "@/components/family/family-shell";
import { GuardianLibrary } from "@/components/library/family-library";

export async function generateMetadata() {
  const t = await getTranslations("nav");
  return { title: t("library") };
}

/** The library of the schools the guardian's children study in, where the library is on. */
export default function FamilyLibraryPage() {
  return (
    <FamilyShell>
      <GuardianLibrary />
    </FamilyShell>
  );
}
