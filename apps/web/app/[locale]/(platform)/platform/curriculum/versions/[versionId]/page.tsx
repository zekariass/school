import { notFound } from "next/navigation";
import { getTranslations } from "next-intl/server";
import { Suspense } from "react";
import { VersionView } from "@/components/curriculum/version-view";
import { Skeleton } from "@/components/ui/skeleton";
import { isUuid } from "@/lib/feed/ids";

export async function generateMetadata() {
  const t = await getTranslations("console.nav");
  return { title: t("curriculum") };
}

/** `versionId` is runtime data, read inside Suspense. It is the only thing in the address. */
export default function CurriculumVersionPage({ params }: PageProps<"/[locale]/platform/curriculum/versions/[versionId]">) {
  return (
    <Suspense fallback={<Skeleton className="h-96 rounded-2xl" />}>
      <Detail params={params} />
    </Suspense>
  );
}

async function Detail({ params }: { params: PageProps<"/[locale]/platform/curriculum/versions/[versionId]">["params"] }) {
  const { versionId } = await params;
  if (!isUuid(versionId)) notFound();
  return <VersionView versionId={versionId} />;
}
