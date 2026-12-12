import { notFound } from "next/navigation";
import { getTranslations } from "next-intl/server";
import { Suspense } from "react";
import { OpsGroupEnrolmentDetail } from "@/components/console/groups-enrolment-detail";
import { Skeleton } from "@/components/ui/skeleton";
import { isUuid } from "@/lib/feed/ids";

export async function generateMetadata() {
  const t = await getTranslations("console.nav");
  // The document title never carries an id, a status or an amount.
  return { title: t("tutoringGroups") };
}

/** `enrolmentId` is runtime data, read inside Suspense. It is the only thing in the address. */
export default function OpsGroupEnrolmentPage({ params }: PageProps<"/[locale]/platform/tutoring/group-enrolments/[enrolmentId]">) {
  return (
    <Suspense fallback={<Skeleton className="h-96 rounded-2xl" />}>
      <Detail params={params} />
    </Suspense>
  );
}

async function Detail({ params }: { params: PageProps<"/[locale]/platform/tutoring/group-enrolments/[enrolmentId]">["params"] }) {
  const { enrolmentId } = await params;
  if (!isUuid(enrolmentId)) notFound();
  return <OpsGroupEnrolmentDetail enrolmentId={enrolmentId} />;
}
