import { notFound } from "next/navigation";
import { getTranslations } from "next-intl/server";
import { FamilyShell } from "@/components/family/family-shell";
import { FamilyResource } from "@/components/library/family-library";
import { isUuid } from "@/lib/feed/ids";

export async function generateMetadata() {
  const t = await getTranslations("nav");
  return { title: t("library") };
}

type Params = PageProps<"/[locale]/family/library/[schoolId]/[resourceId]">["params"];

/** One library resource for a guardian. Only the two ids are in the path; the title is fixed. */
export default function FamilyResourcePage({ params }: { params: Params }) {
  return (
    <FamilyShell>
      <Resource params={params} />
    </FamilyShell>
  );
}

async function Resource({ params }: { params: Params }) {
  const { schoolId, resourceId } = await params;
  if (!isUuid(schoolId) || !isUuid(resourceId)) notFound();
  return <FamilyResource audience="guardian" schoolId={schoolId} resourceId={resourceId} />;
}
