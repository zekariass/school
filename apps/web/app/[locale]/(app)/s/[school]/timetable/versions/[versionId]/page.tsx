import { notFound } from "next/navigation";
import { getTranslations } from "next-intl/server";
import { Suspense } from "react";
import { VersionEditor } from "@/components/timetable/version-editor";
import { Skeleton } from "@/components/ui/skeleton";
import { isUuid } from "@/lib/feed/ids";

export async function generateMetadata() {
  const t = await getTranslations("nav");
  return { title: t("timetable") };
}

export default function VersionPage({ params }: PageProps<"/[locale]/s/[school]/timetable/versions/[versionId]">) {
  // `versionId` is runtime data: read inside Suspense (cacheComponents).
  return (
    <Suspense fallback={<Skeleton className="h-96 rounded-2xl" />}>
      <Version params={params} />
    </Suspense>
  );
}

async function Version({ params }: { params: PageProps<"/[locale]/s/[school]/timetable/versions/[versionId]">["params"] }) {
  const { versionId } = await params;
  if (!isUuid(versionId)) notFound();
  return <VersionEditor versionId={versionId} />;
}
