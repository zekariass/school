import { notFound } from "next/navigation";
import { getTranslations } from "next-intl/server";
import { Suspense } from "react";
import { WorkspaceCollection } from "@/components/portfolio/collection-detail";
import { Skeleton } from "@/components/ui/skeleton";
import { isUuid } from "@/lib/feed/ids";

export async function generateMetadata() {
  const t = await getTranslations("nav");
  return { title: t("portfolio") };
}

/** One collection inside the school workspace (teachers and administrators). `collectionId` is runtime data, read inside Suspense. */
export default function WorkspaceCollectionPage({ params }: PageProps<"/[locale]/s/[school]/portfolio/collections/[collectionId]">) {
  return (
    <Suspense fallback={<Skeleton className="h-96 rounded-2xl" />}>
      <Collection params={params} />
    </Suspense>
  );
}

async function Collection({ params }: { params: PageProps<"/[locale]/s/[school]/portfolio/collections/[collectionId]">["params"] }) {
  const { collectionId } = await params;
  if (!isUuid(collectionId)) notFound();
  return <WorkspaceCollection collectionId={collectionId} />;
}
