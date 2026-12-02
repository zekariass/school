import { notFound } from "next/navigation";
import { getTranslations } from "next-intl/server";
import { Suspense } from "react";
import { CollectionDetail } from "@/components/library/collection-detail";
import { Skeleton } from "@/components/ui/skeleton";
import { isUuid } from "@/lib/feed/ids";

/** The title is the fixed word "Library", never the collection's title. */
export async function generateMetadata() {
  const t = await getTranslations("nav");
  return { title: t("library") };
}

/** One library collection inside the school workspace. `collectionId` is runtime data, read inside Suspense. */
export default function LibraryCollectionPage({ params }: PageProps<"/[locale]/s/[school]/library/collections/[collectionId]">) {
  return (
    <Suspense fallback={<Skeleton className="h-96 rounded-2xl" />}>
      <Collection params={params} />
    </Suspense>
  );
}

async function Collection({ params }: { params: PageProps<"/[locale]/s/[school]/library/collections/[collectionId]">["params"] }) {
  const { collectionId } = await params;
  if (!isUuid(collectionId)) notFound();
  return <CollectionDetail collectionId={collectionId} />;
}
