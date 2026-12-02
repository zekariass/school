import { notFound } from "next/navigation";
import { getTranslations } from "next-intl/server";
import { Suspense } from "react";
import { ResourceDetail } from "@/components/library/resource-detail";
import { Skeleton } from "@/components/ui/skeleton";
import { isUuid } from "@/lib/feed/ids";

/** The title is the fixed word "Library", never the resource's title. */
export async function generateMetadata() {
  const t = await getTranslations("nav");
  return { title: t("library") };
}

/** One library resource inside the school workspace. `resourceId` is runtime data, read inside Suspense. */
export default function LibraryResourcePage({ params }: PageProps<"/[locale]/s/[school]/library/resources/[resourceId]">) {
  return (
    <Suspense fallback={<Skeleton className="h-96 rounded-2xl" />}>
      <Resource params={params} />
    </Suspense>
  );
}

async function Resource({ params }: { params: PageProps<"/[locale]/s/[school]/library/resources/[resourceId]">["params"] }) {
  const { resourceId } = await params;
  if (!isUuid(resourceId)) notFound();
  return <ResourceDetail resourceId={resourceId} />;
}
