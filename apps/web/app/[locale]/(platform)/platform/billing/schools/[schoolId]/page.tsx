import { notFound } from "next/navigation";
import { getTranslations } from "next-intl/server";
import { Suspense } from "react";
import { SchoolDiscountsView } from "@/components/console/billing-school-discounts-view";
import { Skeleton } from "@/components/ui/skeleton";
import { isUuid } from "@/lib/feed/ids";

export async function generateMetadata() {
  const t = await getTranslations("console.nav");
  // The title is fixed: it never carries the name of the school or a discount.
  return { title: t("billing") };
}

/** `schoolId` is runtime data, read inside Suspense (cacheComponents). */
export default function SchoolDiscountsPage({ params }: PageProps<"/[locale]/platform/billing/schools/[schoolId]">) {
  return (
    <Suspense fallback={<Skeleton className="h-96 rounded-2xl" />}>
      <Detail params={params} />
    </Suspense>
  );
}

async function Detail({ params }: { params: PageProps<"/[locale]/platform/billing/schools/[schoolId]">["params"] }) {
  const { schoolId } = await params;
  if (!isUuid(schoolId)) notFound();
  return <SchoolDiscountsView schoolId={schoolId} />;
}
