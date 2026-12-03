import { notFound } from "next/navigation";
import { getTranslations } from "next-intl/server";
import { Suspense } from "react";
import { LinkedShell } from "@/components/feed/linked-shell";
import { CollectionDetail } from "@/components/portfolio/collection-detail";
import { isUuid } from "@/lib/feed/ids";
import { requireSession } from "@/lib/server/dal";

export async function generateMetadata() {
  const t = await getTranslations("nav");
  return { title: t("portfolio") };
}

/** One portfolio collection (a notification, a student's list or a guardian's list opens it). Only ids are in the path. */
export default function PortfolioCollectionPage({ params }: PageProps<"/[locale]/portfolio/collections/[schoolId]/[collectionId]">) {
  return (
    <LinkedShell>
      <Suspense fallback={null}>
        <Collection params={params} />
      </Suspense>
    </LinkedShell>
  );
}

async function Collection({ params }: { params: PageProps<"/[locale]/portfolio/collections/[schoolId]/[collectionId]">["params"] }) {
  const { schoolId, collectionId } = await params;
  // Both ids go into API paths: only well-formed ids pass.
  if (!isUuid(schoolId) || !isUuid(collectionId)) notFound();
  const me = await requireSession();
  const self = me.memberships.find((m) => m.type === "STUDENT" && m.schoolId === schoolId)?.studentId;
  return <CollectionDetail schoolId={schoolId} collectionId={collectionId} selfStudentId={self ?? undefined} />;
}
