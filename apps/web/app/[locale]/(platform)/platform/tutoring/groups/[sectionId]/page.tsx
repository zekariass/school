import { notFound } from "next/navigation";
import { getTranslations } from "next-intl/server";
import { Suspense } from "react";
import { OpsGroupSectionDetail } from "@/components/console/groups-section-detail";
import { Skeleton } from "@/components/ui/skeleton";
import { isUuid } from "@/lib/feed/ids";

export async function generateMetadata() {
  const t = await getTranslations("console.nav");
  // The document title never carries an id, a status or an amount.
  return { title: t("tutoringGroups") };
}

/** `sectionId` is runtime data, read inside Suspense. It is the only thing in the address. */
export default function OpsGroupSectionPage({ params }: PageProps<"/[locale]/platform/tutoring/groups/[sectionId]">) {
  return (
    <Suspense fallback={<Skeleton className="h-96 rounded-2xl" />}>
      <Detail params={params} />
    </Suspense>
  );
}

async function Detail({ params }: { params: PageProps<"/[locale]/platform/tutoring/groups/[sectionId]">["params"] }) {
  const { sectionId } = await params;
  if (!isUuid(sectionId)) notFound();
  return <OpsGroupSectionDetail sectionId={sectionId} />;
}
